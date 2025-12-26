package io.github.sekator778.personastandin.dto;

import io.github.sekator778.personastandin.domain.ChatConfig;
import io.github.sekator778.personastandin.domain.RateLimits;
import com.fasterxml.jackson.annotation.JsonProperty;

public record PendingResponseConfigDto(
        @JsonProperty("wait_for_human_replies_count") Integer waitForHumanRepliesCount,
        @JsonProperty("pending_response_delay_seconds") Integer pendingResponseDelaySeconds
) {
    public static PendingResponseConfigDto fromEntities(ChatConfig chatConfig, RateLimits rateLimits) {
        Integer delaySeconds = rateLimits != null ? rateLimits.getPendingResponseDelaySeconds() : null;
        return new PendingResponseConfigDto(
                chatConfig.getWaitForHumanRepliesCount(),
                delaySeconds
        );
    }
}
