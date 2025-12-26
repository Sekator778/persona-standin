package io.github.sekator778.personastandin.scheduler;

import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.service.messagesync.ChannelMessageSynchronizationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;

/**
 * Periodic scheduler that batches message synchronization jobs for channels that
 * have auto-sync enabled. Uses the unified ChannelMessageSynchronizationService
 * so that all decisions happen through a single entry point.
 */
@Component
public final class MessageSyncScheduler {

    private static final Logger log = LoggerFactory.getLogger(MessageSyncScheduler.class);

    private final ChannelMessageSynchronizationService channelMessageSynchronizationService;
    private final BotInstanceProvider botInstanceProvider;
    private final int spreadMinutes;

    public MessageSyncScheduler(ChannelMessageSynchronizationService channelMessageSynchronizationService,
                                BotInstanceProvider botInstanceProvider,
                                @Value("${sync.messages.scheduler.spread-minutes:0}") int spreadMinutes) {
        this.channelMessageSynchronizationService = channelMessageSynchronizationService;
        this.botInstanceProvider = botInstanceProvider;
        this.spreadMinutes = spreadMinutes;
    }

    /**
     * Triggers message synchronization every five hours (default) after a short initial delay.
     * The schedule is configurable via properties:
     * - sync.messages.scheduler.initial-delay-ms (default 60s)
     * - sync.messages.scheduler.rate-ms (default 5h)
     */
    @Scheduled(
            initialDelayString = "${sync.messages.scheduler.initial-delay-ms:60000}",
            fixedRateString = "${sync.messages.scheduler.rate-ms:18000000}"
    )
    public void synchronizeMessagesOnSchedule() {
        log.info("📅 MESSAGE SYNC[{}]: Starting scheduled message synchronization run",
                botInstanceProvider.getInstanceId());

        Mono<ChannelMessageSynchronizationService.MessageSyncSummary> task =
                channelMessageSynchronizationService.synchronizeAutoSyncChannels()
                .subscribeOn(Schedulers.boundedElastic())
                .doOnSuccess(summary -> log.info("📅 MESSAGE SYNC[{}]: Completed run (autoSyncConfigs={}, attempted={}, failed={}, duration={})",
                        botInstanceProvider.getInstanceId(),
                        summary.autoSyncChannels(),
                        summary.syncJobsAttempted(),
                        summary.syncJobsFailed(),
                        summary.duration()));

        scheduleWithInstanceOffset(task)
                .subscribe(
                        unused -> { },
                        error -> log.error("📅 MESSAGE SYNC[{}]: Scheduled run failed",
                                botInstanceProvider.getInstanceId(), error)
                );
    }

    private <T> Mono<T> scheduleWithInstanceOffset(Mono<T> mono) {
        Duration offset = computeOffset(spreadMinutes);
        if (offset.isZero()) {
            return mono;
        }
        log.info("📅 MESSAGE SYNC[{}]: Applying instance offset of {} before execution",
                botInstanceProvider.getInstanceId(), offset);
        return Mono.delay(offset).then(mono);
    }

    private Duration computeOffset(int spreadMinutes) {
        if (spreadMinutes <= 0) {
            return Duration.ZERO;
        }
        int slot = Math.floorMod(botInstanceProvider.getInstanceId().hashCode(), spreadMinutes);
        return Duration.ofMinutes(slot);
    }
}
