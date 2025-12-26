package io.github.sekator778.personastandin.service.persistence;

import io.github.sekator778.personastandin.domain.MediaKind;
import io.github.sekator778.personastandin.domain.MessageEntity;
import io.github.sekator778.personastandin.service.telegram.TelegramSenderInfoService;
import io.github.sekator778.personastandin.service.util.MessageTypeClassifier;
import it.tdlight.jni.TdApi;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Objects;

/**
 * Central place for mapping TdApi.Message into MessageEntity and filling sender fields.
 * Every write into the {@code messages} table should go through this hydrator.
 */
@Service
public final class MessageEntityHydrator {

    private final TelegramSenderInfoService senderInfoService;
    private final MessageTypeClassifier messageTypeClassifier;

    public MessageEntityHydrator(TelegramSenderInfoService senderInfoService,
                                 MessageTypeClassifier messageTypeClassifier) {
        this.senderInfoService = senderInfoService;
        this.messageTypeClassifier = messageTypeClassifier;
    }

    public Mono<MessageEntity> create(long chatId, TdApi.Message msg, String botInstanceId) {
        if (msg == null) {
            return Mono.empty();
        }
        MessageEntity entity = new MessageEntity();
        applyAll(entity, chatId, msg);
        return enrichSender(entity, msg.senderId, botInstanceId).defaultIfEmpty(entity);
    }

    public Mono<Boolean> enrichSenderIfMissing(MessageEntity entity, TdApi.MessageSender sender, String botInstanceId) {
        if (entity == null || sender == null) {
            return Mono.just(false);
        }
        boolean missing = isBlank(entity.getSenderName())
                || isBlank(entity.getSenderUsername())
                || isBlank(entity.getSenderFirstName())
                || isBlank(entity.getSenderLastName());
        if (!missing) {
            return Mono.just(false);
        }
        String beforeName = entity.getSenderName();
        String beforeUsername = entity.getSenderUsername();
        String beforeFirst = entity.getSenderFirstName();
        String beforeLast = entity.getSenderLastName();

        return enrichSender(entity, sender, botInstanceId)
                .map(updated -> !Objects.equals(beforeName, updated.getSenderName())
                        || !Objects.equals(beforeUsername, updated.getSenderUsername())
                        || !Objects.equals(beforeFirst, updated.getSenderFirstName())
                        || !Objects.equals(beforeLast, updated.getSenderLastName()))
                .defaultIfEmpty(false);
    }

    public void applyAll(MessageEntity entity, long chatId, TdApi.Message msg) {
        if (entity == null || msg == null) {
            return;
        }
        entity.setChatId(chatId);

        entity.setTelegramMessageId(msg.id);
        entity.setOutgoing(msg.isOutgoing);
        entity.setDate(Instant.ofEpochSecond(msg.date));
        entity.setEditDate(msg.editDate > 0 ? Instant.ofEpochSecond(msg.editDate) : null);

        MediaKind mediaKind = determineMediaKind(msg.content);
        entity.setMediaType(mediaKind);
        entity.setMediaKind(mediaKind);
        entity.setMediaFilePath(null);
        entity.setMediaPath(null);

        entity.setContent(extractTextContentOnly(msg.content));
        entity.setCaption(extractCaptionText(msg.content));

        setSenderId(entity, msg.senderId);
        applyReplyMetadata(entity, msg.replyTo);
        entity.setForwardFromChatId(extractForwardFromChatId(msg.forwardInfo, msg.senderId));

        if (msg.interactionInfo != null) {
            entity.setViews((long) msg.interactionInfo.viewCount);
            entity.setForwards((long) msg.interactionInfo.forwardCount);
        }

        entity.setRawMessageDump(serializeMessage(msg));
        messageTypeClassifier.classifyAndSetMessageType(entity);
    }

    private Mono<MessageEntity> enrichSender(MessageEntity entity, TdApi.MessageSender sender, String botInstanceId) {
        if (entity == null || sender == null) {
            return Mono.just(entity);
        }

        return senderInfoService.resolve(botInstanceId, sender)
                .doOnNext(info -> applySenderInfo(entity, info))
                .thenReturn(entity)
                .onErrorReturn(entity);
    }

