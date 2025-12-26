package io.github.sekator778.personastandin.repository;

/**
 * Projection for aggregated search cache statistics.
 */
public record SearchCacheStatistics(
        Long totalResults,
        Long validResults,
        Double avgAccessCount,
        Double avgSearchTime
) {
}
