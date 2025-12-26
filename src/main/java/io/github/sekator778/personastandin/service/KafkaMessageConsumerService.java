package io.github.sekator778.personastandin.service;

import io.github.sekator778.personastandin.domain.MessageEntity;
import io.github.sekator778.personastandin.domain.MessageType;
import io.github.sekator778.personastandin.domain.ProblematicChatReason;
import io.github.sekator778.personastandin.dto.KafkaTelegramMessage;
import io.github.sekator778.personastandin.dto.MessageContextDto;
import io.github.sekator778.personastandin.repository.MessageRepository;
import io.github.sekator778.personastandin.service.orchestration.BotContextResolver;
import io.github.sekator778.personastandin.service.orchestration.ChatPersonaDispatchPlanner;
import io.github.sekator778.personastandin.service.orchestration.ResponseOrchestrator;
import io.github.sekator778.personastandin.service.processing.IdempotencyService;
import io.github.sekator778.personastandin.service.persistence.MessagePersistenceService;
import io.github.sekator778.personastandin.service.ratelimit.ResponseRateLimitGate;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import com.fasterxml.jackson.databind.ObjectMapper;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeoutException;


@Service
public class KafkaMessageConsumerService {

    private static final Logger log = LoggerFactory.getLogger(KafkaMessageConsumerService.class);
    private static final Long ADMIN_CHAT_ID = 567654669L;
    private static final Duration PROCESSING_TIMEOUT = Duration.ofMinutes(3);

    private final TelegramClientManager telegramClientManager;
    private final ObjectMapper objectMapper;
    private final MessageRepository messageRepository;
    private final ResponseOrchestrator responseOrchestrator;
    private final IdempotencyService idempotencyService;
    private final ProblematicChatService problematicChatService;
    private final BotContextResolver botContextResolver;
    private final MessagePersistenceService messagePersistenceService;
    private final ResponseRateLimitGate responseRateLimitGate;
    private final ChatPersonaDispatchPlanner chatPersonaDispatchPlanner;

    @Value("${llm.persona-fanout.concurrency:4}")
    private int personaFanOutConcurrency;

    public KafkaMessageConsumerService(TelegramClientManager telegramClientManager,
                                       ObjectMapper objectMapper,
                                       MessageRepository messageRepository,
                                       ResponseOrchestrator responseOrchestrator,
                                       IdempotencyService idempotencyService,
                                       ProblematicChatService problematicChatService,
                                       BotContextResolver botContextResolver,
                                       MessagePersistenceService messagePersistenceService,
                                       ResponseRateLimitGate responseRateLimitGate,
                                       ChatPersonaDispatchPlanner chatPersonaDispatchPlanner) {
        this.telegramClientManager = telegramClientManager;
        this.objectMapper = objectMapper;
        this.messageRepository = messageRepository;
        this.responseOrchestrator = responseOrchestrator;
        this.idempotencyService = idempotencyService;
        this.problematicChatService = problematicChatService;
        this.botContextResolver = botContextResolver;
        this.messagePersistenceService = messagePersistenceService;
        this.responseRateLimitGate = responseRateLimitGate;
        this.chatPersonaDispatchPlanner = chatPersonaDispatchPlanner;
    }

    @KafkaListener(topics = "${kafka.topic.incoming-messages}")
    public void handleIncomingMessage(
            @Payload String message,
            @Header(KafkaHeaders.RECEIVED_KEY) String key,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(KafkaHeaders.RECEIVED_PARTITION) int partition,
            @Header(KafkaHeaders.OFFSET) long offset,
            Acknowledgment acknowledgment) {

        log.info(">>> KAFKA RECV: Raw msg from topic='{}', partition={}, offset={}, key='{}'", topic, partition, offset, key);

        Mono.fromCallable(() -> objectMapper.readValue(message, KafkaTelegramMessage.class))
                .doOnError(e -> log.error("!!! KAFKA RECV ERROR: Deserialization failed. Raw: {}", message, e))
                .flatMap(this::processKafkaMessage)
                .then(Mono.fromRunnable(() -> {
                    log.info("<<< ✅ KAFKA ACK: Acknowledging offset {} for key '{}'", offset, key);
                    acknowledgment.acknowledge(); // <--- ACKNOWLEDGE THE MESSAGE
                })).subscribe(
                        null, // onNext is not needed for Mono<Void>
                        error -> log.error(
                                "💥 UNHANDLED ERROR in Kafka consumer chain for key='{}', offset={}. This shouldn't happen.",
                                key, offset, error
                        )
                );
    }

