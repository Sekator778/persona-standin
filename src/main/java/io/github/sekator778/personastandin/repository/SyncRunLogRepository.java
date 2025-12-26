package io.github.sekator778.personastandin.repository;

import io.github.sekator778.personastandin.domain.SyncRunLog;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.r2dbc.repository.R2dbcRepository;
import org.springframework.data.repository.query.Param;
import reactor.core.publisher.Mono;

public interface SyncRunLogRepository extends R2dbcRepository<SyncRunLog, Long> {

    @Modifying
    @Query("""
            UPDATE bot.sync_run_log
               SET status = :status,
                   finished_at = :finishedAt,
                   error_message = :errorMessage,
                   details = CASE WHEN :details IS NULL THEN NULL ELSE CAST(:details AS jsonb) END
             WHERE id = :id
            """)
    Mono<Integer> finalizeRun(@Param("id") Long id,
                              @Param("status") String status,
                              @Param("finishedAt") java.time.Instant finishedAt,
                              @Param("errorMessage") String errorMessage,
                              @Param("details") String details);

    @Modifying
    @Query("""
            UPDATE bot.sync_run_log
               SET channels_populated = :channelsPopulated,
                   chats_discovered = :chatsDiscovered,
                   configs_created = :configsCreated,
                   sync_jobs_started = :syncJobsStarted
             WHERE id = :id
            """)
    Mono<Integer> updateMetrics(@Param("id") Long id,
                                @Param("channelsPopulated") Integer channelsPopulated,
                                @Param("chatsDiscovered") Integer chatsDiscovered,
                                @Param("configsCreated") Integer configsCreated,
                                @Param("syncJobsStarted") Integer syncJobsStarted);
}
