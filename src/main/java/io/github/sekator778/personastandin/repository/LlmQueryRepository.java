package io.github.sekator778.personastandin.repository;

import io.github.sekator778.personastandin.domain.LlmQuery;
import org.springframework.data.r2dbc.repository.R2dbcRepository;

public interface LlmQueryRepository extends R2dbcRepository<LlmQuery, Long> {
}