    private Mono<Void> processKafkaMessage(KafkaTelegramMessage kafkaMessage) {
        // Using original TDLib chat ID directly
        long chatId = kafkaMessage.getChatId();
        long messageId = kafkaMessage.getMessageId();

        String idempotencyKey = chatId + ":" + messageId;
        if (!idempotencyService.checkAndSet(idempotencyKey)) {
            log.warn("Duplicate message received from Kafka for key '{}'. Skipping processing.", idempotencyKey);
            return Mono.empty(); // Duplicate, stop processing
        }

        log.info("<<< KAFKA RECV OK: Deserialized for chat={}, message={}. Starting processing...", chatId, messageId);

        return verifyMessageExists(chatId, messageId)
                // ENTERPRISE: Refactor. Core logic is in a separate method.
                .flatMap(this::filterAndOrchestrateResponse)
                // ENTERPRISE: Global timeout for the entire chain.
                .timeout(PROCESSING_TIMEOUT)
                // ENTERPRISE: Debug logging for all reactive signals.
                // Enable during troubleshooting to see onSubscribe/request/onNext, etc.
                // Disable in production to reduce log noise.
                .log("kafka-message-processor")
                .doOnSuccess(v -> log.info("<<< ✅ KAFKA PROCESSING COMPLETE for chat={}, message={}", chatId, messageId))
                .doOnError(error -> log.error("!!! 💥 KAFKA PROCESSING FAILED for chat={}, message={}: {}", chatId, messageId, error.getMessage(), error))
                // ENTERPRISE: Error handling, including TimeoutException.
                .onErrorResume(error -> {
                    if (error instanceof TimeoutException) {
                        log.error("!!! ⏰ KAFKA PROCESSING TIMEOUT for chat={}, message={}", chatId, messageId);
                        return reportErrorToAdmin(
                                new TimeoutException("Processing timed out after " + PROCESSING_TIMEOUT.getSeconds() + "s"),
                                chatId, messageId
                        );
                    }
                    return reportErrorToAdmin(error, chatId, messageId);
                });
        // FIX: Removed an extra .then() that broke the chain.
    }

    /**
     * ENTERPRISE: New method that encapsulates filtering and orchestrator invocation.
     */
    private Mono<Void> filterAndOrchestrateResponse(MessageEntity messageEntity) {
        log.info("🧠 Starting orchestrated processing for chat={}, message={}",
                messageEntity.getChatId(), messageEntity.getMessageId());

        return problematicChatService.shouldProcess(messageEntity.getChatId())
                .flatMap(shouldProcess -> {
                    if (!shouldProcess) {
                        log.warn("🚫 Skipping processing for problematic chat {} message {}", messageEntity.getChatId(), messageEntity.getMessageId());
                        return Mono.empty();
                    }
                    if (responseRateLimitGate.isChatFullyBlocked(messageEntity.getChatId())) {
                        log.debug("🚫 RateLimitGate: chat {} fully blocked (all known botInstanceIds). Skipping resolveAll for message {}",
                                messageEntity.getChatId(), messageEntity.getMessageId());
                        return Mono.empty();
                    }
                    return botContextResolver.resolveBase(messageEntity.getChatId())
                            .flatMap(base -> chatPersonaDispatchPlanner.planBotIds(messageEntity.getChatId(), base.config() != null ? base.config().getId() : null)
                                    .flatMapMany(botIds -> {
                                        if (botIds == null || botIds.isEmpty()) {
                                            return Flux.empty();
                                        }
                                        responseRateLimitGate.registerKnownBots(messageEntity.getChatId(), botIds);
                                        return Flux.fromIterable(botIds)
                                                .flatMap(botId -> {
                                                    var cfg = new BotContextResolver.ResolvedConfig(
                                                            base.config(),
                                                            base.template(),
                                                            base.rateLimits(),
                                                            base.llmParameters(),
                                                            botId
                                                    );
                                                    return responseOrchestrator.replyWithConfig(
                                                                    messageEntity.getChatId(),
                                                                    messageEntity.getMessageId(),
                                                                    messageEntity.getContent(),
                                                                    cfg,
                                                                    true
                                                            )
                                                            .flatMap(payload -> dispatchOrchestratedResponse(messageEntity, payload, botId))
                                                            .onErrorResume(e -> {
                                                                log.error("Orchestrator failed for chat={}, message={} botInstance={}: {}",
                                                                        messageEntity.getChatId(), messageEntity.getMessageId(), botId, e.getMessage(), e);
                                                                return Mono.empty();
                                                            });
                                                }, Math.max(1, personaFanOutConcurrency));
                                    })
                                    .then());
                });
    }

