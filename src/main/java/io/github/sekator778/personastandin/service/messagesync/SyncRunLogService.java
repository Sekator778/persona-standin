package io.github.sekator778.personastandin.service.messagesync;

import io.github.sekator778.personastandin.domain.SyncRunLog;
import io.github.sekator778.personastandin.repository.SyncRunLogRepository;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Instant;

@Service
public class SyncRunLogService {

    private final SyncRunLogRepository repository;

    public SyncRunLogService(SyncRunLogRepository repository) {
        this.repository = repository;
    }

    public Mono<SyncRunLog> startRun(String runType) {
        SyncRunLog log = new SyncRunLog();
        log.setRunType(runType);
        log.setStatus("RUNNING");
        log.setStartedAt(Instant.now());
        log.setChannelsPopulated(0);
        log.setChatsDiscovered(0);
        log.setConfigsCreated(0);
        log.setSyncJobsStarted(0);
        return repository.save(log);
    }

    public Mono<Void> updateMetrics(Long id,
                                    int channelsPopulated,
                                    int chatsDiscovered,
                                    int configsCreated,
                                    int syncJobsStarted) {
        return repository.updateMetrics(id, channelsPopulated, chatsDiscovered, configsCreated, syncJobsStarted)
                .then();
    }

    public Mono<Void> finalizeSuccess(Long id, String details) {
        return repository.finalizeRun(id, "COMPLETED", Instant.now(), null, details).then();
    }

    public Mono<Void> finalizeFailure(Long id, String errorMessage, String details) {
        return repository.finalizeRun(id, "FAILED", Instant.now(), errorMessage, details).then();
    }
}
