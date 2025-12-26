//package io.github.sekator778.personastandin.scheduler;
//
//import io.github.sekator778.personastandin.domain.Channel;
//import io.github.sekator778.personastandin.repository.ChannelRepository;
//import io.github.sekator778.personastandin.service.ChannelService;
//import io.github.sekator778.personastandin.service.startup.ChatDiscoveryService;
//import org.slf4j.Logger;
//import org.slf4j.LoggerFactory;
//import org.springframework.beans.factory.annotation.Value;
//import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
//import org.springframework.scheduling.annotation.Scheduled;
//import org.springframework.stereotype.Component;
//import org.springframework.transaction.annotation.Transactional;
//import reactor.core.publisher.Flux;
//import reactor.core.publisher.Mono;
//import reactor.core.scheduler.Schedulers;
//
//import java.time.Duration;
//import java.util.List;
//import java.util.Set;
//import java.util.stream.Collectors;
//
///**
// * Scheduler for periodic chat discovery to find new chats where the bot
// * has been added since the last startup or discovery.
// */
//@Component
//@ConditionalOnProperty(name = "scheduler.chat-discovery.enabled", havingValue = "true", matchIfMissing = true)
//public class ChatDiscoveryScheduler {
//
//    private static final Logger log = LoggerFactory.getLogger(ChatDiscoveryScheduler.class);
//
//    private final ChatDiscoveryService chatDiscoveryService;
//    private final ChannelRepository channelRepository;
//    private final ChannelService channelService;
//
//    @Value("${scheduler.chat-discovery.timeout-minutes:10}")
//    private int discoveryTimeoutMinutes;
//
//    public ChatDiscoveryScheduler(
//            ChatDiscoveryService chatDiscoveryService,
//            ChannelRepository channelRepository,
//            ChannelService channelService) {
//        this.chatDiscoveryService = chatDiscoveryService;
//        this.channelRepository = channelRepository;
//        this.channelService = channelService;
//    }
//
//    /**
//     * Scheduled task to discover new chats every 4 hours.
//     * This helps identify chats where the bot was added after startup.
//     */
//    @Deprecated
//    public void discoverNewChats() {
//        log.debug("Starting periodic chat discovery...");
//
//        chatDiscoveryService.discoverAvailableChats()
//                .timeout(Duration.ofMinutes(discoveryTimeoutMinutes))
//                .collectList()
//                .flatMap(this::processDiscoveredChats)
//                .subscribeOn(Schedulers.boundedElastic())
//                .subscribe(
//                        newChatsFound -> {
//                            if (newChatsFound > 0) {
//                                log.info("Discovered {} new chats during periodic check", newChatsFound);
//                            } else {
//                                log.debug("No new chats discovered during periodic check");
//                            }
//                        },
//                        error -> log.error("Periodic chat discovery failed", error)
//                );
//    }
//
//    /**
//     * Daily maintenance task to clean up chat discovery data and verify
//     * existing chat access.
//     */
//    @Scheduled(cron = "0 30 3 * * ?") // Daily at 3:30 AM
//    public void performChatDiscoveryMaintenance() {
//        log.info("Starting chat discovery maintenance...");
//
//        verifyExistingChatAccess()
//                .doOnSuccess(v -> log.info("Chat discovery maintenance completed"))
//                .doOnError(error -> log.error("Chat discovery maintenance failed", error))
//                .subscribe();
//    }
//
//    @Transactional
//    protected Mono<Integer> processDiscoveredChats(List<ChatDiscoveryService.ChatInfo> chatInfos) {
//        return channelRepository.findAll()
//                .map(Channel::getChatId)
//                .collect(Collectors.toSet())
//                .flatMap(existingChatIds ->
//                        // 2. Turn the discovered chat list into a Flux
//                        Flux.fromIterable(chatInfos)
//                                // 3. Keep only chats that are not in the database yet
//                                .filter(chatInfo -> !existingChatIds.contains(chatInfo.chatId()))
//                                // 4. For each NEW chat, call the idempotent service.
//                                //    `flatMap` processes them in parallel (safely).
//                                .flatMap(newChatInfo ->
//                                        channelService.findOrCreateChannelAndConfig(newChatInfo)
//                                                .doOnSuccess(channel -> log.info("Discovered and created new channel/config: {} (ID: {})", channel.getTitle(), channel.getChatId()))
//                                                // On error for one channel, log it and continue with the rest.
//                                                .onErrorResume(error -> {
//                                                    log.error("Failed to process new chat '{}' (ID: {}): {}", newChatInfo.title(), newChatInfo.chatId(), error.getMessage());
//                                                    return Mono.empty(); // Skip the failed item
//                                                })
//                                )
//                                // 5. Count how many new channels were processed successfully
//                                .count()
//                                .map(Long::intValue)
//                );
//    }
//
//    private Mono<Void> verifyExistingChatAccess() {
//        log.debug("Verifying access to existing chats");
//        return channelRepository.findAll()
//                .flatMap(channel -> chatDiscoveryService.canReadMessagesInChat(channel.getChatId())
//                        .timeout(Duration.ofSeconds(30))
//                        .doOnNext(canRead -> {
//                            if (!canRead) {
//                                log.warn("Lost access to chat: {} (ID: {})", channel.getTitle(), channel.getChatId());
//                                // Here you could mark the channel as inaccessible
//                                // or perform other cleanup actions
//                            }
//                        })
//                        .onErrorResume(error -> {
//                            log.warn("Error checking access to chat {}: {}", channel.getChatId(), error.getMessage());
//                            return Mono.just(false); // Treat error as inaccessible for this check
//                        })
//                )
//                .then(); // Complete the Mono<Void> when all checks are done
//    }
//}
