package io.github.sekator778.personastandin.service.orchestration;

import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Lightweight input validation for the orchestrator, using a reactive API for consistency.
 */
@Component
public class ValidationUtil {

    public Mono<Long> requireChatId(Long chatId) {
        if (chatId == null) {
            return Mono.error(new IllegalArgumentException("chatId is required"));
        }
        return Mono.just(chatId);
    }

    public Mono<Long> requireMessageId(Long messageId) {
        if (messageId == null) {
            return Mono.error(new IllegalArgumentException("triggeringMessageId is required"));
        }
        return Mono.just(messageId);
    }
}
