package io.github.sekator778.personastandin.service.messagesync;

import io.github.sekator778.personastandin.config.BotInstanceProvider;
import io.github.sekator778.personastandin.domain.*;
import io.github.sekator778.personastandin.dto.*;
import io.github.sekator778.personastandin.exception.ResourceNotFoundException;
import io.github.sekator778.personastandin.exception.SyncDisabledException;
import io.github.sekator778.personastandin.repository.*;
import io.github.sekator778.personastandin.service.cache.SyncEnabledChatsCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class SyncOrchestrationServiceImpl implements SyncOrchestrationService {

    private static final Logger log = LoggerFactory.getLogger(SyncOrchestrationServiceImpl.class);

    private final SyncJobRepository syncJobRepository;
    private final SyncConfigurationRepository syncConfigRepository;
    private final ChannelRepository channelRepository;
    private final ChatConfigRepository chatConfigRepository;
    private final SyncExecutionService syncExecutionService;
    private final SyncEnabledChatsCache syncEnabledChatsCache;
    private final BotInstanceProvider botInstanceProvider;

    private final Map<Long, Sinks.Many<SyncProgressDto>> progressSinks = new ConcurrentHashMap<>();

    public SyncOrchestrationServiceImpl(
            SyncJobRepository syncJobRepository,
            SyncConfigurationRepository syncConfigRepository,
            ChannelRepository channelRepository,
            ChatConfigRepository chatConfigRepository,
            SyncExecutionService syncExecutionService,
            SyncEnabledChatsCache syncEnabledChatsCache,
            BotInstanceProvider botInstanceProvider) {
        this.syncJobRepository = syncJobRepository;
        this.syncConfigRepository = syncConfigRepository;
        this.channelRepository = channelRepository;
        this.chatConfigRepository = chatConfigRepository;
        this.syncExecutionService = syncExecutionService;
        this.syncEnabledChatsCache = syncEnabledChatsCache;
        this.botInstanceProvider = botInstanceProvider;
    }

    @Override
    public Mono<SyncJobDto> initiateSync(SyncRequestDto request, Long initiatorUserId) {
        log.info("Initiating sync for channel {} with depth {} days by user {}", request.channelId(), request.syncDepthDays(), initiatorUserId);

        return channelRepository.findByChatId(request.channelId())
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Channel not found: " + request.channelId())))
                .flatMap(channel -> syncEnabledChatsCache.find(request.channelId())
                        .switchIfEmpty(Mono.error(new IllegalStateException("ChatConfig not found or sync disabled for channel " + request.channelId())))
                        .flatMap(chatConfig -> {
                            if (!chatConfig.isSyncEnabled()) {
                                return Mono.error(new SyncDisabledException(channel.getChatId(), channel.getTitle()));
                            }
                            return syncConfigRepository.findByChannelId(channel.getId())
                                    .switchIfEmpty(Mono.defer(() -> createDefaultSyncConfiguration(channel)))
                                    .flatMap(syncConfig -> {
                                        if (!syncConfig.isValidSyncDepth(request.syncDepthDays())) {
                                            return Mono.error(new IllegalArgumentException(String.format("Invalid sync depth %d days. Maximum allowed: %d days", request.syncDepthDays(), syncConfig.getMaxSyncDepthDays())));
                                        }
                                        return syncJobRepository.countActiveJobsByChannelId(channel.getId())
                                                .flatMap(activeSyncs -> {
                                                    if (!request.forceSync() && activeSyncs >= syncConfig.getMaxConcurrentSyncs()) {
                                                        return Mono.error(new IllegalStateException(String.format("Channel %s already has %d active sync(s). Maximum allowed: %d", channel.getTitle(), activeSyncs, syncConfig.getMaxConcurrentSyncs())));
                                                    }
                                                    SyncJob syncJob = new SyncJob(channel.getId(), request.syncDepthDays(), initiatorUserId);
                                                    syncJob.setBotInstanceId(botInstanceProvider.getInstanceId());
                                                    return syncJobRepository.save(syncJob)
                                                            .doOnSuccess(this::startAsyncSync)
                                                            .map(savedJob -> SyncJobDto.fromEntity(savedJob, channel));
                                                });
                                    });
                        }));
    }

    @Override
    public Mono<SyncJobDto> getSyncJobStatus(Long jobId) {
        return syncJobRepository.findById(jobId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Sync job not found: " + jobId)))
                .flatMap(job -> channelRepository.findByIdForInstance(job.getChannelId())
                        .switchIfEmpty(Mono.error(new ResourceNotFoundException("Channel not found for job: " + jobId)))
                        .map(channel -> SyncJobDto.fromEntity(job, channel)));
    }

    @Override
    public Flux<SyncProgressDto> getSyncProgress(Long jobId) {
        Sinks.Many<SyncProgressDto> sink = progressSinks.computeIfAbsent(jobId, id -> Sinks.many().multicast().onBackpressureBuffer());
        return sink.asFlux()
                .doFinally(signal -> {
                    if (sink.currentSubscriberCount() == 0) {
                        progressSinks.remove(jobId);
                    }
                });
    }

    @Override
    public Mono<SyncJobDto> cancelSync(Long jobId, Long userId) {
        return syncJobRepository.findById(jobId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Sync job not found: " + jobId)))
                .flatMap(job -> {
                    if (!job.getStatus().isActive()) {
                        return Mono.error(new IllegalStateException("Cannot cancel job in status: " + job.getStatus()));
                    }
                    return syncExecutionService.cancelSync(jobId)
                            .then(Mono.fromCallable(() -> {
                                job.setStatus(SyncStatus.CANCELLED);
                                job.setCompletedAt(LocalDateTime.now());
                                return job;
                            }))
                            .flatMap(syncJobRepository::save)
                            .flatMap(savedJob -> channelRepository.findByIdForInstance(savedJob.getChannelId())
                                    .map(channel -> {
                                        notifyProgress(SyncProgressDto.failed(jobId, channel.getChatId(), "Sync cancelled by user"));
                                        log.info("Sync job {} cancelled by user {}", jobId, userId);
                                        return SyncJobDto.fromEntity(savedJob, channel);
                                    }));
                });
    }

    @Override
    public Mono<List<SyncJobDto>> getChannelSyncHistory(Long channelId) {
        return channelRepository.findByChatId(channelId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Channel not found: " + channelId)))
                .flatMapMany(channel -> syncJobRepository.findByChannelIdOrderByCreatedAtDesc(channel.getId())
                        .map(job -> SyncJobDto.summaryFromEntity(job, channel)))
                .collectList();
    }

    @Override
    public Mono<List<SyncJobDto>> getUserSyncHistory(Long userId) {
        return syncJobRepository.findByCreatedByUserIdOrderByCreatedAtDesc(userId)
                .collectList()
                .flatMap(this::mapJobsToDtosWithChannels);
    }

    @Override
    public Mono<List<SyncJobDto>> getActiveSyncJobs() {
        return syncJobRepository.findByStatus(SyncStatus.IN_PROGRESS.name())
                .collectList()
                .flatMap(this::mapJobsToDtosWithChannels);
    }

    private Mono<List<SyncJobDto>> mapJobsToDtosWithChannels(List<SyncJob> jobs) {
        if (jobs.isEmpty()) {
            return Mono.just(List.of());
        }
        Set<Long> channelIds = jobs.stream().map(SyncJob::getChannelId).collect(Collectors.toSet());
        return channelRepository.findAllByIdForInstance(channelIds)
                .collectMap(Channel::getId)
                .map(channelMap -> jobs.stream()
                        .map(job -> {
                            Channel channel = channelMap.get(job.getChannelId());
                            return channel != null ? SyncJobDto.summaryFromEntity(job, channel) : null;
                        })
                        .filter(Objects::nonNull)
                        .collect(Collectors.toList()));
    }

    @Override
    public Mono<SyncJobDto> retrySync(Long jobId, Long userId) {
        return syncJobRepository.findById(jobId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Sync job not found: " + jobId)))
                .flatMap(originalJob -> {
                    if (originalJob.getStatus() != SyncStatus.FAILED) {
                        return Mono.error(new IllegalStateException("Can only retry failed jobs"));
                    }
                    return channelRepository.findByIdForInstance(originalJob.getChannelId())
                            .flatMap(channel -> {
                                SyncRequestDto retryRequest = new SyncRequestDto(channel.getChatId(), originalJob.getSyncDepthDays(), false);
                                return initiateSync(retryRequest, userId);
                            });
                });
    }

    @Override
    public Mono<SyncConfigurationDto> getSyncConfiguration(Long channelId) {
        return channelRepository.findByChatId(channelId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Channel not found: " + channelId)))
                .flatMap(channel -> syncConfigRepository.findByChannelId(channel.getId())
                        .switchIfEmpty(Mono.defer(() -> createDefaultSyncConfiguration(channel)))
                        .map(syncConfig -> SyncConfigurationDto.fromEntity(syncConfig, channel)));
    }

    @Override
    public Mono<SyncConfigurationDto> updateSyncConfiguration(Long channelId, SyncConfigurationDto configDto) {
        return channelRepository.findByChatId(channelId)
                .switchIfEmpty(Mono.error(new ResourceNotFoundException("Channel not found: " + channelId)))
                .flatMap(channel -> syncConfigRepository.findByChannelId(channel.getId())
                        .defaultIfEmpty(new SyncConfiguration(channel.getId()))
                        .flatMap(config -> {
                            if (config.getBotInstanceId() == null) {
                                config.setBotInstanceId(botInstanceProvider.getInstanceId());
                            }
                            config.setDefaultSyncDepthDays(configDto.defaultSyncDepthDays());
                            config.setMaxSyncDepthDays(configDto.maxSyncDepthDays());
                            config.setAutoSyncEnabled(configDto.autoSyncEnabled());
                            config.setAutoSyncIntervalDays(configDto.autoSyncIntervalDays());
                            config.setMaxConcurrentSyncs(configDto.maxConcurrentSyncs());
                            return syncConfigRepository.save(config);
                        })
                        .map(syncConfig -> SyncConfigurationDto.fromEntity(syncConfig, channel)));
    }

    @Override
    public Mono<Integer> processAutoSyncs() {
        return syncConfigRepository.findConfigurationsDueForAutoSync(LocalDateTime.now())
                .flatMap(config -> channelRepository.findByIdForInstance(config.getChannelId())
                        .flatMap(channel -> chatConfigRepository.findByChannelChatId(channel.getChatId())
                                .filter(ChatConfig::isSyncEnabled)
                                .flatMap(chatConfig -> {
                                    if (config.getDefaultSyncDepthDays() != null) {
                                        SyncRequestDto request = new SyncRequestDto(channel.getChatId(), config.getDefaultSyncDepthDays(), false);
                                        return initiateSync(request, null)
                                                .doOnSuccess(job -> {
                                                    config.markAutoSyncCompleted();
                                                    syncConfigRepository.save(config).subscribe();
                                                })
                                                .thenReturn(1);
                                    }
                                    return Mono.just(0);
                                })
                                .defaultIfEmpty(0))
                        .defaultIfEmpty(0))
                .reduce(0, Integer::sum)
                .doOnSuccess(initiated -> log.info("Processed auto-syncs: {} initiated.", initiated));
    }

    @Override
    public Mono<Integer> performMaintenance() {
        Mono<Integer> cleanedMono = syncJobRepository.findJobsForCleanup(LocalDateTime.now().minusDays(30))
                .map(SyncJob::getId)
                .collectList()
                .flatMap(jobIds -> {
                    jobIds.forEach(progressSinks::remove);
                    return syncJobRepository.deleteAllById(jobIds).thenReturn(jobIds.size());
                });

        Mono<Integer> stuckMono = syncJobRepository.findStuckJobs(LocalDateTime.now().minusHours(6))
                .flatMap(stuckJob -> {
                    stuckJob.markAsFailed("Job timed out");
                    return syncJobRepository.save(stuckJob)
                            .doOnSuccess(job -> channelRepository.findByIdForInstance(job.getChannelId()).subscribe(channel ->
                                    notifyProgress(SyncProgressDto.failed(job.getId(), channel.getChatId(), "Job timed out"))));
                })
                .count()
                .map(Long::intValue);

        return Mono.zip(cleanedMono, stuckMono)
                .doOnSuccess(tuple -> log.info("Maintenance completed: {} old jobs cleaned, {} stuck jobs marked as failed", tuple.getT1(), tuple.getT2()))
                .map(tuple -> tuple.getT1() + tuple.getT2());
    }

    private void startAsyncSync(SyncJob job) {
        syncExecutionService.executeSync(job)
                .doOnNext(this::notifyProgress)
                .doOnComplete(() -> {
                    job.markAsCompleted();
                    syncJobRepository.save(job).subscribe();
                    channelRepository.findByIdForInstance(job.getChannelId()).subscribe(c -> notifyProgress(SyncProgressDto.completed(job.getId(), c.getChatId(), job.getMessagesProcessed())));
                    log.info("Sync job {} completed successfully", job.getId());
                })
                .doOnError(e -> {
                    log.error("Sync job {} failed", job.getId(), e);
                    job.markAsFailed(e.getMessage());
                    syncJobRepository.save(job).subscribe();
                    channelRepository.findByIdForInstance(job.getChannelId()).subscribe(c -> notifyProgress(SyncProgressDto.failed(job.getId(), c.getChatId(), e.getMessage())));
                })
                .subscribeOn(Schedulers.boundedElastic())
                .subscribe();
    }

    private void notifyProgress(SyncProgressDto progress) {
        Sinks.Many<SyncProgressDto> sink = progressSinks.get(progress.jobId());
        if (sink != null) {
            sink.tryEmitNext(progress);
        }
    }

    private Mono<SyncConfiguration> createDefaultSyncConfiguration(Channel channel) {
        SyncConfiguration config = new SyncConfiguration(channel.getId());
        config.setDefaultSyncDepthDays(30);
        config.setMaxSyncDepthDays(365);
        config.setAutoSyncEnabled(false);
        config.setAutoSyncIntervalDays(7);
        config.setMaxConcurrentSyncs(1);
        config.setBotInstanceId(botInstanceProvider.getInstanceId());
        return syncConfigRepository.save(config);
    }
}
