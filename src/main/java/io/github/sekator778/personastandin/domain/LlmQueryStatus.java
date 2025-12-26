package io.github.sekator778.personastandin.domain;

/**
 * Lifecycle state for an orchestrated LLM query.
 */
public enum LlmQueryStatus {
    IN_PROGRESS,
    COMPLETED,
    SKIPPED,
    FAILED
}
