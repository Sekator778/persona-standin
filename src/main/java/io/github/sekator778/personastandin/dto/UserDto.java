package io.github.sekator778.personastandin.dto;

import io.github.sekator778.personastandin.domain.CommunicationStyle;
import io.github.sekator778.personastandin.domain.ResponseLength;

import java.time.Instant;

public record UserDto(
        Long id,
        Long telegramUserId,
        String firstName,
        String lastName,
        String username,
        String preferredName,
        String preferredTitle,
        CommunicationStyle communicationStyle,
        String personalityTraits,
        String relationshipContext,
        String languagePreference,
        ResponseLength responseLength,
        boolean aiEnabled,
        Instant createdAt,
        Instant lastInteractionAt
) {
    // Factory method to create DTO from entity
    public static UserDto fromEntity(io.github.sekator778.personastandin.domain.User user) {
        return new UserDto(
                user.getId(),
                user.getTelegramUserId(),
                user.getFirstName(),
                user.getLastName(),
                user.getUsername(),
                user.getPreferredName(),
                user.getPreferredTitle(),
                user.getCommunicationStyle(),
                user.getPersonalityTraits(),
                user.getRelationshipContext(),
                user.getLanguagePreference(),
                user.getResponseLength(),
                user.isAiEnabled(),
                user.getCreatedAt(),
                user.getLastInteractionAt()
        );
    }

    public String displayName() {
        if (preferredName != null && !preferredName.isEmpty()) {
            return preferredName;
        } else if (firstName != null && !firstName.isEmpty()) {
            return firstName + (lastName != null ? " " + lastName : "");
        } else {
            return username != null ? "@" + username : "Unknown User";
        }
    }
}