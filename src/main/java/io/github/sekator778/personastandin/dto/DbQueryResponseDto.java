package io.github.sekator778.personastandin.dto;

import java.util.List;

public record DbQueryResponseDto(
        List<String> columns,
        List<List<Object>> rows,
        String sql
) {
}

