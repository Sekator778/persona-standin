package io.github.sekator778.personastandin.dto;

import java.util.List;

public record DbTableMetaDto(
        String schema,
        String table,
        List<DbColumnDto> columns
) {
}

