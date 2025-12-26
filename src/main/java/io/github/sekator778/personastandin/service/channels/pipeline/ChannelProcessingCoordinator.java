package io.github.sekator778.personastandin.service.channels.pipeline;

import io.github.sekator778.personastandin.domain.ProcessingPhase;
import io.github.sekator778.personastandin.repository.ChannelRepository;
import io.github.sekator778.personastandin.repository.ChatConfigRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;

/**
 * Central coordinator for channel processing pipeline.
 * Orchestrates 3-phase sequential processing: RAW → INGESTED → LINKED → CONFIGURED.
 */
@Service
public final class ChannelProcessingCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ChannelProcessingCoordinator.class);
    private static final Duration OPERATION_TIMEOUT = Duration.ofMinutes(10);
    private static final int DEFAULT_BATCH_SIZE = 50;
    private static final int INGESTION_LOOKBACK_DAYS = 5;

    private final ChatConfigRepository chatConfigRepository;
    private final ChannelRepository channelRepository;
    private final ChannelIngestionService ingestionService;
    private final ChannelLinkingService linkingService;
    private final ChannelTemplateApplicationService templateApplicationService;

    public ChannelProcessingCoordinator(
            ChatConfigRepository chatConfigRepository,
            ChannelRepository channelRepository,
            ChannelIngestionService ingestionService,
            ChannelLinkingService linkingService,
            ChannelTemplateApplicationService templateApplicationService) {
        this.chatConfigRepository = chatConfigRepository;
        this.channelRepository = channelRepository;
        this.ingestionService = ingestionService;
        this.linkingService = linkingService;
        this.templateApplicationService = templateApplicationService;
    }

    public Mono<PipelineResult> processPendingChannels() {
        log.info("=================================================================");
        log.info("🔄 Starting channel processing pipeline");
        log.info("=================================================================");

        Instant startTime = Instant.now();

        return runPhase1Batch(DEFAULT_BATCH_SIZE)
                .flatMap(phase1Count -> runPhase2Batch(DEFAULT_BATCH_SIZE)
                        .flatMap(phase2Count -> runPhase3Batch(DEFAULT_BATCH_SIZE)
                                .map(phase3Count -> new PipelineResult(
                                        phase1Count,
                                        phase2Count,
                                        phase3Count,
                                        Duration.between(startTime, Instant.now())
                                ))
                        )
                )
                .doOnSuccess(result -> {
                    log.info("=================================================================");
                    log.info("✅ Channel processing pipeline completed");
                    log.info("Phase 1 (Ingestion): {} channels processed", result.phase1Count());
                    log.info("Phase 2 (Linking): {} channels processed", result.phase2Count());
                    log.info("Phase 3 (Template): {} channels processed", result.phase3Count());
                    log.info("Total duration: {}", result.duration());
                    log.info("=================================================================");
                })
                .timeout(OPERATION_TIMEOUT);
    }

    public Mono<Integer> runPhase1Batch(int batchSize) {
        log.info(">>> Phase 1 (Ingestion): Processing up to {} tgscan channels (last attempt > {} days)",
                batchSize, INGESTION_LOOKBACK_DAYS);

        return channelRepository.findChannelsNeedingIngestion(INGESTION_LOOKBACK_DAYS, batchSize)
                .concatMap(channel -> ingestionService.processChannel(channel)
                        .map(success -> success ? 1 : 0)
                        .onErrorResume(error -> {
                            log.error("Phase 1 failed for tgscan channel {}: {}", channel.getChatId(), error.getMessage());
                            return Mono.just(0);
                        }))
                .reduce(0, Integer::sum)
                .doOnSuccess(count -> log.info(">>> Phase 1 completed: {} channels processed", count))
                .timeout(OPERATION_TIMEOUT);
    }

    public Mono<Integer> runPhase2Batch(int batchSize) {
        log.info(">>> Phase 2 (Linking): Processing up to {} INGESTED channels", batchSize);

        return chatConfigRepository.findByProcessingPhase(ProcessingPhase.INGESTED)
                .take(batchSize)
                .concatMap(config -> linkingService.processChannel(config)
                        .flatMap(success -> {
                            if (success) {
                                config.setProcessingPhase(ProcessingPhase.LINKED);
                                config.setLastPhase2At(Instant.now());
                                config.setLastProcessingError(null);
                                return chatConfigRepository.save(config).thenReturn(1);
                            }
                            return Mono.just(0);
                        })
                        .onErrorResume(error -> {
                            log.error("Phase 2 failed for channel {}: {}", config.getChannelId(), error.getMessage());
                            config.setLastProcessingError("Phase 2: " + error.getMessage());
                            return chatConfigRepository.save(config).thenReturn(0);
                        })
                )
                .reduce(0, Integer::sum)
                .doOnSuccess(count -> log.info(">>> Phase 2 completed: {} channels processed", count))
                .timeout(OPERATION_TIMEOUT);
    }

    public Mono<Integer> runPhase3Batch(int batchSize) {
        log.info(">>> Phase 3 (Template Application): Processing up to {} LINKED channels", batchSize);

        return chatConfigRepository.findByProcessingPhase(ProcessingPhase.LINKED)
                .take(batchSize)
                .concatMap(config -> templateApplicationService.processChannel(config)
                        .flatMap(success -> {
                            if (success) {
                                config.setProcessingPhase(ProcessingPhase.CONFIGURED);
                                config.setLastPhase3At(Instant.now());
                                config.setLastProcessingError(null);
                                return chatConfigRepository.save(config).thenReturn(1);
                            }
                            return Mono.just(0);
                        })
                        .onErrorResume(error -> {
                            log.error("Phase 3 failed for channel {}: {}", config.getChannelId(), error.getMessage());
                            config.setLastProcessingError("Phase 3: " + error.getMessage());
                            return chatConfigRepository.save(config).thenReturn(0);
                        })
                )
                .reduce(0, Integer::sum)
                .doOnSuccess(count -> log.info(">>> Phase 3 completed: {} channels processed", count))
                .timeout(OPERATION_TIMEOUT);
    }

    public record PipelineResult(
            int phase1Count,
            int phase2Count,
            int phase3Count,
            Duration duration
    ) {}
}