    private void setSenderId(MessageEntity entity, TdApi.MessageSender sender) {
        if (sender instanceof TdApi.MessageSenderUser userSender) {
            entity.setUserId(userSender.userId);
        } else if (sender instanceof TdApi.MessageSenderChat chatSender) {
            entity.setUserId(chatSender.chatId);
        }
    }

    private void applySenderInfo(MessageEntity entity, TelegramSenderInfoService.SenderInfo info) {
        if (entity == null || info == null) {
            return;
        }
        Long senderId = entity.getSenderId();
        if (senderId == null || senderId.equals(info.id())) {
            entity.setUserId(info.id());
        }

        entity.setSenderName(trimToNull(info.senderName()));
        entity.setSenderFirstName(trimToNull(info.senderFirstName()));
        entity.setSenderLastName(trimToNull(info.senderLastName()));
        entity.setUsername(trimToNull(info.senderUsername()));
    }

    private void applyReplyMetadata(MessageEntity entity, TdApi.MessageReplyTo replyTo) {
        ReplyMetadata metadata = extractReplyMetadata(replyTo);
        entity.setReplyToMessageId(metadata.messageId());
        entity.setReplyToChatId(metadata.chatId());
    }

    private ReplyMetadata extractReplyMetadata(TdApi.MessageReplyTo replyTo) {
        if (replyTo instanceof TdApi.MessageReplyToMessage replyToMessage) {
            long chatId = replyToMessage.chatId;
            long msgId = replyToMessage.messageId;
            if (msgId == 0) {
                return new ReplyMetadata(null, null);
            }
            return new ReplyMetadata(msgId, chatId == 0 ? null : chatId);
        }
        return new ReplyMetadata(null, null);
    }

    private Long extractForwardFromChatId(TdApi.MessageForwardInfo forwardInfo, TdApi.MessageSender sender) {
        if (forwardInfo != null && forwardInfo.source != null && forwardInfo.source.chatId != 0) {
            return forwardInfo.source.chatId;
        }
        if (sender instanceof TdApi.MessageSenderChat chatSender) {
            return chatSender.chatId;
        }
        return null;
    }

    private String serializeMessage(TdApi.Message message) {
        return message != null ? message.toString() : null;
    }

    private String extractTextContentOnly(TdApi.MessageContent content) {
        if (content instanceof TdApi.MessageText textContent) {
            return textContent.text != null ? textContent.text.text : null;
        }
        return null;
    }

    private String extractCaptionText(TdApi.MessageContent content) {
        TdApi.FormattedText caption = null;
        switch (content) {
            case TdApi.MessagePhoto p -> caption = p.caption;
            case TdApi.MessageVideo v -> caption = v.caption;
            case TdApi.MessageAnimation a -> caption = a.caption;
            case TdApi.MessageDocument d -> caption = d.caption;
            case TdApi.MessageVoiceNote vo -> caption = vo.caption;
            default -> {
            }
        }
        return (caption != null && caption.text != null) ? caption.text : null;
    }

    private MediaKind determineMediaKind(TdApi.MessageContent content) {
        return switch (content) {
            case TdApi.MessagePhoto p -> MediaKind.PHOTO;
            case TdApi.MessageVideo v -> MediaKind.VIDEO;
            case TdApi.MessageVideoNote vn -> MediaKind.VIDEO_NOTE;
            case TdApi.MessageAnimation a -> MediaKind.ANIMATION;
            case TdApi.MessageDocument d -> MediaKind.DOCUMENT;
            case TdApi.MessageSticker s -> MediaKind.STICKER;
            case TdApi.MessageVoiceNote vo -> MediaKind.VOICE;
            case TdApi.MessageAudio au -> MediaKind.AUDIO;
            default -> MediaKind.UNKNOWN;
        };
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        return trimmed.isBlank() ? null : trimmed;
    }

    private record ReplyMetadata(Long messageId, Long chatId) {
    }
}
