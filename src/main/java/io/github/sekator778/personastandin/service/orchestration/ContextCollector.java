package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.ContextSettings;
import io.github.sekator778.personastandin.domain.MessageEntity;
import io.github.sekator778.personastandin.repository.ContextSettingsRepository;
import io.github.sekator778.personastandin.repository.MessageRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Conversation context collector: fetches recent messages and builds a summary
 * so the LLM understands the thread. Encapsulates the old MessageContextService.
 */
@Component
public class ContextCollector {

    private static final Logger log = LoggerFactory.getLogger(ContextCollector.class);
    private static final int DEFAULT_CONTEXT_MESSAGES = 10;
    private static final int DEFAULT_CONTEXT_HOURS = 24;
    private static final int DEFAULT_MAX_CONTEXT_LENGTH = 4000;

    private final MessageRepository messageRepository;
    private final ContextSettingsRepository contextSettingsRepository;

    public ContextCollector(MessageRepository messageRepository,
                            ContextSettingsRepository contextSettingsRepository) {
        this.messageRepository = messageRepository;
        this.contextSettingsRepository = contextSettingsRepository;
    }

    /**
     * Returns context and summary for the given message.
     */
    public Mono<ConversationContext> collect(long chatId, long triggeringMessageId) {
        return getSettings(chatId)
                .flatMap(settings -> messageRepository.findByChatIdAndMessageId(chatId, triggeringMessageId)
                        .flatMap(triggering -> resolveWindow(chatId, triggeringMessageId, settings)
                                .flatMap(windowSize -> collectMessages(chatId, triggeringMessageId, settings, windowSize)
                                        .map(msgs -> {
                                                log.debug("[Chat {}] Collected {} context messages (window={}, hours={}) for triggering {}",
                                                        chatId, msgs.size(), windowSize, settings.getMaxContextHours(), triggeringMessageId);
                                            return buildContext(settings, triggering, msgs);
                                        })))
                        .switchIfEmpty(Mono.fromCallable(() -> {
                            log.warn("[Chat {}] Triggering message {} not found", chatId, triggeringMessageId);
                            return ConversationContext.empty();
                        })))
                .defaultIfEmpty(ConversationContext.empty());
    }

    private Mono<ContextSettings> getSettings(long chatId) {
        return contextSettingsRepository.findByChatConfigChannelChatId(chatId)
                .defaultIfEmpty(defaultSettings());
    }

    private ContextSettings defaultSettings() {
        ContextSettings defaults = new ContextSettings();
        defaults.setMaxContextMessages(DEFAULT_CONTEXT_MESSAGES);
        defaults.setMaxContextHours(DEFAULT_CONTEXT_HOURS);
        defaults.setMaxContextLength(DEFAULT_MAX_CONTEXT_LENGTH);
        defaults.setIncludeUserInfo(true);
        defaults.setIncludeTimeStamps(false);
        defaults.setIncludeMediaDescriptions(true);
        defaults.setContextSummaryEnabled(false);
        return defaults;
    }

    private Mono<Integer> resolveWindow(long chatId, long triggeringMessageId, ContextSettings settings) {
        Integer maxMessages = settings.getMaxContextMessages();
        if (maxMessages != null && maxMessages > 0) {
            return Mono.just(maxMessages);
        }
        log.debug("[Chat {}] No maxContextMessages set, using default {}", chatId, DEFAULT_CONTEXT_MESSAGES);
        return Mono.just(DEFAULT_CONTEXT_MESSAGES);
    }

    private Mono<List<MessageEntity>> collectMessages(long chatId,
                                                      long triggeringMessageId,
                                                      ContextSettings settings,
                                                      int windowSize) {
        Integer maxHours = settings.getMaxContextHours();
        Flux<MessageEntity> flux;

        if (maxHours != null && maxHours > 0) {
            Instant cutoff = Instant.now().minusSeconds(maxHours * 3600L);
            Pageable pageable = PageRequest.of(0, windowSize);
            log.debug("[Chat {}] Fetching context messages before msgId={} within {}h limit, pageSize={}", chatId, triggeringMessageId, maxHours, windowSize);
            flux = messageRepository.findLastMessagesBeforeWithinTimeRange(chatId, triggeringMessageId, cutoff, pageable);
        } else {
            Pageable pageable = PageRequest.of(0, windowSize);
            log.debug("[Chat {}] Fetching context messages before msgId={} without time limit, pageSize={}", chatId, triggeringMessageId, windowSize);
            flux = messageRepository.findLastMessagesBefore(chatId, triggeringMessageId, pageable);
        }

        return flux.collectList()
                .map(msgs -> {
                    boolean includeMedia = settings != null && settings.isIncludeMediaDescriptions();
                    List<MessageEntity> filtered = msgs.stream()
                            .filter(m -> {
                                if (m == null) {
                                    return false;
                                }
                                String content = m.getContent();
                                if (content != null && !content.isBlank()) {
                                    return true;
                                }
                                if (!includeMedia) {
                                    return false;
                                }
                                String caption = m.getCaption();
                                return (caption != null && !caption.isBlank()) || m.getMediaType() != null;
                            })
                            .collect(Collectors.toList());

                    List<MessageEntity> chronological = new ArrayList<>(filtered);
                    Collections.reverse(chronological);
                        log.debug("[Chat {}] Context messages pulled: {} ids={}", chatId, chronological.size(),
                                chronological.stream().map(MessageEntity::getMessageId).toList());
                    return chronological;
                });
    }

    private ConversationContext buildContext(ContextSettings settings,
                                             MessageEntity triggering,
                                             List<MessageEntity> contextMessages) {
        String summary = buildSummary(contextMessages, triggering, settings);
        int totalMessages = contextMessages.size() + 1;
        int totalChars = summary.length();

        return new ConversationContext(contextMessages, triggering, summary, totalMessages, totalChars);
    }

    private String buildSummary(List<MessageEntity> contextMessages,
                                MessageEntity triggering,
                                ContextSettings settings) {
        boolean includeMedia = settings != null && settings.isIncludeMediaDescriptions();
        String triggerText = extractTextForContext(triggering, includeMedia);
        if (settings.getMaxContextLength() != null && settings.getMaxContextLength() > 0) {
            String combined = triggerText + "\n\n" + contextMessages.stream()
                    .map(msg -> extractTextForContext(msg, includeMedia))
                    .filter(c -> c != null && !c.isBlank())
                    .collect(Collectors.joining("\n"));
            return combined.length() > settings.getMaxContextLength()
                    ? combined.substring(0, settings.getMaxContextLength())
                    : combined;
        }
        return triggerText != null ? triggerText : "";
    }

    private String extractTextForContext(MessageEntity message, boolean includeMedia) {
        if (message == null) {
            return "";
        }
        String content = message.getContent();
        if (content != null && !content.isBlank()) {
            return content;
        }
        if (!includeMedia) {
            return "";
        }
        String caption = message.getCaption();
        if (caption != null && !caption.isBlank()) {
            return caption;
        }
        if (message.getMediaType() != null) {
            return "(media: " + message.getMediaType().name() + ")";
        }
        return "";
    }

    /**
     * Simple DTO for conversation context so the orchestrator avoids direct domain objects.
     */
    public record ConversationContext(List<MessageEntity> contextMessages,
                                      MessageEntity triggeringMessage,
                                      String summary,
                                      int totalMessages,
                                      int totalCharacters) {
        public static ConversationContext empty() {
            return new ConversationContext(Collections.emptyList(), null, "", 0, 0);
        }

        public boolean isEmpty() {
            return triggeringMessage == null || totalMessages == 0;
        }
    }
}
