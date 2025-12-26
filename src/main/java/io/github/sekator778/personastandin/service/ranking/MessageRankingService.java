package io.github.sekator778.personastandin.service.ranking;

import reactor.core.publisher.Mono;

/**
 * Service for calculating message importance scores using Python's ranking algorithm
 * Works with existing bot.messages and bot.channels tables
 */
public interface MessageRankingService {
    
    /**
     * Recalculate importance scores for all messages using the ranking algorithm
     * @param halfLifeHours Time decay parameter for importance calculation
     * @return Mono indicating completion
     */
    Mono<Void> recalculateImportance(double halfLifeHours);
    
    /**
     * Calculate content hash for deduplication
     * @param text Message text content
     * @return Content hash string
     */
    String calculateContentHash(String text);
}
