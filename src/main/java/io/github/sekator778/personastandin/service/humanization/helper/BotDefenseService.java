package io.github.sekator778.personastandin.service.humanization.helper;

import io.github.sekator778.personastandin.domain.ResponseIntent;
import io.github.sekator778.personastandin.domain.UserCommunicationProfile;
import io.github.sekator778.personastandin.dto.HumanizedResponseDto;
import io.github.sekator778.personastandin.dto.MessageContextDto;
import io.github.sekator778.personastandin.repository.ResponseVariationRepository;
import io.github.sekator778.personastandin.service.humanization.AntiDetectionService;
import io.github.sekator778.personastandin.service.humanization.PersonaService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.*;
import java.util.stream.Collectors;

@Component
public class BotDefenseService {

    private static final Logger log = LoggerFactory.getLogger(BotDefenseService.class);
    private final Random random = new Random();

    // Dependencies
    private final PersonaService personaService;
    private final ResponseVariationRepository responseVariationRepository;
    private final ResponseVariationManager responseVariationManager;
    private final AntiDetectionService antiDetectionService;
    private final BehavioralMimicryService behavioralMimicryService;
    private final TextHumanizationHelper textHumanizationHelper;
    private final UserProfileManager userProfileManager;

    // Aggressive defense constants (replace with your own values)
    private static final List<String> AGGRESSIVE_DEFLECTION_LEADS = List.of("Ты серьёзно сейчас?", "Это у тебя новая мода?");
    private static final List<String> AGGRESSIVE_DEFLECTION_SECONDARY = List.of("Лучше расскажи, что тебя реально волнует.", "Давай по делу говорить.");
    private static final List<String> AGGRESSIVE_DEFLECTION_REDIRECTS = List.of("Вернулись к теме: что думал?", "Давай лучше про рынок.");

    public BotDefenseService(PersonaService personaService, ResponseVariationRepository responseVariationRepository, ResponseVariationManager responseVariationManager, AntiDetectionService antiDetectionService, BehavioralMimicryService behavioralMimicryService, TextHumanizationHelper textHumanizationHelper, UserProfileManager userProfileManager) {
        this.personaService = personaService;
        this.responseVariationRepository = responseVariationRepository;
        this.responseVariationManager = responseVariationManager;
        this.antiDetectionService = antiDetectionService;
        this.behavioralMimicryService = behavioralMimicryService;
        this.textHumanizationHelper = textHumanizationHelper;
        this.userProfileManager = userProfileManager;
    }

    /**
     * FIXED: now works with Mono<String> and transforms it into Mono<HumanizedResponseDto>.
     */
    public Mono<HumanizedResponseDto> handleBotDetection(Long userId, MessageContextDto context) {
        return generateSingleDeflectionResponse(userId, context.originalUserMessage(), context)
                .map(deflectionResponse -> HumanizedResponseDto.withAntiDetection(
                        deflectionResponse,
                        random.nextInt(5000) + 3000, // 3-8 sec delay
                        deflectionResponse.length() * 60,
                        "casual",
                        "bot_detection_deflection",
                        0.9
                ));
    }

    /**
     * FIXED: method is fully reactive, no .block().
     */
    public Mono<String> generateSingleDeflectionResponse(Long userId, String question, MessageContextDto context) {
        String personaResponse = personaService.getPersonaResponse(question);
        if (personaResponse != null) {
            log.debug("Using persona-specific response for bot detection from user {}", userId);
            return Mono.just(personaResponse);
        }

        return responseVariationRepository.findByIntentTypeAndEnabledTrue(ResponseIntent.BOT_DENIAL)
                .collectList()
                .flatMap(deflections -> {
                    if (!deflections.isEmpty()) {
                        return responseVariationManager.applyVariation("", ResponseIntent.BOT_DENIAL, Flux.fromIterable(deflections));
                    }
                    return Mono.just(getFallbackDeflection());
                })
                .switchIfEmpty(Mono.just(getFallbackDeflection()));
    }

    /**
     * FIXED: method is fully reactive, no .orElse(null).
     */
    public Mono<List<String>> buildAggressiveDefenseSequence(Long userId, MessageContextDto context) {
        return userProfileManager.getProfileByTelegramUserId(userId)
                .defaultIfEmpty(new UserCommunicationProfile())
                .flatMap(profile -> {
                    // Templates are selected synchronously.
                    Set<String> selectedTemplates = new LinkedHashSet<>();
                    selectedTemplates.add(pickRandom(AGGRESSIVE_DEFLECTION_LEADS));
                    selectedTemplates.add(pickRandomExcluding(AGGRESSIVE_DEFLECTION_SECONDARY, selectedTemplates));
                    if (random.nextDouble() < 0.85) {
                        selectedTemplates.add(pickRandomExcluding(AGGRESSIVE_DEFLECTION_REDIRECTS, selectedTemplates));
                    }

                    // Convert template list to a Flux.
                    return Flux.fromIterable(selectedTemplates)
                            // For each template, call finalizeAggressiveResponse asynchronously.
                            .flatMap(template -> finalizeAggressiveResponse(template, profile, context, userId))
                            // Collect processed responses back into a list.
                            .collectList()
                            .doOnNext(polishedResponses -> {
                                // Track responses (synchronous in-memory map).
                                if (userId != null) {
                                    polishedResponses.forEach(response -> responseVariationManager.trackResponse(userId, response));
                                }
                            });
                });
    }

    private String getFallbackDeflection() {
        List<String> fallbackDeflections = List.of(
                "Дивне питання! А чому ти запитуєш?", "Хм, а я схожий на бота? 😄",
                "Що за дивні питання! Я просто намагаюся допомогти)", "А ти що, перевіряєш мене? 😏"
        );
        return fallbackDeflections.get(random.nextInt(fallbackDeflections.size()));
    }

    private Mono<String> finalizeAggressiveResponse(String template, UserCommunicationProfile profile, MessageContextDto context, Long userId) {
        if (template == null || template.isBlank()) {
            return Mono.empty(); // Return empty Mono to be filtered out
        }

        // Start with Mono.just to build the chain.
        return Mono.just(template)
                .map(currentTemplate -> antiDetectionService.addStrategicImperfections(currentTemplate, 0.9))
                .flatMap(adjustedTemplate -> antiDetectionService.adjustConversationFlow(adjustedTemplate, context, userId))
                .map(adjusted -> {
                    // Remaining operations are synchronous inside .map().
                    String finalAdjusted = adjusted;
                    if (profile.getId() != null && profile.isReliable()) {
                        finalAdjusted = behavioralMimicryService.apply(finalAdjusted, profile, context);
                    }
                    finalAdjusted = textHumanizationHelper.addNaturalImperfections(finalAdjusted, profile);
                    if (userId != null) {
                        finalAdjusted = antiDetectionService.breakRepetitivePatterns(finalAdjusted, userId);
                    }
                    return finalAdjusted;
                })
                .filter(response -> !response.isBlank()); // Filter empty results
    }

    private String pickRandom(List<String> options) {
        if (options == null || options.isEmpty()) return "";
        return options.get(random.nextInt(options.size()));
    }

    private String pickRandomExcluding(List<String> options, Set<String> exclusions) {
        if (options == null || options.isEmpty()) return "";
        List<String> filtered = options.stream()
                .filter(option -> !exclusions.contains(option))
                .toList();
        if (filtered.isEmpty()) {
            return options.get(random.nextInt(options.size()));
        }
        return filtered.get(random.nextInt(filtered.size()));
    }
}
