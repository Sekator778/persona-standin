package io.github.sekator778.personastandin.service.llm;

import io.github.sekator778.personastandin.domain.*;
import io.github.sekator778.personastandin.repository.*;
import io.github.sekator778.personastandin.service.llm.conversation.LlmConversationFormatter;
import io.github.sekator778.personastandin.service.llm.conversation.LlmSpeakerContext;
import io.github.sekator778.personastandin.service.llm.dto.*;
import io.github.sekator778.personastandin.service.UserService;
import io.github.sekator778.personastandin.service.telegram.TelegramSelfUserIdResolver;
import io.github.sekator778.personastandin.config.BotInstanceProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Simplified LLM service with basic configuration support
 */
@Service
public class SimplifiedLlmService {

    private static final Logger log = LoggerFactory.getLogger(SimplifiedLlmService.class);
    private static final Duration REPOSITORY_TIMEOUT = Duration.ofSeconds(5);

    private final WebClient deepSeekWebClient;
    private final MessageRepository messageRepository;
    private final ChatConfigRepository chatConfigRepository;
    private final RateLimitsRepository rateLimitsRepository;
    private final UserService userService;
    private final ObjectMapper objectMapper;
    private final TelegramSelfUserIdResolver selfUserIdResolver;
    private final BotInstanceProvider botInstanceProvider;

    @Value("${deepseek.model}")
    private String defaultModel;

    @Value("${deepseek.apiUrl}")
    private String apiUrl;

    @Value("${deepseek.default.maxTokens:1000}")
    private Integer defaultMaxTokens;

    @Value("${deepseek.default.temperature:0.7}")
    private Double defaultTemperature;

    @Value("${llm.logging.downstream.payload.enabled:false}")
    private boolean downstreamPayloadLoggingEnabled;

    public SimplifiedLlmService(@Qualifier("deepSeekWebClient") WebClient deepSeekWebClient,
                               MessageRepository messageRepository,
                               ChatConfigRepository chatConfigRepository,
                               RateLimitsRepository rateLimitsRepository,
                               UserService userService,
                               ObjectMapper objectMapper,
                               TelegramSelfUserIdResolver selfUserIdResolver,
                               BotInstanceProvider botInstanceProvider) {
        this.deepSeekWebClient = deepSeekWebClient;
        this.messageRepository = messageRepository;
        this.chatConfigRepository = chatConfigRepository;
        this.rateLimitsRepository = rateLimitsRepository;
        this.userService = userService;
        this.objectMapper = objectMapper;
        this.selfUserIdResolver = selfUserIdResolver;
        this.botInstanceProvider = botInstanceProvider;
    }

    /**
     * Main entry point for generating LLM replies
     */
    public Mono<String> generateReply(long chatId, long triggeringMessageId) {
        return getChatConfig(chatId)
                .flatMap(config -> {
                    return acquireDailySlotIfNeeded(config)
                            .flatMap(acquired -> {
                                if (!acquired) {
                                    log.warn("[Chat {}] Daily message limit reached. Skipping LLM call.", chatId);
                                    return Mono.empty();
                                }

                                // Get the triggering message
                                return getMessageById(triggeringMessageId)
                                        .flatMap(triggeringMessage -> {
                                            if (triggeringMessage == null) {
                                                log.warn("[Chat {}] Triggering message {} not found", chatId, triggeringMessageId);
                                                return Mono.empty();
                                            }

                                            // Build system prompt
                                            String systemPrompt = buildSystemPrompt(config, triggeringMessage);

                                // Get recent conversation context
                                String botInstanceId = botInstanceProvider != null ? botInstanceProvider.getInstanceId() : null;
                                Mono<Long> selfUserIdMono = selfUserIdResolver.resolveSelfUserId(botInstanceId).defaultIfEmpty(0L);

                                return getRecentMessages(chatId, 10)
                                        .zipWith(selfUserIdMono)
                                        .flatMap(tuple -> {
                                            List<MessageEntity> recentMessages = tuple.getT1();
                                            long selfUserId = tuple.getT2() != null ? tuple.getT2() : 0L;

                                            LlmConversationFormatter.FormatResult formatted = LlmConversationFormatter.format(
                                                    recentMessages,
                                                    triggeringMessage,
                                                    botInstanceId,
                                                    selfUserId == 0L ? null : selfUserId
                                            );

                                            List<ApiMessage> apiMessages = new ArrayList<>();
                                            String enrichedSystem = enrichSystemPrompt(systemPrompt, formatted.speakerContext());
                                            if (enrichedSystem != null && !enrichedSystem.isBlank()) {
                                                apiMessages.add(new ApiMessage("system", enrichedSystem));
                                            }
                                            apiMessages.addAll(formatted.messages());

                                            // Create request
                                            DeepSeekChatRequest request = new DeepSeekChatRequest(
                                                    apiMessages, 
                                                    defaultModel, 
                                                    config.getMaxTokens() != null ? config.getMaxTokens() : defaultMaxTokens,
                                                    config.getTemperature() != null ? config.getTemperature() : defaultTemperature
                                            );

                                            log.debug("[Chat {}] Sending LLM request. Messages: {}", chatId, apiMessages.size());

                                            return callDeepSeekApi(request, chatId);
                                        });
                                        });
                            });
                })
                .doOnError(e -> log.error("[Chat {}] Error in LLM reply generation: {}", chatId, e.getMessage()));
    }

