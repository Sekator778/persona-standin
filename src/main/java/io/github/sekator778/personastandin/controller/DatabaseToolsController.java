package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.dto.MessageCountDto;
import io.github.sekator778.personastandin.dto.MessagePurgeRequestDto;
import io.github.sekator778.personastandin.dto.MessagePurgeResultDto;
import io.github.sekator778.personastandin.repository.MessageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/admin/db")
public class DatabaseToolsController {

    private static final Logger uiLog = LoggerFactory.getLogger("frontend.ui");

    private final MessageRepository messageRepository;

    public DatabaseToolsController(MessageRepository messageRepository) {
        this.messageRepository = messageRepository;
    }

    @GetMapping("/messages/{chatId}/count")
    public Mono<ResponseEntity<MessageCountDto>> countMessages(
            @PathVariable long chatId) {
        uiLog.info("UI:countMessages chatId={}", chatId);
        return messageRepository.countByChatId(chatId)
                .defaultIfEmpty(0L)
                .map(count -> ResponseEntity.ok(new MessageCountDto(chatId, count)));
    }

    @PostMapping("/messages/purge")
    public Mono<ResponseEntity<MessagePurgeResultDto>> purgeMessages(@RequestBody MessagePurgeRequestDto request) {
        if (request == null) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        long chatId = request.chatId();
        if (chatId == 0 || request.confirmChatId() != chatId) {
            return Mono.just(ResponseEntity.badRequest().build());
        }
        uiLog.warn("UI:purgeMessages chatId={} (confirmed)", chatId);

        return messageRepository.countByChatId(chatId)
                .defaultIfEmpty(0L)
                .flatMap(before -> messageRepository.purgeByChatId(chatId)
                        .defaultIfEmpty(0)
                        .map(deleted -> ResponseEntity.ok(new MessagePurgeResultDto(
                                chatId,
                                before,
                                deleted.longValue()
                        ))));
    }
}