    /**
     * ENTERPRISE: Verifies message exists in DB with resilient retry strategy.
     * <p>
     * IMPORTANT: This handles eventual consistency between Kafka events and DB commits.
     * In high-throughput systems, Kafka messages may arrive before DB transactions complete.
     * <p>
     * Strategy:
     * - Initial delay: 50ms (allows DB transaction to commit)
     * - Exponential backoff: 100ms → 200ms → 400ms → 800ms → 1600ms
     * - Total retries: 6 (max wait ~3.2 seconds)
     * - Jitter: Prevents thundering herd if multiple consumers hit same issue
     * <p>
     * This maintains throughput while gracefully handling race conditions.
     */
    private Mono<MessageEntity> verifyMessageExists(long chatId, long originalMessageId) {
        return Mono.delay(Duration.ofMillis(50))
                .then(messageRepository.findByChatIdAndMessageId(chatId, originalMessageId))
                .switchIfEmpty(Mono.error(new IllegalStateException("Message not found in DB")))
                .retryWhen(Retry.backoff(6, Duration.ofMillis(100))
                        .maxBackoff(Duration.ofSeconds(2))
                        .jitter(0.5)
                        .doBeforeRetry(retrySignal -> {
                            long attempt = retrySignal.totalRetries() + 1;
                            log.debug("⏳ Eventual consistency wait: Message {} in chat {} not found yet, retry {}/6",
                                    originalMessageId, chatId, attempt);
                        }))
                .doOnError(e -> log.error("!!! KAFKA ABORT: Message {} in chat {} not found after 6 retries (~3.2s). " +
                                "This indicates either: (1) DB write failed, (2) message was deleted, or (3) extreme DB latency.",
                        originalMessageId, chatId));
    }

    private Mono<Void> dispatchOrchestratedResponse(MessageEntity originalMessageEntity, io.github.sekator778.personastandin.dto.ResponsePayload payload, String botId) {
        if (payload == null || payload.content() == null || payload.content().isBlank()) {
            log.info("🚫 ORCH: Empty response generated for chat={}, message={}", originalMessageEntity.getChatId(), originalMessageEntity.getMessageId());
            return Mono.empty();
        }
        return sendTelegramReply(botId, originalMessageEntity.getChatId(), originalMessageEntity.getMessageId(), payload.content())
                .onErrorResume(e -> problematicChatService.markProblematic(originalMessageEntity.getChatId(),
                                ProblematicChatReason.ACCESS_DENIED,
                                e.getMessage())
                        .onErrorResume(markError -> {
                            log.warn("Failed to persist problematic chat {}: {}", originalMessageEntity.getChatId(), markError.getMessage(), markError);
                            return Mono.empty();
                        })
                        .then(Mono.empty()))
                .flatMap(sent -> persistBotReplies(botId, List.of(sent)).then())
                .doOnSuccess(v -> log.info("💬 ORCH RESPONSE SENT for chat={} message={} style={} tone={}",
                        originalMessageEntity.getChatId(), originalMessageEntity.getMessageId(), payload.style(), payload.tone()))
                .onErrorResume(e -> {
                    log.error("!!! ORCH DISPATCH FAILED chat={} message={}: {}", originalMessageEntity.getChatId(), originalMessageEntity.getMessageId(), e.getMessage(), e);
                    return Mono.empty();
                });
    }

