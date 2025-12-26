package io.github.sekator778.personastandin.service.publishing;

import it.tdlight.jni.TdApi;
import reactor.core.publisher.Mono;

/**
 * Interface for sending messages to Telegram chats.
 * Abstracts Telegram API interaction for testability.
 */
public interface TelegramMessageSender {

    /**
     * Sends text message to Telegram chat.
     *
     * @param chatId target chat ID
     * @param text message text (may contain HTML)
     * @return mono with sent message details
     */
    Mono<TdApi.Message> send(Long chatId, String text);

    /**
     * Sends text message as a reply to a specific message in Telegram chat.
     *
     * @param chatId target chat ID
     * @param replyToMessageId ID of the message to reply to
     * @param text message text (may contain HTML)
     * @return mono with sent message details
     */
    Mono<TdApi.Message> send(Long chatId, Long replyToMessageId, String text);
}
