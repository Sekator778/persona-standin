package io.github.sekator778.personastandin.service.startup;

import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.service.channels.discovery.ChannelDiscoveryCoordinator;
import io.github.sekator778.personastandin.service.channels.pipeline.ChannelProcessingCoordinator;
import io.github.sekator778.personastandin.service.messagesync.ChannelMessageSynchronizationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;

/**
 * Central orchestrator for application startup sequence.
 * Ensures proper initialization order:
 * 1. Full chat synchronization (discover all chats)
 * 2. Channel processing pipeline (3-phase: Ingestion → Linking → Template Application)
 *
 * This replaces the event-driven approach with a simple, explicit sequential flow.
 */
@Component
public final class StartupOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(StartupOrchestrator.class);

    private final ChannelDiscoveryCoordinator channelDiscoveryCoordinator;
    private final ChannelMessageSynchronizationService channelMessageSynchronizationService;
    private final ChannelProcessingCoordinator channelProcessingCoordinator;
    private final BotInstanceProvider botInstanceProvider;

    private volatile boolean startupCompleted = false;
    private volatile String orchestratedInstanceId;

    public StartupOrchestrator(
            ChannelDiscoveryCoordinator channelDiscoveryCoordinator,
            ChannelMessageSynchronizationService channelMessageSynchronizationService,
            ChannelProcessingCoordinator channelProcessingCoordinator,
            BotInstanceProvider botInstanceProvider
    ) {
        this.channelDiscoveryCoordinator = channelDiscoveryCoordinator;
        this.channelMessageSynchronizationService = channelMessageSynchronizationService;
        this.channelProcessingCoordinator = channelProcessingCoordinator;
        this.botInstanceProvider = botInstanceProvider;
    }

    /**
     * Orchestrates startup sequence after application is fully ready.
     * Runs asynchronously to not block application startup.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady(ApplicationReadyEvent event) {
        String instanceId = botInstanceProvider.getInstanceId();
        if (startupCompleted && instanceId.equals(orchestratedInstanceId)) {
            log.debug("StartupOrchestrator[{}]: Initialization pipeline already completed, skipping", instanceId);
            return;
        }

        log.info("=================================================================================");
        log.info("StartupOrchestrator[{}]: Application is ready, starting initialization pipeline...", instanceId);
        log.info("=================================================================================");

        // Small delay to ensure TDLib client is fully ready
        Mono.delay(Duration.ofSeconds(20))
                .then(performStartupSequence())
                .subscribeOn(Schedulers.boundedElastic())
                .doOnSuccess(unused -> {
                    startupCompleted = true;
                    orchestratedInstanceId = botInstanceProvider.getInstanceId();
                    log.info("=================================================================================");
                    log.info("StartupOrchestrator[{}]: Initialization pipeline completed successfully",
                            botInstanceProvider.getInstanceId());
                    log.info("=================================================================================");
                })
                .doOnError(error -> {
                    startupCompleted = true;
                    orchestratedInstanceId = botInstanceProvider.getInstanceId();
                    log.error("=================================================================================");
                    log.error("StartupOrchestrator[{}]: Initialization pipeline failed",
                            botInstanceProvider.getInstanceId());
                    log.error("Error: {}", error.getMessage(), error);
                    log.error("Application will continue in degraded mode");
                    log.error("=================================================================================");
                })
                .subscribe();
    }

    /**
     * Performs the complete startup sequence in order.
     * Each step depends on the previous one completing successfully.
     */
    private Mono<Void> performStartupSequence() {
        return Mono.fromRunnable(() -> log.info(">>> STEP 1: Discovering existing chats via TDLib..."))
                .then(channelDiscoveryCoordinator.discoverAndPopulateChats())
                .doOnSuccess(summary -> log.info(">>> STEP 1 COMPLETE: Discovery finished (channels={}, failures={}, duration={})",
                        summary.channelsProcessed(), summary.failures(), summary.duration()))
                .then(Mono.fromRunnable(() -> log.info(">>> STEP 2: Starting automatic message synchronization...")))
                .then(channelMessageSynchronizationService.synchronizeAutoSyncChannels())
                .doOnSuccess(summary -> {
                    log.info(">>> STEP 2 COMPLETE: Message synchronization finished");
                    log.info("    - Auto-sync channels: {}", summary.autoSyncChannels());
                    log.info("    - Sync jobs attempted: {}", summary.syncJobsAttempted());
                    log.info("    - Sync jobs failed: {}", summary.syncJobsFailed());
                    log.info("    - Duration: {}", summary.duration());
                })
                .then(Mono.fromRunnable(() -> log.info(">>> STEP 3: Starting channel processing pipeline...")))
                .then(channelProcessingCoordinator.processPendingChannels())
                .doOnSuccess(result -> {
                    log.info(">>> STEP 3 COMPLETE: Channel processing pipeline finished");
                    log.info("    - Phase 1 (Ingestion): {} channels processed", result.phase1Count());
                    log.info("    - Phase 2 (Linking): {} channels processed", result.phase2Count());
                    log.info("    - Phase 3 (Template): {} channels processed", result.phase3Count());
                    log.info("    - Total duration: {}", result.duration());
                })
                .then();
    }
}
