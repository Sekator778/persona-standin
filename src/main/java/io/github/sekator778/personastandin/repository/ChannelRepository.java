package io.github.sekator778.personastandin.repository;

import io.github.sekator778.personastandin.domain.Channel;
import org.springframework.data.r2dbc.repository.Modifying;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.r2dbc.repository.R2dbcRepository;
import org.springframework.data.repository.query.Param;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

public interface ChannelRepository extends R2dbcRepository<Channel, Long> {
    @Query("""
            SELECT *
              FROM tgscan.channels
             WHERE id = :chatId
            """)
    Mono<Channel> findByChatId(@Param("chatId") Long chatId);

    @Query("""
            SELECT *
              FROM tgscan.channels
             WHERE LOWER(title) = LOWER(:title)
            """)
    Mono<Channel> findByTitle(@Param("title") String title);

    @Query("""
            SELECT *
              FROM tgscan.channels
            """)
    Flux<Channel> findAllForInstance();

    @Query("""
            SELECT *
              FROM tgscan.channels
             ORDER BY title NULLS LAST, id
            """)
    Flux<Channel> findAllOrderedForInstance();

    @Query("""
            SELECT COUNT(*)
              FROM tgscan.channels
            """)
    Mono<Long> countForInstance();

    /**
     * Finds high-quality channels from tgscan.channels that are joined
     * but do not have a corresponding configuration in bot.chat_configs.
     * <p>
     * Uses multi-factor weighted scoring to prioritize channels:
     * - 40% channel_score (overall quality assessment, with fallback to raw_keyword_score)
     * - 30% weight (reliability based on message consensus/novelty)
     * - 20% subscribers (audience size, normalized)
     * - 10% recency (activity within last 7 days)
     * <p>
     * IMPORTANT: If channel_score is NULL/0 (not yet calculated), falls back to raw_keyword_score.
     * This allows channel selection to work even before fn_recalc_channel_score() has been run.
     *
     * @param minScore Minimum score threshold for channels
     * @return Flux of unconfigured high-quality channels, sorted by composite quality metric
     */
    @Query("""
            SELECT c.*
            FROM tgscan.channels c
            LEFT JOIN bot.chat_configs cc
              ON c.id = cc.channel_chat_id
            WHERE COALESCE(c.channel_score * 100, c.raw_keyword_score, 0) > :minScore
              AND c.join_status = 'joined'
              AND cc.id IS NULL
            ORDER BY
              -- Multi-factor weighted quality score (0-100 range)
              (
                -- Use channel_score (0-1 range) if available, else fallback to raw_keyword_score (0-100)
                COALESCE(c.channel_score * 100, c.raw_keyword_score, 0) * 0.4 +
                COALESCE(c.weight, 0) * 100 * 0.3 +
                LEAST(100, COALESCE(c.subscribers, 0)::NUMERIC / 1000) * 0.2 +
                CASE WHEN c.last_seen > NOW() - INTERVAL '7 days' THEN 100 ELSE 0 END * 0.1
              ) DESC,
              COALESCE(c.channel_score, c.raw_keyword_score, 0) DESC
            """)
    Flux<Channel> findUnconfiguredHighScoringChannels(@Param("minScore") double minScore);

    /**
     * retrieve channel where count of subscribers more than
     */
    @Query(
            """
                    SELECT c.*
                     FROM tgscan.channels c
                     LEFT JOIN bot.chat_configs cc
                       ON c.id = cc.channel_chat_id
                     where cc.id is null
                       and c.subscribers > :subscribers
                       and c.join_status = 'joined'
                    """)
    Flux<Channel> findUnconfiguredChannelsWithSubscribers(@Param("subscribers") int subscribers);

    /**
     * Finds channels from tgscan.channels that have been discovered by the Python scanner
     * but not yet processed by the Java application (join_status is NULL/empty).
     * These channels need to be checked if the bot is already a member.
     *
     * @return Flux of channels without join_status set
     */
    @Query("""
            SELECT c.*
            FROM tgscan.channels c
            WHERE c.join_status IS NULL OR c.join_status = ''
            LIMIT 1000
            """)
    Flux<Channel> findChannelsWithoutJoinStatus();

    /**
     * Finds channels needing Phase 1 ingestion processing.
     * Selects channels that either:
     * 1. Have never been attempted (last_ingestion_attempt_at IS NULL), OR
     * 2. Last attempt was more than specified days ago
     * <p>
     * Orders by score DESC to prioritize high-quality channels.
     *
     * @param minDaysSinceLastAttempt Minimum days since last ingestion attempt
     * @param limit Maximum number of channels to return
     * @return Flux of channels needing ingestion, ordered by quality score
     */
    @Query("""
            SELECT c.*
            FROM tgscan.channels c
            WHERE (c.last_ingestion_attempt_at IS NULL
                   OR c.last_ingestion_attempt_at < NOW() - (:minDays * INTERVAL '1 day'))
            ORDER BY COALESCE(c.channel_score, c.raw_keyword_score, 0) DESC
            LIMIT :limit
            """)
    Flux<Channel> findChannelsNeedingIngestion(
            @Param("minDays") int minDaysSinceLastAttempt,
            @Param("limit") int limit
    );

    @Query("""
            SELECT *
              FROM tgscan.channels
             WHERE id = :channelPk
            """)
    Mono<Channel> findByInternalId(@Param("channelPk") Long channelPk);

    default Mono<Channel> findByIdForInstance(Long channelPk) {
        if (channelPk == null) {
            return Mono.empty();
        }
        return findByInternalId(channelPk);
    }

    default Flux<Channel> findAllByIdForInstance(Iterable<Long> ids) {
        return Flux.fromIterable(ids)
                .concatMap(this::findByIdForInstance);
    }

    @Modifying
    @Query("""
            UPDATE tgscan.channels
               SET bot_instance_id = array_remove(bot_instance_id, :botInstanceId)
             WHERE id = :chatId
            """)
    Mono<Integer> removeBotInstanceId(@Param("chatId") Long chatId, @Param("botInstanceId") String botInstanceId);
}
