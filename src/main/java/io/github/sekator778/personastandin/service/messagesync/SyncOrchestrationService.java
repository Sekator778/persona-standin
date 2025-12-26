package io.github.sekator778.personastandin.service.messagesync;

import io.github.sekator778.personastandin.dto.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Service interface for orchestrating chat history synchronization operations.
 * Provides high-level sync management with progress tracking and error handling.
 */
public interface SyncOrchestrationService {

    /**
     * Initiates a new chat history sync operation.
     * 
     * @param request the sync request containing channel ID and depth
     * @param initiatorUserId the user ID who requested the sync
     * @return mono containing the created sync job
     */
    Mono<SyncJobDto> initiateSync(SyncRequestDto request, Long initiatorUserId);

    /**
     * Gets the current status of a sync job.
     * 
     * @param jobId the sync job ID
     * @return mono containing the sync job details
     */
    Mono<SyncJobDto> getSyncJobStatus(Long jobId);

    /**
     * Gets real-time progress updates for a sync job.
     * 
     * @param jobId the sync job ID
     * @return flux of progress updates
     */
    Flux<SyncProgressDto> getSyncProgress(Long jobId);

    /**
     * Cancels a running sync job.
     * 
     * @param jobId the sync job ID
     * @param userId the user requesting cancellation
     * @return mono containing the updated job status
     */
    Mono<SyncJobDto> cancelSync(Long jobId, Long userId);

    /**
     * Gets all sync jobs for a specific channel.
     * 
     * @param channelId the channel ID
     * @return mono containing list of sync jobs
     */
    Mono<List<SyncJobDto>> getChannelSyncHistory(Long channelId);

    /**
     * Gets sync jobs created by a specific user.
     * 
     * @param userId the user ID
     * @return mono containing list of sync jobs
     */
    Mono<List<SyncJobDto>> getUserSyncHistory(Long userId);

    /**
     * Gets active (running or pending) sync jobs across all channels.
     * 
     * @return mono containing list of active sync jobs
     */
    Mono<List<SyncJobDto>> getActiveSyncJobs();

    /**
     * Retries a failed sync job.
     * 
     * @param jobId the failed job ID
     * @param userId the user requesting retry
     * @return mono containing the new sync job
     */
    Mono<SyncJobDto> retrySync(Long jobId, Long userId);

    /**
     * Gets sync configuration for a channel.
     * 
     * @param channelId the channel ID
     * @return mono containing sync configuration
     */
    Mono<SyncConfigurationDto> getSyncConfiguration(Long channelId);

    /**
     * Updates sync configuration for a channel.
     * 
     * @param channelId the channel ID
     * @param config the new configuration
     * @return mono containing updated configuration
     */
    Mono<SyncConfigurationDto> updateSyncConfiguration(Long channelId, SyncConfigurationDto config);

    /**
     * Checks for and initiates automatic syncs for channels with auto-sync enabled.
     * This method is typically called by a scheduler.
     * 
     * @return mono containing count of auto-syncs initiated
     */
    Mono<Integer> processAutoSyncs();

    /**
     * Performs maintenance tasks like cleaning up old completed jobs.
     * 
     * @return mono containing count of jobs cleaned up
     */
    Mono<Integer> performMaintenance();
}