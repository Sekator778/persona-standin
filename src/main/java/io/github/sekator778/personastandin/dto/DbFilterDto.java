package io.github.sekator778.personastandin.dto;

public record DbFilterDto(
        String column,
        DbFilterOp op,
        Object value
) {
}

