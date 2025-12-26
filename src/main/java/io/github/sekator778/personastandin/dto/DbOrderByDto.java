package io.github.sekator778.personastandin.dto;

public record DbOrderByDto(
        String column,
        SortDirection direction
) {
}