    private Mono<List<MessageEntity>> persistBotReplies(String botId, List<TdApi.Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return Mono.just(List.of());
        }
        return Flux.fromIterable(messages)
                .concatMap(msg -> messagePersistenceService.persistMessage(botId, msg.chatId, msg))
                .collectList();
    }

    private Mono<TdApi.Message> sendTelegramReply(String botId, long chatId, long originalMessageId, String cleanedReplyText) {
        if (cleanedReplyText == null || cleanedReplyText.isBlank()) {
            log.info("--- TG SEND SKIP: No reply text provided for chat={}, originalMessageId={}.", chatId, originalMessageId);
            return Mono.empty();
        }

        String finalText = containsAiSelfIdentification(cleanedReplyText) ? getFallbackDeflectionResponse() : cleanedReplyText;
        if (!finalText.equals(cleanedReplyText)) {
            log.warn("CRITICAL: AI self-identification detected, replacing with deflection");
        }

        return showTypingIndicatorAndSendReply(botId, chatId, originalMessageId, finalText);
    }

    private Mono<TdApi.Message> showTypingIndicatorAndSendReply(String botId, long chatId, long originalMessageId, String cleanedReplyText) {
        int typingDuration = calculateTypingDuration(cleanedReplyText);
        log.debug("--- TG TYPING: Showing typing indicator for {}ms for chat={}", typingDuration, chatId);

        Mono<Void> showTypingMono = Mono.create(sink -> {
            TdApi.SendChatAction chatAction = new TdApi.SendChatAction(chatId, 0, new TdApi.ChatActionTyping());
            TelegramClientFacade client = telegramClientManager.getClient(botId);
            if (client == null) {
                log.error("No telegram client found for botId={} when showing typing", botId);
                sink.success();
                return;
            }
            client.send(chatAction, result -> {
                if (result.isError()) {
                    log.debug("Failed to show typing indicator for chat {}: {}", chatId, result.getError());
                }
                sink.success();
            });
        });

        int actualDelay = Math.min(typingDuration, 8000);
        return showTypingMono
                .then(Mono.delay(Duration.ofMillis(actualDelay)))
                .then(sendActualReply(botId, chatId, originalMessageId, cleanedReplyText));
    }

    private Mono<TdApi.Message> sendActualReply(String botId, long chatId, long originalMessageId, String cleanedReplyText) {
        return Mono.create(sink -> {
            TelegramClientFacade client = telegramClientManager.getClient(botId);
            if (client == null) {
                sink.error(new IllegalStateException("No telegram client for botId " + botId));
                return;
            }
            TdApi.InputMessageContent content = new TdApi.InputMessageText(new TdApi.FormattedText(cleanedReplyText, null), null, false);
            TdApi.InputMessageReplyToMessage replyTo = new TdApi.InputMessageReplyToMessage();
            replyTo.chatId = chatId;
            replyTo.messageId = originalMessageId;
            TdApi.SendMessage sendMessageRequest = new TdApi.SendMessage(chatId, 0, replyTo, null, null, content);

            log.debug("--- TG SEND START: Sending reply for chat={}, originalMessageId={}", chatId, originalMessageId);
            client.send(sendMessageRequest, result -> {
                if (result.isError()) {
                    log.error("!!! TG SEND FAIL: chat={}, originalMessageId={}. Error: {}", chatId, originalMessageId, result.getError());
                    sink.error(new IOException("Failed to send Telegram message: " + result.getError().message));
                } else {
                    TdApi.Message sentMessage = result.get();
                    log.info("--- TG SEND OK: chat={}, originalMessageId={}, newBotMsgId={}", chatId, originalMessageId, sentMessage.id);
                    sink.success(sentMessage);
                }
            });
        });
    }

    private Mono<Void> reportErrorToAdmin(Throwable error, long chatId, long originalMessageId) {
        String adminErrorMessage = String.format(
                "🚨 KAFKA PROCESSING ERROR\nChat: %d\nMessage: %d\nError: %s",
                chatId, originalMessageId, error.getMessage()
        );
        return sendAdminReport(adminErrorMessage).then();
    }

    private Mono<TdApi.Message> sendAdminReport(String errorMessage) {
        return Mono.create(sink -> {
            TelegramClientFacade client = telegramClientManager.getAnyClient();
            if (client == null) {
                sink.error(new IllegalStateException("No telegram clients available for admin report"));
                return;
            }
            TdApi.InputMessageContent content = new TdApi.InputMessageText(new TdApi.FormattedText(errorMessage, null), null, false);
            TdApi.SendMessage sendMessageRequest = new TdApi.SendMessage(ADMIN_CHAT_ID, 0, null, null, null, content);
            log.debug("--- ADMIN REPORT: Sending error report to admin chat {}", ADMIN_CHAT_ID);
            client.send(sendMessageRequest, result -> {
                if (result.isError()) {
                    log.error("!!! ADMIN REPORT FAIL: Could not send report. Error: {}", result.getError());
                    sink.error(new IOException("Failed to send admin report: " + result.getError().message));
                } else {
                    log.info("--- ADMIN REPORT OK: Report sent, msgId={}", result.get().id);
                    sink.success(result.get());
                }
            });
        });
    }

    // Helper methods (unchanged)
    private boolean isBotDetectionProbe(MessageEntity originalMessageEntity) {
        if (originalMessageEntity == null) {
            return false;
        }
        // Ignore forwarded/channel posts — they regularly contain "you" or question marks
        if (originalMessageEntity.getForwardFromChatId() != null) {
            return false;
        }
        if (originalMessageEntity.getSenderId() != null && originalMessageEntity.getSenderId() < 0) {
            return false;
        }

        String content = Optional.ofNullable(originalMessageEntity.getContent()).orElse("");
        if (content.isBlank()) {
            return false;
        }
        if (content.length() > 200) {
            return false;
        }

        String lower = content.toLowerCase();
        boolean bruteForce = lower.contains("ты бот") || lower.contains("ви бот") || lower.contains("are you a bot")
                || lower.contains("you're a bot") || lower.contains("bot?") || lower.contains("бот?")
                || lower.contains("бот,") || lower.contains("bot ,") || lower.contains("ботя")
                || lower.contains("бот ") || lower.contains(" bot");

        if (bruteForce) {
            return true;
        }

        MessageContextDto context = MessageContextDto.withHistory(originalMessageEntity.getChatId(), content, List.of(), false);
        return context.containsBotDetectionKeywords();
    }

    private MessageContextDto buildDetectionContext(MessageEntity originalMessageEntity) {
        if (originalMessageEntity == null) {
            return MessageContextDto.basic(0L, "");
        }
        String content = Optional.ofNullable(originalMessageEntity.getContent()).orElse("");
        return MessageContextDto.withHistory(originalMessageEntity.getChatId(), content, List.of(), false).withElevatedSuspicion(true);
    }

    private String truncateForLog(String text) {
        if (text == null) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        return normalized.length() > 80 ? normalized.substring(0, 77) + "..." : normalized;
    }

    private boolean containsAiSelfIdentification(String text) {
        String lower = text.toLowerCase();
        return lower.contains("я бот") || lower.contains("я штучний інтелект") || lower.contains("я ai");
    }

    private String getFallbackDeflectionResponse() {
        String[] deflections = {"Ты чего несёшь?", "Отставь свои тесты.", "Хватит охоты на ботов.", "Смешно. Найди другого."};
        return deflections[(int) (Math.random() * deflections.length)];
    }

    private int calculateTypingDuration(String text) {
        if (text == null || text.isEmpty()) {
            return 1000;
        }
        int baseDuration = (text.length() * 60 * 1000) / 200;
        double variation = 0.8 + (Math.random() * 0.4);
        double complexityMultiplier = text.length() > 500 ? 1.3 : (text.length() > 200 ? 1.1 : 1.0);
        return (int) (baseDuration * variation * complexityMultiplier);
    }

    private static ReplyMetadata extractReplyMetadata(TdApi.MessageReplyTo replyTo) {
        if (replyTo instanceof TdApi.MessageReplyToMessage r) {
            return new ReplyMetadata(r.messageId, r.chatId == 0 ? null : r.chatId);
        }
        return new ReplyMetadata(null, null);
    }

    private record ReplyMetadata(Long messageId, Long chatId) {
    }
}
