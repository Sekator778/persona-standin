package io.github.sekator778.personastandin.repository;

import io.github.sekator778.personastandin.domain.LlmQueryMessage;
import org.springframework.data.r2dbc.repository.R2dbcRepository;

public interface LlmQueryMessageRepository extends R2dbcRepository<LlmQueryMessage, Long> {
}
