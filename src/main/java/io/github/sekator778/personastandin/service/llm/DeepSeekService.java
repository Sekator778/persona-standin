package io.github.sekator778.personastandin.service.llm;

import io.github.sekator778.personastandin.domain.ChatConfig;
import io.github.sekator778.personastandin.domain.ContextSettings;
import io.github.sekator778.personastandin.domain.MediaKind;
import io.github.sekator778.personastandin.domain.MessageEntity;
import io.github.sekator778.personastandin.exception.ResourceNotFoundException;
import io.github.sekator778.personastandin.repository.ChatConfigRepository;
import io.github.sekator778.personastandin.repository.ContextSettingsRepository;
import io.github.sekator778.personastandin.repository.MessageRepository;
import io.github.sekator778.personastandin.service.llm.dto.*;
import io.github.sekator778.personastandin.service.telegram.TelegramSelfUserIdResolver;
import io.github.sekator778.personastandin.config.BotInstanceProvider;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class DeepSeekService {

    private static final Logger log = LoggerFactory.getLogger(DeepSeekService.class);
    private static final Duration REPOSITORY_TIMEOUT = Duration.ofSeconds(5);

    private final WebClient deepSeekWebClient;
    private final MessageRepository messageRepository;
    private final ChatConfigRepository chatConfigRepository;
    private final ContextSettingsRepository contextSettingsRepository;
    private final ObjectMapper objectMapper;
    private final TelegramSelfUserIdResolver selfUserIdResolver;
    private final BotInstanceProvider botInstanceProvider;

    @Value("${deepseek.model}")
    private String model;

    @Value("${deepseek.historyLimit:20}") // Keep a small limit for stability
    private int historyLimit;

    @Value("${deepseek.contextLimit:10}") // Number of messages used for context
    private int defaultContextLimit;

    @Value("${deepseek.apiUrl}")
    private String apiUrl;

    @Value("${llm.logging.downstream.payload.enabled:false}")
    private boolean downstreamPayloadLoggingEnabled;

    public DeepSeekService(@Qualifier("deepSeekWebClient") WebClient deepSeekWebClient,
                           MessageRepository messageRepository,
                           ChatConfigRepository chatConfigRepository,
                           ContextSettingsRepository contextSettingsRepository,
                           ObjectMapper objectMapper,
                           TelegramSelfUserIdResolver selfUserIdResolver,
                           BotInstanceProvider botInstanceProvider) {
        this.deepSeekWebClient = deepSeekWebClient;
        this.messageRepository = messageRepository;
        this.chatConfigRepository = chatConfigRepository;
        this.contextSettingsRepository = contextSettingsRepository;
        this.objectMapper = objectMapper;
        this.selfUserIdResolver = selfUserIdResolver;
        this.botInstanceProvider = botInstanceProvider;
    }

    public Mono<String> generateReplyAsync(long chatId, long triggeringMessageId) {
        // Use flatMap to chain async/blocking operations
        return fetchChatConfig(chatId) // Step 1: Fetch Config (blocking, wrapped in Mono)
	                .flatMap(configTuple -> { // configTuple contains config and systemPrompt

	                    ChatConfig config = configTuple.getT1();
	                    String systemPrompt = configTuple.getT2();
	                    String botInstanceId = botInstanceProvider != null ? botInstanceProvider.getInstanceId() : null;
	                    Mono<Long> selfUserIdMono = selfUserIdResolver.resolveSelfUserId(botInstanceId).defaultIfEmpty(0L);

                    // Step 2: Fetch History and Trigger Message (blocking, wrapped in Mono)
                    return Mono.zip(selfUserIdMono, fetchHistoryAndTrigger(chatId, triggeringMessageId, config.getMaxTokens()))
                            .flatMap(tuple -> {
                                long selfUserId = tuple.getT1() != null ? tuple.getT1() : 0L;
                                List<MessageEntity> history = tuple.getT2().getT1();
                                MessageEntity triggeringMessage = tuple.getT2().getT2();

                                // Step 3: Build API messages (CPU-bound, can run directly)
                                List<ApiMessage> apiMessages = buildApiMessages(systemPrompt, history, triggeringMessage, botInstanceId, selfUserId);

                                if (apiMessages.stream().noneMatch(m -> "user".equals(m.role()) || "assistant".equals(m.role()))) {
                                    log.warn("No valid user/assistant messages to send. Skipping API call for chat {}, triggerMsgId={}.", chatId, triggeringMessageId);
                                    return Mono.empty();
                                }

	                                // Step 4: Create request and call API (API call is async via WebClient)
	                                DeepSeekChatRequest request = new DeepSeekChatRequest(apiMessages, model); // Add maxTokens etc. if needed from config
	                                log.debug("Sending request for chat {}. API Messages count: {}", chatId, apiMessages.size());
	                                return callDeepSeekApi(request, chatId);
	                            });
	                })
	                .doOnError(e -> log.error("Error in LLM reply generation pipeline for chat {}: {}", chatId, e.getMessage()))
	                .onErrorResume(e -> Mono.empty());
	    }

    // Helper to fetch config (blocking IO)
    private Mono<reactor.util.function.Tuple2<ChatConfig, String>> fetchChatConfig(long chatId) {
        return Mono.fromCallable(() -> chatConfigRepository.findByChannelChatId(chatId)
                        .blockOptional(REPOSITORY_TIMEOUT))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(chatConfigOpt -> {
                    if (chatConfigOpt.isEmpty() || !chatConfigOpt.get().isEnabled()) {
                        log.debug("Chat {} not configured/enabled for LLM.", chatId);
                        return Mono.empty(); // Use empty Mono to signal downstream to stop
                    }
                    ChatConfig config = chatConfigOpt.get();
                    return Mono.just(reactor.util.function.Tuples.of(config, config.getPromptTemplate()));
                })
                // SwitchIfEmpty can provide a default or signal error if config MUST exist
                .switchIfEmpty(Mono.defer(() -> {
                    log.warn("No active ChatConfig found for chat {}. No reply will be generated.", chatId);
                    return Mono.empty(); // Return empty if no config found/enabled
                }));
    }

    // Helper to fetch history and trigger message (blocking IO)
    private Mono<reactor.util.function.Tuple2<List<MessageEntity>, MessageEntity>> fetchHistoryAndTrigger(long chatId, long triggeringMessageId, Integer maxTokens) {
        // Combine history fetching and trigger message fetching
        return resolveContextMessageLimit(chatId)
                .flatMap(resolvedLimit -> {
                    Mono<List<MessageEntity>> historyMono = Mono.fromCallable(() -> {
                        int limit = Math.max(1, resolvedLimit);
                        Pageable contextPageable = PageRequest.of(0, limit);
                        List<MessageEntity> contextMessages = messageRepository.findLastMessagesBefore(chatId, triggeringMessageId, contextPageable)
                                .collectList()
                                .blockOptional(REPOSITORY_TIMEOUT)
                                .orElse(List.of());

                        // Since we got messages in DESC order (newest first), reverse them to get chronological order
                        List<MessageEntity> chronologicalContext = new ArrayList<>(contextMessages);
                        java.util.Collections.reverse(chronologicalContext);

                        log.debug("Fetched {} context messages before triggeringMessageId={} for chat {} (limit={})",
                                chronologicalContext.size(), triggeringMessageId, chatId, limit);

                        return chronologicalContext;
                    }).subscribeOn(Schedulers.boundedElastic());

                    Mono<Optional<MessageEntity>> triggerMono = Mono.fromCallable(() ->
                            messageRepository.findByChatIdAndMessageId(chatId, triggeringMessageId)
                                    .blockOptional(REPOSITORY_TIMEOUT)
                    ).subscribeOn(Schedulers.boundedElastic());

                    return Mono.zip(historyMono, triggerMono)
                            .flatMap(tuple -> {
                                List<MessageEntity> history = tuple.getT1();
                                Optional<MessageEntity> triggerOpt = tuple.getT2();
                                if (triggerOpt.isEmpty()) {
                                    log.error("Trigger message {} not found for chat {} in fetchHistoryAndTrigger", triggeringMessageId, chatId);
                                    return Mono.error(new ResourceNotFoundException("Trigger message not found")); // Signal error
                                }
                                return Mono.just(reactor.util.function.Tuples.of(history, triggerOpt.get()));
                            });
                });
    }

    private Mono<Integer> resolveContextMessageLimit(long chatId) {
        return Mono.fromCallable(() -> {
            int fallbackLimit = Math.max(1, defaultContextLimit);
            try {
                Optional<ContextSettings> settingsOpt = contextSettingsRepository.findByChatConfigChannelChatId(chatId)
                        .blockOptional(REPOSITORY_TIMEOUT);
                if (settingsOpt.isPresent()) {
                    ContextSettings settings = settingsOpt.get();
                    Integer historyCount = settings.getHistoryMessageCount();
                    if (historyCount != null && historyCount > 0) {
                        log.debug("Resolved context limit {} from context_settings for chat {}", historyCount, chatId);
                        return historyCount;
                    }
                    log.debug("Context settings for chat {} missing valid history count ({}), falling back",
                            chatId, historyCount);
                }

                Optional<ChatConfig> chatConfigOpt = chatConfigRepository.findByChannelChatId(chatId)
                        .blockOptional(REPOSITORY_TIMEOUT);
                if (chatConfigOpt.isPresent() && chatConfigOpt.get().getContextWindowSize() != null
                        && chatConfigOpt.get().getContextWindowSize() > 0) {
                    Integer size = chatConfigOpt.get().getContextWindowSize();
                    log.debug("Resolved context limit {} from chat configuration for chat {}", size, chatId);
                    return size;
                }

                log.debug("Using default context limit {} for chat {}", fallbackLimit, chatId);
                return fallbackLimit;
            } catch (Exception ex) {
                log.warn("Failed to resolve context limit for chat {}. Using default {}. Cause: {}", chatId, fallbackLimit, ex.getMessage());
                return fallbackLimit;
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private List<ApiMessage> buildApiMessages(String systemPrompt,
                                              List<MessageEntity> rawHistory,
                                              MessageEntity triggeringMessage,
                                              String botInstanceId,
                                              long selfTelegramUserId) {
        List<ApiMessage> messages = new ArrayList<>();
        log.debug("Building API messages (Raw History + Trigger). Raw history size: {}, Triggering msgId: {}", rawHistory.size(), triggeringMessage.getMessageId());

        // 1. Build the full sequence (history + triggering message).
        List<MessageEntity> fullSequence = new ArrayList<>(rawHistory);
        // Ensure the trigger message is not duplicated if already in history.
        fullSequence.removeIf(msg -> msg.getMessageId().equals(triggeringMessage.getMessageId()));
        fullSequence.add(triggeringMessage); // Append the trigger message at the end.

        LinkedHashMap<Long, Integer> participantIndexBySenderId = new LinkedHashMap<>();
        List<LlmSpeakerLine> speakerLines = new ArrayList<>();

        // 2. Build the utterance sequence.
        for (MessageEntity currentMsg : fullSequence) {
            String currentRole = isSelfMessage(currentMsg, selfTelegramUserId) ? "assistant" : "user";
            
            // Filter out service messages from LLM conversation using message type
            if (currentMsg.getMessageType() != null && !currentMsg.getMessageType().isIncludedInLlmConversation()) {
                log.debug("Filtering out {} from LLM conversation: msgId={}", 
                         currentMsg.getMessageType().getDescription(), currentMsg.getMessageId());
                continue;
            }
            
            // --- Keep text as-is (no formatting) ---
            String textualContent = currentMsg.getContent() != null ? currentMsg.getContent() : "";
            // ------------------------------------------
            String mediaPlaceholder = generateMediaPlaceholder(currentMsg);
            String finalContent = combineContentAndPlaceholder(textualContent, mediaPlaceholder);

            if (finalContent.isEmpty()) {
                log.trace("Skipping empty message msgId={}", currentMsg.getMessageId());
                continue; // Skip fully empty messages
            }

            String speakerPrefix = formatSpeakerPrefix(currentMsg, selfTelegramUserId, participantIndexBySenderId);
            speakerLines.add(new LlmSpeakerLine(currentRole, speakerPrefix + ": " + finalContent));
        }

        // 3. Normalize: first message must be user; merge consecutive roles.
        List<ApiMessage> normalizedConversation = normalizeSpeakerLines(speakerLines);

        // 4. Add the system instruction (with speaker legend).
        String systemWithSpeakers = enrichSystemPrompt(systemPrompt, botInstanceId, selfTelegramUserId, participantIndexBySenderId);
        if (systemWithSpeakers != null && !systemWithSpeakers.isBlank()) {
            messages.add(new ApiMessage("system", systemWithSpeakers));
        }
        messages.addAll(normalizedConversation);

        return messages;
    }

    private boolean isSelfMessage(MessageEntity message, long selfTelegramUserId) {
        if (message == null) {
            return false;
        }
        Long senderId = message.getSenderId();
        if (selfTelegramUserId != 0 && senderId != null && senderId == selfTelegramUserId) {
            return true;
        }
        return message.isOutgoing();
    }

    private String formatSpeakerPrefix(MessageEntity message,
                                       long selfTelegramUserId,
                                       Map<Long, Integer> participantIndexBySenderId) {
        if (isSelfMessage(message, selfTelegramUserId)) {
            return "ME" + formatSpeakerHint(message);
        }

        Long senderId = message != null ? message.getSenderId() : null;
        if (senderId == null) {
            return "UNKNOWN";
        }

        Integer idx = participantIndexBySenderId.get(senderId);
        if (idx == null) {
            idx = participantIndexBySenderId.size() + 1;
            participantIndexBySenderId.put(senderId, idx);
        }
        return "P" + idx + formatSpeakerHint(message);
    }

    private String formatSpeakerHint(MessageEntity message) {
        if (message == null) {
            return "";
        }
        String username = message.getSenderUsername();
        if (username != null && !username.isBlank()) {
            String normalized = username.startsWith("@") ? username : "@" + username;
            return " (" + normalized + ")";
        }

        String first = message.getSenderFirstName();
        String last = message.getSenderLastName();
        String full = (first == null ? "" : first.strip()) + (last == null || last.isBlank() ? "" : " " + last.strip());
        if (!full.isBlank()) {
            return " (" + full + ")";
        }
        return "";
    }

    private List<ApiMessage> normalizeSpeakerLines(List<LlmSpeakerLine> lines) {
        List<ApiMessage> raw = new ArrayList<>();
        if (lines != null) {
            for (LlmSpeakerLine l : lines) {
                if (l == null || l.content == null || l.content.isBlank()) {
                    continue;
                }
                raw.add(new ApiMessage(l.role, l.content.strip()));
            }
        }

        // Drop leading assistant messages
        int start = 0;
        while (start < raw.size() && "assistant".equals(raw.get(start).role())) {
            start++;
        }
        List<ApiMessage> normalized = start == 0 ? raw : new ArrayList<>(raw.subList(start, raw.size()));

        // Merge consecutive roles
        List<ApiMessage> merged = new ArrayList<>();
        ApiMessage last = null;
        for (ApiMessage msg : normalized) {
            if (last == null || !Objects.equals(last.role(), msg.role())) {
                merged.add(msg);
                last = msg;
                continue;
            }
            ApiMessage combined = new ApiMessage(last.role(), last.content() + "\n" + msg.content());
            merged.set(merged.size() - 1, combined);
            last = combined;
        }

        if (downstreamPayloadLoggingEnabled && log.isDebugEnabled()) {
            log.debug("Final API messages prepared ({} messages):", merged.size());
            for (int i = 0; i < merged.size(); i++) {
                ApiMessage msg = merged.get(i);
                log.debug("  [{}]: role={}, content='{}...'", i, msg.role(),
                        msg.content().substring(0, Math.min(100, msg.content().length())));
            }
        }

        return merged;
    }

    private String enrichSystemPrompt(String systemPrompt,
                                     String botInstanceId,
                                     long selfTelegramUserId,
                                     Map<Long, Integer> participantIndexBySenderId) {
        String base = systemPrompt != null ? systemPrompt.strip() : "";

        StringBuilder sb = new StringBuilder();
        if (!base.isBlank()) {
            sb.append(base).append("\n\n");
        }

        sb.append("Conversation speaker mapping:\n");
        sb.append("ME = this account (bot_instance_id=").append(botInstanceId).append(", telegram_user_id=").append(selfTelegramUserId).append(")\n");
        if (participantIndexBySenderId != null && !participantIndexBySenderId.isEmpty()) {
            participantIndexBySenderId.forEach((senderId, idx) -> sb.append("P").append(idx).append(" = participant (sender_id=").append(senderId).append(")\n"));
        }
        sb.append("Each message is prefixed with speaker label like 'ME:' or 'P1:'. Reply in plain text and do NOT include any label prefix like 'ME:' or 'P1:'.\n");

        return sb.toString().strip();
    }

    private record LlmSpeakerLine(String role, String content) { }
    // --- HELPER METHODS ---

    /**
     * Generates a text placeholder for media.
     * Uses simple placeholders without filenames.
     * @param message Message entity
     * @return Placeholder string or empty string
     */
    private String generateMediaPlaceholder(MessageEntity message) {
        if (message.getMediaType() == null || message.getMediaType() == MediaKind.UNKNOWN) {
            return "";
        }
        return switch (message.getMediaType()) {
            case PHOTO -> "[Фото]";
            case VIDEO -> "[Відео]";
            case VOICE -> "[Голосове повідомлення]";
            case AUDIO -> "[Аудіо]";
            case DOCUMENT -> "[Документ]";
            case STICKER -> "[Стікер]";
            case ANIMATION -> "[Анімація]";
            case VIDEO_NOTE -> "[Відео-повідомлення]";
            default -> ""; // For UNKNOWN
        };
    }

    /**
     * Combines text content and the media placeholder.
     * @param text Text part (already formatted)
     * @param placeholder Media placeholder (or empty string)
     * @return Combined string or empty string
     */
    private String combineContentAndPlaceholder(String text, String placeholder) {
        boolean hasText = text != null && !text.isBlank();
        boolean hasPlaceholder = placeholder != null && !placeholder.isBlank();

        if (hasText && hasPlaceholder) {
            return text + "\n" + placeholder;
        } else if (hasText) {
            return text;
        } else if (hasPlaceholder) {
            return placeholder;
        } else {
            return "";
        }
    }

    private Mono<String> callDeepSeekApi(DeepSeekChatRequest request, long chatId) {
        log.debug("Attempting to call DeepSeek API. URL: {}, Model: {}, Messages count: {}",
                apiUrl, request.model(), request.messages().size());

        // --- REQUEST BODY LOGGING ---
        if (downstreamPayloadLoggingEnabled && log.isDebugEnabled()) { // Check logging level
            try {
                // Serialize the request object as JSON.
                String requestBodyJson = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(request); // Pretty printer for readability
                log.debug(">>> DeepSeek Request Body for chat {}:\n{}", chatId, requestBodyJson); // Log JSON
            } catch (JsonProcessingException e) {
                log.warn("Could not serialize DeepSeek request body for logging: {}", e.getMessage());
            }
        }
        // ------------------------------

        return deepSeekWebClient.post()
                .uri(apiUrl)
                .bodyValue(request)
                .retrieve()
                .bodyToMono(DeepSeekChatResponse.class)
                .doOnNext(response -> logDeepSeekResponse(response, chatId))
                .mapNotNull(response -> {
                    if (response != null && response.choices() != null && !response.choices().isEmpty()) {
                        ResponseChoice firstChoice = response.choices().get(0);
                        if (firstChoice != null && firstChoice.message() != null && firstChoice.message().content() != null) {
                            String replyContent = firstChoice.message().content().trim();
                            if (!replyContent.isBlank()) {
                                log.info("Received successful response from DeepSeek for chat {}. Reply length: {}", chatId, replyContent.length());
                                log.trace("DeepSeek Raw Reply: {}", replyContent);
                                return replyContent;
                            }
                        }
                    }
                    log.warn("Received empty or invalid response structure from DeepSeek for chat {}.", chatId);
                    return null;
                })
                .onErrorResume(WebClientResponseException.class, e -> {
                    log.error("Error response from DeepSeek API for chat {}. Status: {}, Body: {}",
                            chatId, e.getStatusCode(), e.getResponseBodyAsString(), e);
                    return Mono.empty();
                })
                .onErrorResume(e -> {
                    if (!(e instanceof WebClientResponseException)) {
                        log.error("Error calling DeepSeek API for chat {}: {}", chatId, e.getMessage(), e);
                    }
                    return Mono.empty();
                });
    }

    private void logDeepSeekResponse(DeepSeekChatResponse response, long chatId) {
        if (!downstreamPayloadLoggingEnabled || !log.isDebugEnabled()) {
            return;
        }
        try {
            String responseBodyJson = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(response);
            log.debug("<<< DeepSeek Response Body for chat {}:\n{}", chatId, responseBodyJson);
        } catch (JsonProcessingException e) {
            log.warn("Could not serialize DeepSeek response body for logging: {}", e.getMessage());
        }
    }



}
