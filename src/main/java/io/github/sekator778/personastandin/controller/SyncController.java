package io.github.sekator778.personastandin.controller;

import io.github.sekator778.personastandin.config.ConditionalOnHttpEnabled;
import io.github.sekator778.personastandin.dto.*;
import io.github.sekator778.personastandin.service.messagesync.SyncOrchestrationService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * REST controller for managing chat history synchronization operations.
 * Provides endpoints for initiating, monitoring, and managing sync jobs.
 */
@RestController
@ConditionalOnHttpEnabled
@RequestMapping("/api/sync")
public class SyncController {

    private final SyncOrchestrationService syncOrchestrationService;

    public SyncController(SyncOrchestrationService syncOrchestrationService) {
        this.syncOrchestrationService = syncOrchestrationService;
    }

    @PostMapping("/jobs")
    public Mono<ResponseEntity<SyncJobDto>> initiateSync(
            @Valid @RequestBody SyncRequestDto request,
            @RequestHeader(value = "X-User-ID", required = false) Long userId) {
        
        return syncOrchestrationService.initiateSync(request, userId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.badRequest().build());
    }

    @GetMapping("/jobs/{jobId}")
    public Mono<ResponseEntity<SyncJobDto>> getSyncJobStatus(@PathVariable Long jobId) {
        return syncOrchestrationService.getSyncJobStatus(jobId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.notFound().build());
    }

    @GetMapping(value = "/jobs/{jobId}/progress", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<SyncProgressDto> getSyncProgress(@PathVariable Long jobId) {
        return syncOrchestrationService.getSyncProgress(jobId);
    }

    @PostMapping("/jobs/{jobId}/cancel")
    public Mono<ResponseEntity<SyncJobDto>> cancelSync(
            @PathVariable Long jobId,
            @RequestHeader(value = "X-User-ID", required = false) Long userId) {
        
        return syncOrchestrationService.cancelSync(jobId, userId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.badRequest().build());
    }

    @PostMapping("/jobs/{jobId}/retry")
    public Mono<ResponseEntity<SyncJobDto>> retrySync(
            @PathVariable Long jobId,
            @RequestHeader(value = "X-User-ID", required = false) Long userId) {
        
        return syncOrchestrationService.retrySync(jobId, userId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.badRequest().build());
    }

    @GetMapping("/channels/{channelId}/jobs")
    public Mono<ResponseEntity<List<SyncJobDto>>> getChannelSyncHistory(@PathVariable Long channelId) {
        return syncOrchestrationService.getChannelSyncHistory(channelId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.notFound().build());
    }

    @GetMapping("/users/{userId}/jobs")
    public Mono<ResponseEntity<List<SyncJobDto>>> getUserSyncHistory(@PathVariable Long userId) {
        return syncOrchestrationService.getUserSyncHistory(userId)
                .map(ResponseEntity::ok);
    }

    @GetMapping("/jobs/active")
    public Mono<ResponseEntity<List<SyncJobDto>>> getActiveSyncJobs() {
        return syncOrchestrationService.getActiveSyncJobs()
                .map(ResponseEntity::ok);
    }

    @GetMapping("/channels/{channelId}/config")
    public Mono<ResponseEntity<SyncConfigurationDto>> getSyncConfiguration(@PathVariable Long channelId) {
        return syncOrchestrationService.getSyncConfiguration(channelId)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.notFound().build());
    }

    @PutMapping("/channels/{channelId}/config")
    public Mono<ResponseEntity<SyncConfigurationDto>> updateSyncConfiguration(
            @PathVariable Long channelId,
            @Valid @RequestBody SyncConfigurationDto config) {
        
        return syncOrchestrationService.updateSyncConfiguration(channelId, config)
                .map(ResponseEntity::ok)
                .onErrorReturn(ResponseEntity.badRequest().build());
    }

    @PostMapping("/maintenance")
    public Mono<ResponseEntity<MaintenanceResultDto>> performMaintenance() {
        return syncOrchestrationService.performMaintenance()
                .map(cleanedCount -> ResponseEntity.ok(
                    new MaintenanceResultDto(cleanedCount, "Maintenance completed successfully")
                ))
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }

    @PostMapping("/auto-sync")
    public Mono<ResponseEntity<AutoSyncResultDto>> processAutoSyncs() {
        return syncOrchestrationService.processAutoSyncs()
                .map(initiatedCount -> ResponseEntity.ok(
                    new AutoSyncResultDto(initiatedCount, "Auto-sync processing completed")
                ))
                .onErrorReturn(ResponseEntity.internalServerError().build());
    }

    /**
     * Result DTO for maintenance operations.
     */
    public record MaintenanceResultDto(
            Integer itemsProcessed,
            String message
    ) {}

    /**
     * Result DTO for auto-sync operations.
     */
    public record AutoSyncResultDto(
            Integer syncsInitiated,
            String message
    ) {}
}
