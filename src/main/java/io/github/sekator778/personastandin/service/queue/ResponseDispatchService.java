package io.github.sekator778.personastandin.service.queue;

import io.github.sekator778.personastandin.service.publishing.TelegramMessageSender;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Service responsible for dispatching responses either immediately or through the pending queue.
 *
 * This service acts as a decision point between immediate response delivery and queued delivery
 * based on chat configuration (waitForHumanRepliesCount).
 *
 * Dispatch logic:
 * - If waitForHumanRepliesCount < 0: Send immediately (default behavior)
 * - If waitForHumanRepliesCount >= 0: Enqueue and wait for human replies
 */
@Service
public final class ResponseDispatchService {

    private static final Logger log = LoggerFactory.getLogger(ResponseDispatchService.class);

    private final TelegramMessageSender telegramMessageSender;

    public ResponseDispatchService(TelegramMessageSender telegramMessageSender) {
        this.telegramMessageSender = telegramMessageSender;
    }

    /**
     * Dispatches a response based on chat configuration.
     * Either sends immediately or enqueues for later delivery.
     *
     * @param chatId the chat ID
     * @param triggeringMessageId the message that triggered this response
     * @return mono of sent message (if sent immediately) or empty (if enqueued)
     */
    public Mono<DispatchResult> dispatch(Long chatId, Long triggeringMessageId, String responseText) {
        if (responseText == null || responseText.isBlank()) {
            return Mono.just(DispatchResult.skipped("empty response"));
        }
        return telegramMessageSender.send(chatId, triggeringMessageId, responseText)
                .map(sent -> DispatchResult.sentImmediately(sent))
                .doOnError(e -> log.error("Dispatch failed for chat={}, message={}: {}", chatId, triggeringMessageId, e.getMessage(), e))
                .onErrorResume(e -> Mono.just(DispatchResult.failed(e.getMessage())));
    }

    /**
     * Result of dispatch operation.
     */
    public record DispatchResult(
            DispatchType type,
            Object pendingResponseId,
            Object sentMessage,
            String reason
    ) {
        public static DispatchResult sentImmediately(TdApi.Message sentMessage) {
            return new DispatchResult(DispatchType.SENT_IMMEDIATELY, null, sentMessage, null);
        }

        public static DispatchResult enqueued(Long pendingResponseId) {
            return new DispatchResult(DispatchType.ENQUEUED, pendingResponseId, null, null);
        }

        public static DispatchResult skipped(String reason) {
            return new DispatchResult(DispatchType.SKIPPED, null, null, reason);
        }

        public static DispatchResult failed(String reason) {
            return new DispatchResult(DispatchType.FAILED, null, null, reason);
        }

        public boolean wasSent() {
            return type == DispatchType.SENT_IMMEDIATELY;
        }

        public boolean wasEnqueued() {
            return type == DispatchType.ENQUEUED;
        }
    }

    public enum DispatchType {
        SENT_IMMEDIATELY,
        ENQUEUED,
        SKIPPED,
        FAILED
    }
}
