package io.github.sekator778.personastandin.service.messagesync;

import io.github.sekator778.personastandin.domain.Channel;
import io.github.sekator778.personastandin.domain.SyncJob;
import io.github.sekator778.personastandin.dto.SyncProgressDto;
import io.github.sekator778.personastandin.repository.ChannelRepository;
import io.github.sekator778.personastandin.service.persistence.MessagePersistenceService;
import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class SyncExecutionServiceImpl implements SyncExecutionService {

    private static final Logger log = LoggerFactory.getLogger(SyncExecutionServiceImpl.class);
    private static final Duration BASE_DELAY = Duration.ofMillis(500); // Base delay between requests
    private static final int MAX_RETRIES = 5; // Max retries on rate limit
    private static final int BATCH_SIZE = 50; // Smaller batch size to reduce load

    private final TelegramClientFacade client;
    private final MessagePersistenceService messagePersistenceService;
    private final ChannelRepository channelRepository;

    private final Set<Long> cancelledJobs = ConcurrentHashMap.newKeySet();

    public SyncExecutionServiceImpl(TelegramClientFacade client,
                                  MessagePersistenceService messagePersistenceService,
                                  ChannelRepository channelRepository) {
        this.client = client;
        this.messagePersistenceService = messagePersistenceService;
        this.channelRepository = channelRepository;
    }

    @Override
    public Flux<SyncProgressDto> executeSync(SyncJob job) {
        return channelRepository.findByIdForInstance(job.getChannelId())
                .switchIfEmpty(Mono.error(new IllegalStateException("Channel not found for sync job: " + job.getId())))
                .flatMapMany(channel ->
                        Flux.just(SyncProgressDto.started(job.getId(), channel.getChatId()))
                                .concatWith(fetchPagesRecursively(job, channel, 0L, new AtomicLong(0), new AtomicLong(0)))
                )
                .onErrorResume(e -> {
                    log.error("Sync job {} failed for chat {}: {}", job.getId(), job.getChannelId(), e.getMessage(), e);
                    return Flux.just(SyncProgressDto.failed(job.getId(), job.getChannelId(), e.getMessage()));
                })
                .doOnCancel(() -> cancelledJobs.add(job.getId()))
                .doFinally(signalType -> cancelledJobs.remove(job.getId()));
    }

    private Flux<SyncProgressDto> fetchPagesRecursively(SyncJob job, Channel channel, long fromMsgId, AtomicLong totalProcessed, AtomicLong totalSeen) {
        if (cancelledJobs.contains(job.getId())) {
            return Flux.just(SyncProgressDto.failed(job.getId(), channel.getChatId(), "Cancelled by user"));
        }

        return fetchMessageBatch(channel.getChatId(), fromMsgId)
                .delayElement(BASE_DELAY) // Rate limiting between batches
                .flatMapMany(messages -> {
                    if (messages.messages == null || messages.messages.length == 0) {
                        return Flux.just(SyncProgressDto.completed(job.getId(), channel.getChatId(), totalProcessed.get()));
                    }

                    long oldestMsgIdInBatch = Arrays.stream(messages.messages).mapToLong(m -> m.id).min().orElse(0L);
                    long currentSeen = totalSeen.addAndGet(messages.messages.length);

                    return Flux.fromArray(messages.messages)
                            .takeWhile(msg -> job.getSyncFromDate() == null || !LocalDateTime.ofInstant(Instant.ofEpochSecond(msg.date), ZoneOffset.UTC).isBefore(job.getSyncFromDate()))
                            .concatMap(msg -> messagePersistenceService.persistMessage(channel.getChatId(), msg)
                                    .doOnSuccess(v -> totalProcessed.incrementAndGet())
                                    .onErrorResume(e -> {
                                        log.warn("Failed to persist message {} for job {}: {}", msg.id, job.getId(), e.getMessage());
                                        return Mono.empty();
                                    }))
                            .then(Mono.just(1)) // Signal batch completion
                            .flatMapMany(ignored -> {
                                SyncProgressDto progress = SyncProgressDto.processing(job.getId(), channel.getChatId(), totalProcessed.get(), currentSeen, "Batch processed");
                                boolean dateLimitReached = Arrays.stream(messages.messages).anyMatch(msg -> job.getSyncFromDate() == null || !LocalDateTime.ofInstant(Instant.ofEpochSecond(msg.date), ZoneOffset.UTC).isBefore(job.getSyncFromDate()));

                                if (dateLimitReached || oldestMsgIdInBatch == 0) {
                                    return Flux.just(progress, SyncProgressDto.completed(job.getId(), channel.getChatId(), totalProcessed.get()));
                                } else {
                                    // Recursive call
                                    return Flux.just(progress)
                                            .concatWith(fetchPagesRecursively(job, channel, oldestMsgIdInBatch, totalProcessed, new AtomicLong(currentSeen)));
                                }
                            });
                })
                .onErrorResume(e -> {
                    log.warn("Sync job {} hit error while fetching chat {} fromMsgId {}: {}", job.getId(), channel.getChatId(), fromMsgId, e.getMessage());
                    return Flux.just(SyncProgressDto.failed(job.getId(), channel.getChatId(), e.getMessage()));
                });
    }

    private Mono<TdApi.Messages> fetchMessageBatch(long chatId, long fromMsgId) {
        return fetchMessageBatchWithRetry(chatId, fromMsgId, 0);
    }

    private Mono<TdApi.Messages> fetchMessageBatchWithRetry(long chatId, long fromMsgId, int retryCount) {
        return Mono.<TdApi.Messages>create(sink -> {
            var request = new TdApi.GetChatHistory(chatId, fromMsgId, 0, BATCH_SIZE, false);
            client.send(request, result -> {
                if (result.isError()) {
                    TdApi.Error error = result.getError();
                    sink.error(new TelegramRateLimitException(error.message, error.code));
                } else {
                    sink.success(result.get());
                }
            });
        })
        .onErrorResume(TelegramRateLimitException.class, ex -> {
            if (retryCount >= MAX_RETRIES) {
                log.error("❌ Max retries ({}) exhausted for chat {}. Giving up.", MAX_RETRIES, chatId);
                return Mono.error(new RuntimeException("Failed to fetch messages after " + MAX_RETRIES + " retries due to rate limiting"));
            }

            // On rate limit, extract wait time and retry.
            Duration waitTime = extractWaitTime(ex.getMessage());
            log.warn("⏱️ Rate limit hit for chat {}. Telegram says wait {}s. Retry {}/{} after delay...",
                    chatId, waitTime.getSeconds(), retryCount + 1, MAX_RETRIES);

            return Mono.delay(waitTime)
                    .flatMap(tick -> fetchMessageBatchWithRetry(chatId, fromMsgId, retryCount + 1));
        })
        .doOnError(RuntimeException.class, e -> {
            if (!(e instanceof TelegramRateLimitException)) {
                log.error("TDLib error for chat {}: {}", chatId, e.getMessage());
            }
        });
    }

    /**
     * Extracts the wait time from "Too Many Requests: retry after X" error messages.
     */
    private Duration extractWaitTime(String errorMessage) {
        try {
            if (errorMessage != null && errorMessage.contains("retry after")) {
                String[] parts = errorMessage.split("retry after ");
                if (parts.length > 1) {
                    int seconds = Integer.parseInt(parts[1].trim().split("\\s+")[0]);
                    // Add a small buffer to the requested wait time.
                    return Duration.ofSeconds(seconds + 2);
                }
            }
        } catch (Exception e) {
            log.warn("Failed to parse retry time from error message: {}", errorMessage);
        }
        // Default to 5 seconds.
        return Duration.ofSeconds(5);
    }

    /**
     * Exception used for Telegram rate-limit errors.
     */
    private static class TelegramRateLimitException extends RuntimeException {
        private final int errorCode;

        public TelegramRateLimitException(String message, int errorCode) {
            super(message);
            this.errorCode = errorCode;
        }

        public int getErrorCode() {
            return errorCode;
        }
    }

    @Override
    public Mono<Void> cancelSync(Long jobId) {
        return Mono.fromRunnable(() -> {
            cancelledJobs.add(jobId);
            log.info("Cancellation requested for sync job {}", jobId);
        });
    }
}
