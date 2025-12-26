package io.github.sekator778.personastandin.service.publishing;

import io.github.sekator778.personastandin.telegram.TelegramClientFacade;
import it.tdlight.jni.TdApi;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Implementation of TelegramMessageSender using SimpleTelegramClient.
 */
@Component
public final class TelegramMessageSenderImpl implements TelegramMessageSender {

    private final TelegramClientFacade telegram;

    /**
     * Constructs sender with Telegram client.
     *
     * @param telegram Telegram client
     */
    public TelegramMessageSenderImpl(TelegramClientFacade telegram) {
        this.telegram = telegram;
    }

    @Override
    public Mono<TdApi.Message> send(Long chatId, String text) {
        return Mono.create(sink -> {
            TdApi.InputMessageContent content = new TdApi.InputMessageText(
                new TdApi.FormattedText(text, null),
                null,
                false
            );

            TdApi.SendMessage request = new TdApi.SendMessage(
                chatId,
                0,      // message thread id
                null,   // reply to
                null,   // options
                null,   // reply markup
                content
            );

            telegram.send(request, result -> {
                if (result.isError()) {
                    sink.error(new RuntimeException(
                        "Telegram API error: " + result.getError().message
                    ));
                } else {
                    sink.success(result.get());
                }
            });
        });
    }

    @Override
    public Mono<TdApi.Message> send(Long chatId, Long replyToMessageId, String text) {
        return Mono.create(sink -> {
            TdApi.InputMessageContent content = new TdApi.InputMessageText(
                new TdApi.FormattedText(text, null),
                null,
                false
            );

            TdApi.InputMessageReplyToMessage replyTo = new TdApi.InputMessageReplyToMessage();
            replyTo.chatId = chatId;
            replyTo.messageId = replyToMessageId;

            TdApi.SendMessage request = new TdApi.SendMessage(
                chatId,
                0,      // message thread id
                replyTo, // reply to specific message
                null,   // options
                null,   // reply markup
                content
            );

            telegram.send(request, result -> {
                if (result.isError()) {
                    sink.error(new RuntimeException(
                        "Telegram API error: " + result.getError().message
                    ));
                } else {
                    sink.success(result.get());
                }
            });
        });
    }
}
