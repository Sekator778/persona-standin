package io.github.sekator778.personastandin.dto;

import io.github.sekator778.personastandin.domain.ActionType;
import io.github.sekator778.personastandin.domain.RestrictionType;
import com.fasterxml.jackson.annotation.JsonProperty;

public record TopicRestrictionDto(
        Long id,
        @JsonProperty("chat_config_id") Long chatConfigId,
        @JsonProperty("restriction_name") String restrictionName,
        @JsonProperty("restriction_type") RestrictionType restrictionType,
        String keywords,
        String categories,
        @JsonProperty("action_type") ActionType actionType,
        @JsonProperty("custom_response") String customResponse,
        boolean active
) {
    // Factory method to create DTO from entity
    public static TopicRestrictionDto fromEntity(io.github.sekator778.personastandin.domain.TopicRestriction restriction) {
        return new TopicRestrictionDto(
                restriction.getId(),
                restriction.getChatConfigId(),
                restriction.getRestrictionName(),
                restriction.getRestrictionType(),
                restriction.getKeywords(),
                restriction.getCategories(),
                restriction.getActionType(),
                restriction.getCustomResponse(),
                restriction.isActive()
        );
    }

    // Factory method for creation requests (without ID)
    public static TopicRestrictionDto forCreation(
            Long chatConfigId,
            String restrictionName,
            RestrictionType restrictionType,
            String keywords,
            ActionType actionType
    ) {
        return new TopicRestrictionDto(
                null, chatConfigId, restrictionName, restrictionType,
                keywords, null, actionType, null, true
        );
    }
}