    private Mono<ChatConfig> getChatConfig(long chatId) {
        return Mono.fromCallable(() -> {
            Optional<ChatConfig> configOpt = chatConfigRepository.findByChannelChatId(chatId)
                    .blockOptional(REPOSITORY_TIMEOUT);
            if (configOpt.isEmpty() || !configOpt.get().isEnabled()) {
                log.debug("[Chat {}] No active chat configuration found.", chatId);
                return null;
            }
            return configOpt.get();
        }).subscribeOn(Schedulers.boundedElastic())
        .filter(config -> config != null);
    }

    private Mono<MessageEntity> getMessageById(long messageId) {
        return Mono.fromCallable(() -> {
            // Note: This assumes we have the chatId, but for simplicity we'll search all chats
            // In a real implementation, we'd need the chatId parameter
            List<MessageEntity> allMessages = messageRepository.findAll()
                    .collectList()
                    .block(REPOSITORY_TIMEOUT);
            return allMessages.stream()
                    .filter(msg -> msg.getMessageId().equals(messageId))
                    .findFirst()
                    .orElse(null);
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<List<MessageEntity>> getRecentMessages(long chatId, int limit) {
        return Mono.fromCallable(() -> {
            List<MessageEntity> messages = messageRepository.findByChatIdOrderByIdAsc(chatId, PageRequest.of(0, limit))
                    .collectList()
                    .block(REPOSITORY_TIMEOUT);
            return messages;
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private String buildSystemPrompt(ChatConfig config, MessageEntity triggeringMessage) {
        StringBuilder promptBuilder = new StringBuilder();

        // Start with base prompt
        String basePrompt = config.getPromptTemplate() != null ? 
                config.getPromptTemplate() : "You are a helpful AI assistant.";

        // Try to get user preferences for personalization
        String personalizedPrompt = basePrompt;
        String userLanguage = "uk"; // Default to Ukrainian
        
        if (triggeringMessage.getSenderId() != null) {
            try {
                Optional<User> userOpt = userService.getUserByTelegramId(triggeringMessage.getSenderId())
                        .blockOptional(REPOSITORY_TIMEOUT);
                if (userOpt.isPresent()) {
                    User user = userOpt.get();
                    userLanguage = user.getLanguagePreference();
                    
                    // If auto mode, detect language from the message content
                    if ("auto".equals(userLanguage) && triggeringMessage.getContent() != null) {
                        userLanguage = detectMessageLanguage(triggeringMessage.getContent());
                        log.debug("Auto-detected language '{}' for user {}", userLanguage, triggeringMessage.getSenderId());
                    }
                    
                    personalizedPrompt = userService.buildPersonalizedPrompt(user, basePrompt);
                    log.debug("Applied personalized prompt for user {}, language: {}", 
                            triggeringMessage.getSenderId(), userLanguage);
                }
            } catch (Exception e) {
                log.warn("Error building personalized prompt for senderId: {}, using base prompt: {}", 
                        triggeringMessage.getSenderId(), e.getMessage());
            }
        }
        
        promptBuilder.append(personalizedPrompt);

        // Add language enforcement instruction based on user preference
        String languageInstruction = buildLanguageInstruction(userLanguage);
        promptBuilder.append("\n\n").append(languageInstruction);

        return promptBuilder.toString();
    }

    private String buildLanguageInstruction(String languageCode) {
        return switch (languageCode) {
            case "uk" -> "ВАЖЛИВО: ЗАВЖДИ відповідай УКРАЇНСЬКОЮ мовою, незалежно від мови запитання. " +
                        "Це критично важливо для збереження єдиного стилю спілкування.";
            case "ru" -> "ВАЖНО: ВСЕГДА отвечай на РУССКОМ языке, независимо от языка вопроса. " +
                        "Это критически важно для сохранения единого стиля общения.";
            case "en" -> "IMPORTANT: ALWAYS respond in ENGLISH, regardless of the language of the question. " +
                        "This is critical for maintaining consistent communication style.";
            default -> "ВАЖЛИВО: ЗАВЖДИ відповідай УКРАЇНСЬКОЮ мовою, незалежно від мови запитання. " +
                      "Це критично важливо для збереження єдиного стилю спілкування.";
        };
    }

    private String detectMessageLanguage(String message) {
        if (message == null || message.trim().isEmpty()) {
            return "uk"; // Default to Ukrainian
        }

        String text = message.toLowerCase().trim();
        
        // Check for English patterns first
        if (containsEnglishWords(text)) {
            return "en";
        }
        
        // Check for Cyrillic characters
        if (containsCyrillic(text)) {
            // Distinguish between Ukrainian and Russian
            if (containsUkrainianSpecificChars(text) || containsUkrainianWords(text)) {
                return "uk";
            } else if (containsRussianWords(text)) {
                return "ru";
            } else {
                // Default to Ukrainian for Cyrillic text
                return "uk";
            }
        }
        
        // Default to Ukrainian
        return "uk";
    }

    private boolean containsEnglishWords(String text) {
        String[] englishWords = {"the", "and", "you", "are", "how", "what", "where", "when", "why", 
                                "hello", "hi", "thanks", "thank", "please", "yes", "no", "good", "bad"};
        for (String word : englishWords) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsCyrillic(String text) {
        return text.matches(".*[а-яёА-ЯЁіїєґІЇЄҐ].*");
    }

    private boolean containsUkrainianSpecificChars(String text) {
        return text.matches(".*[іїєґІЇЄҐ].*");
    }

    private boolean containsUkrainianWords(String text) {
        String[] ukrainianWords = {"привіт", "дякую", "будь ласка", "так", "ні", "добре", "погано", 
                                 "де", "коли", "що", "як", "чому", "хто", "який", "яка", "які"};
        for (String word : ukrainianWords) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private boolean containsRussianWords(String text) {
        String[] russianWords = {"привет", "спасибо", "пожалуйста", "да", "нет", "хорошо", "плохо",
                               "где", "когда", "что", "как", "почему", "кто", "который", "которая", "которые"};
        for (String word : russianWords) {
            if (text.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private String enrichSystemPrompt(String systemPrompt, LlmSpeakerContext speakerContext) {
        String base = systemPrompt != null ? systemPrompt.strip() : "";
        if (speakerContext == null) {
            return base;
        }

        StringBuilder sb = new StringBuilder();
        if (!base.isBlank()) {
            sb.append(base).append("\n\n");
        }
        sb.append("Conversation speaker mapping:\n");
        sb.append("ME = this account (bot_instance_id=").append(speakerContext.botInstanceId())
                .append(", telegram_user_id=").append(speakerContext.selfTelegramUserId()).append(")\n");
        if (speakerContext.participants() != null) {
            for (LlmSpeakerContext.Participant p : speakerContext.participants()) {
                sb.append(p.label()).append(" = participant (sender_id=").append(p.senderId()).append(")");
                if (p.username() != null && !p.username().isBlank()) {
                    sb.append(" username=").append(p.username());
                }
                if (p.firstName() != null && !p.firstName().isBlank()) {
                    sb.append(" first_name=").append(p.firstName());
                }
                sb.append("\n");
            }
        }
        sb.append("Each message is prefixed with speaker label like 'ME:' or 'P1:'. Reply as ME in plain text without adding any label prefix.\n");
        return sb.toString().strip();
    }

    private Mono<String> callDeepSeekApi(DeepSeekChatRequest request, long chatId) {
        log.debug("[Chat {}] Calling DeepSeek API. Model: {}, MaxTokens: {}, Temperature: {}", 
                chatId, request.model(), request.max_tokens(), request.temperature());

        logDeepSeekRequest(request, chatId);

        return deepSeekWebClient.post()
                .uri(apiUrl)
                .bodyValue(request)
                .retrieve()
                .bodyToMono(DeepSeekChatResponse.class)
                .doOnNext(resp -> logDeepSeekResponse(resp, chatId))
                .mapNotNull(response -> extractResponseContent(response, chatId))
                .onErrorResume(WebClientResponseException.class, e -> {
                    log.error("[Chat {}] DeepSeek API error. Status: {}, Body: {}", 
                            chatId, e.getStatusCode(), e.getResponseBodyAsString());
                    return Mono.empty();
                })
                .onErrorResume(e -> {
                    log.error("[Chat {}] DeepSeek API call failed: {}", chatId, e.getMessage(), e);
                    return Mono.empty();
                });
    }

    private String extractResponseContent(DeepSeekChatResponse response, long chatId) {
        if (response != null && response.choices() != null && !response.choices().isEmpty()) {
            ResponseChoice firstChoice = response.choices().get(0);
            if (firstChoice != null && firstChoice.message() != null && 
                firstChoice.message().content() != null) {
                String content = firstChoice.message().content().trim();
                if (!content.isBlank()) {
                    log.info("[Chat {}] Received DeepSeek response. Length: {}", chatId, content.length());
                    return content;
                }
            }
        }
        log.warn("[Chat {}] Received empty or invalid DeepSeek response", chatId);
        return null;
    }

    private void logDeepSeekRequest(DeepSeekChatRequest request, long chatId) {
        if (!downstreamPayloadLoggingEnabled || !log.isDebugEnabled()) {
            return;
        }
        try {
            log.debug("[Chat {}] DeepSeek request payload:\n{}", chatId,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(request));
        } catch (JsonProcessingException e) {
            log.warn("[Chat {}] Unable to serialize DeepSeek request: {}", chatId, e.getMessage());
        }
    }

    private void logDeepSeekResponse(DeepSeekChatResponse response, long chatId) {
        if (!downstreamPayloadLoggingEnabled || !log.isDebugEnabled()) {
            return;
        }
        try {
            log.debug("[Chat {}] DeepSeek response payload:\n{}", chatId,
                    objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(response));
        } catch (JsonProcessingException e) {
            log.warn("[Chat {}] Unable to serialize DeepSeek response: {}", chatId, e.getMessage());
        }
    }

    private Mono<Boolean> acquireDailySlotIfNeeded(ChatConfig config) {
        Long configId = config != null ? config.getId() : null;
        if (configId == null) {
            return Mono.just(true);
        }

        return rateLimitsRepository.findByChatConfigId(configId)
                .defaultIfEmpty(new RateLimits(configId))
                .flatMap(limits -> {
                    Integer maxDaily = limits.getMaxMessagesPerDay();
                    if (maxDaily == null || maxDaily <= 0) {
                        return Mono.just(true);
                    }
                    return rateLimitsRepository.incrementDailyIfAllowed(configId)
                            .map(updated -> updated != null && updated > 0)
                            .defaultIfEmpty(false);
                })
                .onErrorResume(e -> Mono.just(true));
    }
}
