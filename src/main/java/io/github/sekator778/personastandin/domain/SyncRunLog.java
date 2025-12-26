package io.github.sekator778.personastandin.domain;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.Instant;

@Table(name = "sync_run_log", schema = "bot")
public class SyncRunLog {

    @Id
    private Long id;

    @Column("run_type")
    private String runType;

    private String status;

    @Column("started_at")
    private Instant startedAt;

    @Column("finished_at")
    private Instant finishedAt;

    @Column("channels_populated")
    private Integer channelsPopulated;

    @Column("chats_discovered")
    private Integer chatsDiscovered;

    @Column("configs_created")
    private Integer configsCreated;

    @Column("sync_jobs_started")
    private Integer syncJobsStarted;

    @Column("error_message")
    private String errorMessage;

    private String details;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getRunType() {
        return runType;
    }

    public void setRunType(String runType) {
        this.runType = runType;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public Integer getChannelsPopulated() {
        return channelsPopulated;
    }

    public void setChannelsPopulated(Integer channelsPopulated) {
        this.channelsPopulated = channelsPopulated;
    }

    public Integer getChatsDiscovered() {
        return chatsDiscovered;
    }

    public void setChatsDiscovered(Integer chatsDiscovered) {
        this.chatsDiscovered = chatsDiscovered;
    }

    public Integer getConfigsCreated() {
        return configsCreated;
    }

    public void setConfigsCreated(Integer configsCreated) {
        this.configsCreated = configsCreated;
    }

    public Integer getSyncJobsStarted() {
        return syncJobsStarted;
    }

    public void setSyncJobsStarted(Integer syncJobsStarted) {
        this.syncJobsStarted = syncJobsStarted;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public String getDetails() {
        return details;
    }

    public void setDetails(String details) {
        this.details = details;
    }
}
