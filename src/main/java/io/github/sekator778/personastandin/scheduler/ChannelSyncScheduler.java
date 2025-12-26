package io.github.sekator778.personastandin.scheduler;

import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.service.channels.discovery.ChannelDiscoveryCoordinator;
import io.github.sekator778.personastandin.service.channels.pipeline.ChannelProcessingCoordinator;
import io.github.sekator778.personastandin.service.maintenance.PrimaryChannelLinkService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;

/**
 * Periodic scheduler that runs the channel-processing pipeline (Phase 1-3)
 * and then performs a primary-channel link refresh. This provides a single
 * entry point for all channel synchronization work outside of application startup.
 */
@Component
public final class ChannelSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(ChannelSyncScheduler.class);

    private final ChannelDiscoveryCoordinator channelDiscoveryCoordinator;
    private final ChannelProcessingCoordinator channelProcessingCoordinator;
    private final PrimaryChannelLinkService primaryChannelLinkService;
    private final BotInstanceProvider botInstanceProvider;
    private final int spreadMinutes;

    public ChannelSyncScheduler(ChannelDiscoveryCoordinator channelDiscoveryCoordinator,
                                ChannelProcessingCoordinator channelProcessingCoordinator,
                                PrimaryChannelLinkService primaryChannelLinkService,
                                BotInstanceProvider botInstanceProvider,
                                @Value("${sync.channels.scheduler.spread-minutes:0}") int spreadMinutes) {
        this.channelDiscoveryCoordinator = channelDiscoveryCoordinator;
        this.channelProcessingCoordinator = channelProcessingCoordinator;
        this.primaryChannelLinkService = primaryChannelLinkService;
        this.botInstanceProvider = botInstanceProvider;
        this.spreadMinutes = spreadMinutes;
    }

    /**
     * Runs the channel synchronization pipeline once per day (default 04:00).
     * The cron expression can be overridden via `sync.channels.scheduler.cron`.
     */
    @Scheduled(cron = "${sync.channels.scheduler.cron:0 0 4 * * *}")
    public void synchronizeChannelsOnSchedule() {
        log.info("📅 CHANNEL SYNC[{}]: Starting scheduled channel processing pipeline run",
                botInstanceProvider.getInstanceId());

        Mono<ChannelProcessingCoordinator.PipelineResult> pipeline =
                channelDiscoveryCoordinator.discoverAndPopulateChats()
                .subscribeOn(Schedulers.boundedElastic())
                .doOnSuccess(summary -> log.info("📅 CHANNEL SYNC: Discovery finished (channels={}, failures={}, duration={})",
                        summary.channelsProcessed(), summary.failures(), summary.duration()))
                .onErrorResume(error -> {
                    log.error("📅 CHANNEL SYNC: Discovery failed", error);
                    return Mono.empty();
                })
                .then(channelProcessingCoordinator.processPendingChannels()
                        .subscribeOn(Schedulers.boundedElastic())
                        .flatMap(result -> primaryChannelLinkService.refreshPrimaryChannelLinks()
                                .doOnSuccess(updated -> log.info("📅 CHANNEL SYNC: Primary link refresh completed: {} configs updated", updated))
                                .onErrorResume(error -> {
                                    log.error("📅 CHANNEL SYNC: Primary link refresh failed", error);
                                    return Mono.empty();
                                })
                                .thenReturn(result)));

        scheduleWithInstanceOffset(pipeline)
                .subscribe(
                        result -> log.info("📅 CHANNEL SYNC[{}]: Pipeline finished (phase1={}, phase2={}, phase3={}, duration={})",
                                botInstanceProvider.getInstanceId(),
                                result.phase1Count(), result.phase2Count(), result.phase3Count(), result.duration()),
                        error -> log.error("📅 CHANNEL SYNC[{}]: Scheduled pipeline run failed",
                                botInstanceProvider.getInstanceId(), error)
                );
    }

    private <T> Mono<T> scheduleWithInstanceOffset(Mono<T> pipeline) {
        Duration offset = computeOffset(spreadMinutes);
        if (offset.isZero()) {
            return pipeline;
        }
        log.info("📅 CHANNEL SYNC[{}]: Applying instance offset of {} before execution",
                botInstanceProvider.getInstanceId(), offset);
        return Mono.delay(offset).then(pipeline);
    }

    private Duration computeOffset(int spreadMinutes) {
        if (spreadMinutes <= 0) {
            return Duration.ZERO;
        }
        int slot = Math.floorMod(botInstanceProvider.getInstanceId().hashCode(), spreadMinutes);
        return Duration.ofMinutes(slot);
    }
}
