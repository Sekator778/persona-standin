package io.github.sekator778.personastandin.service.orchestration;

import io.github.sekator778.personastandin.domain.Channel;
import io.github.sekator778.personastandin.domain.RateLimits;
import io.github.sekator778.personastandin.repository.ChannelRepository;
import io.github.sekator778.personastandin.repository.RateLimitsRepository;
import io.github.sekator778.personastandin.service.TelegramClientManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Builds a per-message dispatch plan for chat personas:
 * - source of personas is tgscan.channels.bot_instance_id (TEXT[])
 * - validates that each botId has a Telegram client; if not -> removes it from the array and errors
 * - applies chat-scoped daily quota and returns only first N botIds (ordered)
 */
@Component
public class ChatPersonaDispatchPlanner {

    private static final Logger log = LoggerFactory.getLogger(ChatPersonaDispatchPlanner.class);

    private final ChannelRepository channelRepository;
    private final TelegramClientManager telegramClientManager;
    private final RateLimitsRepository rateLimitsRepository;

    @Value("${llm.persona-fanout.daily-quota.reserve-retries:2}")
    private int reserveRetries;

    public ChatPersonaDispatchPlanner(ChannelRepository channelRepository,
                                      TelegramClientManager telegramClientManager,
                                      RateLimitsRepository rateLimitsRepository) {
        this.channelRepository = channelRepository;
        this.telegramClientManager = telegramClientManager;
        this.rateLimitsRepository = rateLimitsRepository;
    }

    public Mono<List<String>> planBotIds(long chatId, Long chatConfigId) {
        return channelRepository.findByChatId(chatId)
                .switchIfEmpty(Mono.error(new IllegalStateException("Channel not found for chatId " + chatId)))
                .map(Channel::getBotInstanceIds)
                .map(this::normalizeAndDedupePreservingOrder)
                .flatMap(botIds -> validateClientsOrFail(chatId, botIds).thenReturn(botIds))
                .flatMap(botIds -> applyDailyQuota(chatId, chatConfigId, botIds, Math.max(0, reserveRetries)));
    }

    private List<String> normalizeAndDedupePreservingOrder(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String botId : raw) {
            String normalized = botId != null ? botId.trim() : null;
            if (normalized == null || normalized.isBlank()) {
                continue;
            }
            seen.add(normalized);
        }
        return new ArrayList<>(seen);
    }

    private Mono<Void> validateClientsOrFail(long chatId, List<String> botIds) {
        if (botIds == null || botIds.isEmpty()) {
            return Mono.empty();
        }

        return Flux.fromIterable(botIds)
                .concatMap(botId -> {
                    if (isCorruptedBotId(botId)) {
                        return channelRepository.removeBotInstanceId(chatId, botId)
                                .doOnNext(updated -> log.error("[Chat {}] Removed corrupted botId={} from tgscan.channels (updatedRows={})",
                                        chatId, botId, updated))
                                .then(Mono.error(new IllegalStateException("Corrupted botId value in tgscan.channels.bot_instance_id: " + botId)));
                    }

                    if (telegramClientManager.getClient(botId) == null) {
                        return channelRepository.removeBotInstanceId(chatId, botId)
                                .doOnNext(updated -> log.error("[Chat {}] Removed botId={} without Telegram client from tgscan.channels (updatedRows={})",
                                        chatId, botId, updated))
                                .then(Mono.error(new IllegalStateException("No Telegram client for botId " + botId + " (removed from tgscan.channels.bot_instance_id)")));
                    }
                    return Mono.empty();
                })
                .then();
    }

    private Mono<List<String>> applyDailyQuota(long chatId, Long chatConfigId, List<String> botIds, int retriesLeft) {
        if (botIds == null || botIds.isEmpty()) {
            return Mono.just(List.of());
        }
        if (chatConfigId == null) {
            log.warn("[Chat {}] Missing chatConfigId while planning persona fan-out (allowing all botIds)", chatId);
            return Mono.just(botIds);
        }

        return ensureRateLimits(chatConfigId)
                .flatMap(limits -> {
                    Integer maxDaily = limits.getMaxMessagesPerDay();
                    Integer currentDaily = limits.getCurrentDailyMessages();

                    if (maxDaily == null || maxDaily <= 0) {
                        return Mono.just(botIds);
                    }

                    int remaining = Math.max(0, maxDaily - (currentDaily != null ? currentDaily : 0));
                    int desired = Math.min(remaining, botIds.size());
                    if (desired <= 0) {
                        log.debug("[Chat {}] Daily quota exhausted (chatConfigId={}, maxDaily={}, currentDaily={})",
                                chatId, chatConfigId, maxDaily, currentDaily);
                        return Mono.just(List.of());
                    }

                    return rateLimitsRepository.reserveDailySlotsIfAllowed(chatConfigId, desired)
                            .map(updated -> updated != null ? updated : 0)
                            .flatMap(updated -> {
                                if (updated > 0) {
                                    List<String> selected = botIds.subList(0, desired);
                                    log.debug("[Chat {}] Persona fan-out planned: selected {} of {} botIds (reserved {} slots, chatConfigId={})",
                                            chatId, selected.size(), botIds.size(), desired, chatConfigId);
                                    return Mono.just(selected);
                                }
                                if (retriesLeft <= 0) {
                                    log.debug("[Chat {}] Failed to reserve daily quota slots after retries (chatConfigId={})", chatId, chatConfigId);
                                    return Mono.just(List.of());
                                }
                                return applyDailyQuota(chatId, chatConfigId, botIds, retriesLeft - 1);
                            });
                });
    }

    private Mono<RateLimits> ensureRateLimits(Long chatConfigId) {
        if (chatConfigId == null) {
            return Mono.just(new RateLimits(null));
        }
        return rateLimitsRepository.findByChatConfigId(chatConfigId)
                .switchIfEmpty(rateLimitsRepository.save(new RateLimits(chatConfigId))
                        .onErrorResume(e -> rateLimitsRepository.findByChatConfigId(chatConfigId))
                        .defaultIfEmpty(new RateLimits(chatConfigId)));
    }

    private boolean isCorruptedBotId(String botId) {
        if (botId == null) {
            return true;
        }
        String trimmed = botId.trim();
        if (trimmed.isBlank()) {
            return true;
        }
        return trimmed.contains("{") || trimmed.contains("}") || trimmed.contains(",");
    }
}
