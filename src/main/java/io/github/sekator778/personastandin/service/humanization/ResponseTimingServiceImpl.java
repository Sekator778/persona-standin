package io.github.sekator778.personastandin.service.humanization;

import io.github.sekator778.personastandin.domain.UserCommunicationProfile;
import io.github.sekator778.personastandin.dto.MessageContextDto;
import io.github.sekator778.personastandin.dto.TimingConfigurationDto;
import io.github.sekator778.personastandin.service.humanization.helper.UserProfileManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Implementation of response timing service for natural conversation flow.
 */
@Service
public class ResponseTimingServiceImpl implements ResponseTimingService {

    private static final Logger log = LoggerFactory.getLogger(ResponseTimingServiceImpl.class);
    private static final Duration REPOSITORY_TIMEOUT = Duration.ofSeconds(5);

    private final UserProfileManager userProfileManager;
    private final NaturalLanguageProcessor nlpProcessor;
    private final Random random = new Random();
    private final Map<Long, Mono<TimingConfigurationDto>> timingConfigs = new ConcurrentHashMap<>();

    public ResponseTimingServiceImpl(UserProfileManager userProfileManager, NaturalLanguageProcessor nlpProcessor) {
        this.userProfileManager = userProfileManager;
        this.nlpProcessor = nlpProcessor;
    }

    // Pause messages for different contexts
    private static final List<String> PAUSE_MESSAGES = List.of(
            "Дай хвилинку подумати...",
            "Хм, цікаво. Зараз розберуся...",
            "Треба трохи поміркувати над цим...",
            "Секундочку, формулюю відповідь...",
            "Це цікаве питання, дай подумати...",
            "Так, так... Думаю над цим...",
            "Хм, неоднозначно. Розбираюся...",
            "Цікавий момент, секунду...",
            "Ну давай подивимося... Хм...",
            "Складне питання. Треба подумати..."
    );

    private static final List<String> THINKING_MESSAGES = List.of(
            "Думаю...",
            "Аналізую...",
            "Розбираюся...",
            "Хм...",
            "Цікаво...",
            "Гм...",
            "Так...",
            "Емм...",
            "А...",
            "Хвилинку...",
            "Ну...",
            "Дай подумати..."
    );

    // Natural conversation flow indicators
    private static final List<String> FLOW_TRANSITIONS = List.of(
            "А ще...",
            "До речі...",
            "Кстаті...",
            "Також...",
            "І взагалі...",
            "Насправді...",
            "А от...",
            "Ну і...",
            "Реально..."
    );

    @Override
    public Mono<Integer> calculateResponseDelay(String originalUserMessage, String botResponse, Long userId, MessageContextDto context) {
        // 1. Fetch configuration asynchronously.
        return getTimingConfiguration(userId)
                .map(config -> {
                    // 2. Remaining logic is synchronous inside .map().
                    if (isUrgentResponse(context)) {
                        return config.minResponseDelay();
                    }

                    int messageComplexity = nlpProcessor.analyzeComplexityLevel(originalUserMessage);
                    int responseLength = botResponse.length();
                    double emotionalIntensity = nlpProcessor.calculateEmotionalIntensity(originalUserMessage);

                    int thinkingTime = config.getThinkingTime(messageComplexity);
                    int typingTime = config.getTypingDuration(responseLength);

                    if (emotionalIntensity > 0.7) thinkingTime *= 0.7;
                    else if (emotionalIntensity < 0.3) thinkingTime *= 1.3;

                    if (context.containsBotDetectionKeywords()) {
                        thinkingTime = Math.max(2500 + random.nextInt(2000), thinkingTime);
                    }
                    if (context.isFollowUpQuestion()) {
                        thinkingTime *= 0.8;
                    }

                    int hour = LocalTime.now().getHour();
                    if (hour >= 1 && hour <= 6) thinkingTime *= 1.3;
                    else if (hour >= 9 && hour <= 11) thinkingTime *= 0.85;

                    int totalDelay = thinkingTime + (typingTime / 3);
                    totalDelay = addNaturalVariation(totalDelay, 0.3);

                    return config.adjustToAcceptableRange(totalDelay);
                });
    }

    @Override
    public Mono<Integer> calculateTypingDuration(String botResponse, Long userId) {
        // 1. Fetch configuration asynchronously.
        return getTimingConfiguration(userId)
                .map(config -> {
                    // 2. Remaining logic is synchronous inside .map().
                    int baseDuration = config.getTypingDuration(botResponse.length());
                    long punctuationCount = botResponse.chars().filter(ch -> ch == '.' || ch == ',' || ch == '!' || ch == '?').count();
                    baseDuration += punctuationCount * 200;
                    return addNaturalVariation(baseDuration, 0.2);
                });
    }

    @Override
    public boolean shouldSplitResponse(String response, UserCommunicationProfile profile) {
        return response.length() > 200 &&
                (profile == null || !"extended".equals(profile.getConversationLengthPreference()));
    }

    @Override
    public List<String> splitIntoNaturalMessages(String response) {
        List<String> messages = new ArrayList<>();
        String[] sentences = response.split("\\. ");
        StringBuilder current = new StringBuilder();

        for (String sentence : sentences) {
            if (current.length() + sentence.length() > 150 && current.length() > 0) {
                messages.add(current.toString().trim() + ".");
                current = new StringBuilder(sentence);
            } else {
                if (current.length() > 0) {
                    current.append(". ");
                }
                current.append(sentence);
            }
        }
        if (current.length() > 0) {
            messages.add(current.toString());
        }
        return messages;
    }

    public Mono<TimingConfigurationDto> getTimingConfiguration(Long userId) {
        if (userId == null) {
            // If ID is missing, return default config without caching.
            return Mono.just(TimingConfigurationDto.defaultConfig(null));
        }

        // computeIfAbsent now atomically creates and caches the Mono itself.
        // The lambda runs only when the cache has no value for `userId`.
        return timingConfigs.computeIfAbsent(userId, id -> {
            log.debug("Timing config for user {} not found in cache. Fetching from DB.", id);

            // 1. Fetch user profile asynchronously.
            return userProfileManager.getProfileByTelegramUserId(id)
                    // 2. If profile is found, build config from it.
                    .map(this::createConfigFromProfile)
                    // 3. If profile not found (Mono empty), use default config.
                    .defaultIfEmpty(TimingConfigurationDto.defaultConfig(id))
                    // 4. IMPORTANT: cache this Mono result.
                    //    This ensures the DB query (step 1) runs only once,
                    //    and subsequent subscribers receive the cached result.
                    .cache();
        });
    }

    private TimingConfigurationDto createConfigFromProfile(UserCommunicationProfile profile) {
        String speedPref = profile.getResponseSpeedPreference() != null ? profile.getResponseSpeedPreference() : "moderate";
        return switch (speedPref) {
            case "quick" -> TimingConfigurationDto.quickConfig(profile.getUserId());
            case "thoughtful" -> TimingConfigurationDto.thoughtfulConfig(profile.getUserId());
            default -> TimingConfigurationDto.defaultConfig(profile.getUserId());
        };
    }

    private boolean isUrgentResponse(MessageContextDto context) {
        String lowerMessage = context.originalUserMessage().toLowerCase();
        return lowerMessage.contains("терміново") || lowerMessage.contains("швидко") ||
                context.suspicionLevel() > 0.8 || context.originalUserMessage().length() < 10;
    }

    private int addNaturalVariation(int baseDelay, double variationFactor) {
        int variation = (int) (baseDelay * variationFactor * (random.nextDouble() - 0.5) * 2);
        return Math.max(100, baseDelay + variation);
    }
}
