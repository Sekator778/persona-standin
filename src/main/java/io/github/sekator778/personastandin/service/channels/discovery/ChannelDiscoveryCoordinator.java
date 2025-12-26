package io.github.sekator778.personastandin.service.channels.discovery;

import io.github.sekator778.personastandin.domain.Channel;
import io.github.sekator778.personastandin.service.ChannelService;
import io.github.sekator778.personastandin.service.startup.ChatDiscoveryService;
import io.github.sekator778.personastandin.repository.ChatConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Coordinates discovery of chats where the bot is already present and ensures
 * that corresponding Channel/ChatConfig rows exist in the database.
 */
@Service
public class ChannelDiscoveryCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ChannelDiscoveryCoordinator.class);

    private final ChatDiscoveryService chatDiscoveryService;
    private final ChannelService channelService;
    private final ChatConfigRepository chatConfigRepository;

    public ChannelDiscoveryCoordinator(ChatDiscoveryService chatDiscoveryService,
                                       ChannelService channelService,
                                       ChatConfigRepository chatConfigRepository) {
        this.chatDiscoveryService = chatDiscoveryService;
        this.channelService = channelService;
        this.chatConfigRepository = chatConfigRepository;
    }

    /**
     * Discovers available chats through TDLib and persists any missing channel/config records.
     *
     * @return summary of discovery results
     */
    public Mono<DiscoverySummary> discoverAndPopulateChats() {
        Instant start = Instant.now();
        AtomicInteger processed = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();

        log.info("🔍 CHANNEL DISCOVERY: Starting TDLib chat discovery run");

        return chatDiscoveryService.discoverAvailableChats()
                .collectList()
                .flatMapMany(chatInfos -> filterAlreadyConfigured(chatInfos)
                        .flatMapMany(filtered -> reactor.core.publisher.Flux.fromIterable(filtered)))
                .flatMap(chatInfo -> channelService.findOrCreateChannelAndConfig(chatInfo)
                        .doOnSuccess(channel -> processed.incrementAndGet())
                        .onErrorResume(error -> {
                            failures.incrementAndGet();
                            log.warn("🔍 CHANNEL DISCOVERY: Failed to ensure channel {} ({}): {}",
                                    chatInfo.chatId(), chatInfo.title(), error.getMessage());
                            return Mono.error(error);
                        }),
                        4)
                .then(Mono.fromSupplier(() -> {
                    DiscoverySummary summary = new DiscoverySummary(
                            processed.get(),
                            failures.get(),
                            Duration.between(start, Instant.now())
                    );
                    log.info("🔍 CHANNEL DISCOVERY: Completed (processed={}, failed={}, duration={})",
                            summary.channelsProcessed(), summary.failures(), summary.duration());
                    return summary;
                }));
    }

    private Mono<List<ChatDiscoveryService.ChatInfo>> filterAlreadyConfigured(List<ChatDiscoveryService.ChatInfo> chatInfos) {
        if (chatInfos.isEmpty()) {
            return Mono.just(chatInfos);
        }
        Set<Long> ids = chatInfos.stream().map(ChatDiscoveryService.ChatInfo::chatId).collect(Collectors.toSet());
        return chatConfigRepository.findExistingChatIds(ids)
                .collect(Collectors.toSet())
                .map(existing -> {
                    List<ChatDiscoveryService.ChatInfo> filtered = chatInfos.stream()
                            .filter(info -> !existing.contains(info.chatId()))
                            .toList();
                    log.info("🔍 CHANNEL DISCOVERY: total={}, alreadyConfigured={}, toProcess={}",
                            chatInfos.size(), existing.size(), filtered.size());
                    if (!existing.isEmpty()) {
                        log.debug("🔍 CHANNEL DISCOVERY: filtered chatIds={}", existing);
                    }
                    return filtered;
                });
    }

    public record DiscoverySummary(
            int channelsProcessed,
            int failures,
            Duration duration
    ) {}
}
