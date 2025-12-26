package io.github.sekator778.personastandin.dto;

import io.github.sekator778.personastandin.domain.CommunicationStyle;
import io.github.sekator778.personastandin.domain.ResponseLength;

public record UserUpdateDto(
        String preferredName,
        String preferredTitle,
        CommunicationStyle communicationStyle,
        String personalityTraits,
        String relationshipContext,
        String languagePreference,
        ResponseLength responseLength,
        Boolean aiEnabled
) {
    // Validation helper
    public boolean hasUpdates() {
        return preferredName != null || 
               preferredTitle != null || 
               communicationStyle != null ||
               personalityTraits != null ||
               relationshipContext != null || 
               languagePreference != null ||
               responseLength != null ||
               aiEnabled != null;
    }
}