package io.github.sekator778.personastandin.repository;

import io.github.sekator778.personastandin.domain.MessageEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.r2dbc.repository.Query;
import org.springframework.data.r2dbc.repository.R2dbcRepository;
import org.springframework.data.repository.query.Param;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;

public interface MessageRepository extends R2dbcRepository<MessageEntity, Long> {
    @Query("SELECT MAX(message_id) FROM messages WHERE chat_id = :chatId")
    Mono<Long> findMaxMessageIdByChatId(@Param("chatId") Long chatId);

    Mono<Long> countByChatId(Long chatId);

    @Query("""
        SELECT * FROM bot.messages
        WHERE chat_id = :chatId
          AND (message_id = :messageId OR telegram_message_id = :messageId)
        LIMIT 1
    """)
    Mono<MessageEntity> findByChatIdAndMessageId(@Param("chatId") long chatId, @Param("messageId") long messageId);

    Flux<MessageEntity> findByChatIdOrderByIdAsc(long chatId, Pageable pageable);

    @Query("""
        SELECT * FROM bot.messages
        WHERE chat_id = :chatId AND message_id < :beforeMessageId
        ORDER BY message_id DESC
    """)
    Flux<MessageEntity> findLastMessagesBefore(@Param("chatId") long chatId,
                                               @Param("beforeMessageId") long beforeMessageId,
                                               Pageable pageable);

    @Query("""
        SELECT * FROM bot.messages
        WHERE chat_id = :chatId
          AND message_id < :beforeMessageId
          AND date >= :afterTime
        ORDER BY message_id DESC
    """)
    Flux<MessageEntity> findLastMessagesBeforeWithinTimeRange(@Param("chatId") long chatId,
                                                              @Param("beforeMessageId") long beforeMessageId,
                                                              @Param("afterTime") Instant afterTime,
                                                              Pageable pageable);

    @Query("""
        SELECT * FROM bot.messages
        WHERE chat_id = :chatId
          AND is_outgoing = true
          AND date >= :afterTime
        ORDER BY date DESC
    """)
    Flux<MessageEntity> findRecentOutgoingMessages(@Param("chatId") long chatId,
                                                   @Param("afterTime") Instant afterTime,
                                                   Pageable pageable);

    Mono<MessageEntity> findTopByChatIdAndIsOutgoingTrueOrderByDateDesc(long chatId);

    @Query("""
        SELECT DISTINCT m.chat_id FROM bot.messages m
        WHERE NOT EXISTS (
            SELECT 1 FROM tgscan.channels c WHERE c.id = m.chat_id
        )
    """)
    Flux<Long> findChatIdsNotInChannels();

    /**
     * Checks if a message exists for the given channel and telegram message ID.
     * Used by sync system to avoid duplicates.
     */
    Mono<Boolean> existsByChatIdAndTelegramMessageId(Long chatId, Long telegramMessageId);

    /**
     * Alternative method that works with the existing chatId field.
     */
    @Query("""
        SELECT COUNT(*) > 0 FROM bot.messages
        WHERE chat_id = :chatId
          AND (message_id = :messageId OR telegram_message_id = :messageId)
    """)
    Mono<Boolean> existsByChatIdAndMessageId(@Param("chatId") Long chatId, @Param("messageId") Long messageId);

    /**
     * Find recent messages by chat ID ordered by date (most recent first)
     * Used for conversation history in humanization
     */
    Flux<MessageEntity> findByChatIdOrderByDateDesc(@Param("chatId") Long chatId, Pageable pageable);

    /**
     * Find the most recent message by chatId, content, and senderId
     * Used to locate existing messages for LLM processing
     */
    Mono<MessageEntity> findTopByChatIdAndContentAndSenderIdOrderByDateDesc(Long chatId, String content, Long senderId);

    /**
     * Find the most recent message by chatId and content (fallback when senderId is null)
     * Used to locate existing messages for LLM processing
     */
    Mono<MessageEntity> findTopByChatIdAndContentOrderByDateDesc(Long chatId, String content);

    /**
     * Find bot messages in a specific time range for deletion purposes.
     * Searches for outgoing messages (bot's messages) within the specified timestamp range.
     *
     * @param chatId The chat ID to search in
     * @param botUserId The bot's user ID (senderId)
     * @param fromTime Start of time range (Instant)
     * @param toTime End of time range (Instant)
     * @return List of bot messages in the time range, ordered by date descending
     */
    @Query("""
        SELECT * FROM bot.messages
        WHERE chat_id = :chatId
          AND sender_id = :botUserId
          AND is_outgoing = true
          AND date >= :fromTime
          AND date <= :toTime
        ORDER BY date DESC
    """)
    Flux<MessageEntity> findBotMessagesInTimeRange(@Param("chatId") long chatId,
                                                  @Param("botUserId") long botUserId,
                                                  @Param("fromTime") Instant fromTime,
                                                  @Param("toTime") Instant toTime);

    /**
     * Find messages in a chat after specific time, ordered by date ascending
     * Used for context analysis in human-like response system
     */
    Flux<MessageEntity> findByChatIdAndDateAfterOrderByDateAsc(long chatId, Instant afterTime);

    /**
     * Counts human replies to a specific message in a chat since a given timestamp.
     * Human reply criteria:
     * - not outgoing (bot flag is false)
     * - sender_id is positive (real user)
     * - reply_to_message_id matches triggering message
     * - sent after the provided timestamp
     */
    @Query("""
        SELECT COUNT(*)
          FROM bot.messages
         WHERE chat_id = :chatId
           AND reply_to_message_id = :triggeringMessageId
           AND is_outgoing = false
           AND sender_id IS NOT NULL
           AND sender_id > 0
           AND date >= :since
    """)
    Mono<Long> countHumanRepliesSince(@Param("chatId") long chatId,
                                      @Param("triggeringMessageId") long triggeringMessageId,
                                      @Param("since") Instant since);

    @Query("DELETE FROM bot.messages WHERE chat_id = :chatId")
    Mono<Integer> purgeByChatId(@Param("chatId") long chatId);

}
