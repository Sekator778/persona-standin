package io.github.sekator778.personastandin.service.llm.conversation;

import io.github.sekator778.personastandin.domain.MessageEntity;
import io.github.sekator778.personastandin.service.llm.dto.ApiMessage;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class LlmConversationFormatter {

    public static final String SELF_LABEL = "ME";

    private LlmConversationFormatter() { }

    public record FormatResult(List<ApiMessage> messages, LlmSpeakerContext speakerContext) { }

    public static FormatResult format(List<MessageEntity> contextMessages,
                                      MessageEntity triggeringMessage,
                                      String botInstanceId,
                                      Long selfTelegramUserId) {
        List<MessageEntity> sequence = new ArrayList<>();
        if (contextMessages != null) {
            sequence.addAll(contextMessages);
        }
        if (triggeringMessage != null) {
            sequence.add(triggeringMessage);
        }

        LinkedHashMap<Long, Integer> participantIndexBySenderId = new LinkedHashMap<>();
        List<LlmSpeakerContext.Participant> participants = new ArrayList<>();

        List<ApiMessage> raw = new ArrayList<>();
        for (MessageEntity message : sequence) {
            if (message == null) {
                continue;
            }
            String text = message.getContent();
            if (text == null || text.isBlank()) {
                continue;
            }

            Speaker speaker = resolveSpeaker(message, selfTelegramUserId, participantIndexBySenderId, participants);
            String role = speaker.isSelf() ? "assistant" : "user";
            String content = formatContent(message, speaker);
            raw.add(new ApiMessage(role, content));
        }

        List<ApiMessage> normalized = dropLeadingAssistant(raw);
        List<ApiMessage> merged = mergeConsecutiveRoles(normalized);

        LlmSpeakerContext speakerContext = new LlmSpeakerContext(
                botInstanceId,
                selfTelegramUserId,
                List.copyOf(participants)
        );

        return new FormatResult(List.copyOf(merged), speakerContext);
    }

    private static List<ApiMessage> dropLeadingAssistant(List<ApiMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        int idx = 0;
        while (idx < messages.size() && "assistant".equals(messages.get(idx).role())) {
            idx++;
        }
        return idx == 0 ? messages : new ArrayList<>(messages.subList(idx, messages.size()));
    }

    private static List<ApiMessage> mergeConsecutiveRoles(List<ApiMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        List<ApiMessage> merged = new ArrayList<>();
        ApiMessage last = null;
        for (ApiMessage msg : messages) {
            if (msg == null || msg.content() == null || msg.content().isBlank()) {
                continue;
            }
            if (last == null || !Objects.equals(last.role(), msg.role())) {
                merged.add(msg);
                last = msg;
                continue;
            }
            ApiMessage combined = new ApiMessage(last.role(), last.content() + "\n" + msg.content());
            merged.set(merged.size() - 1, combined);
            last = combined;
        }
        return merged;
    }

    private static Speaker resolveSpeaker(MessageEntity message,
                                         Long selfTelegramUserId,
                                         LinkedHashMap<Long, Integer> participantIndexBySenderId,
                                         List<LlmSpeakerContext.Participant> participantsOut) {
        boolean outgoing = message.isOutgoing();
        Long senderId = message.getSenderId();

        boolean isSelf = false;
        if (selfTelegramUserId != null && selfTelegramUserId != 0) {
            if (senderId != null && selfTelegramUserId.equals(senderId)) {
                isSelf = true;
            } else if (outgoing) {
                isSelf = true;
            }
        } else {
            isSelf = outgoing;
        }

        if (isSelf) {
            return new Speaker(true, SELF_LABEL, senderId);
        }

        if (senderId == null) {
            return new Speaker(false, "UNKNOWN", null);
        }

        Integer idx = participantIndexBySenderId.get(senderId);
        if (idx == null) {
            idx = participantIndexBySenderId.size() + 1;
            participantIndexBySenderId.put(senderId, idx);
            participantsOut.add(new LlmSpeakerContext.Participant(
                    "P" + idx,
                    senderId,
                    safeString(message.getSenderUsername()),
                    safeString(message.getSenderFirstName()),
                    safeString(message.getSenderLastName()),
                    safeString(message.getSenderName())
            ));
        }
        return new Speaker(false, "P" + idx, senderId);
    }

    private static String formatContent(MessageEntity message, Speaker speaker) {
        String hint = speakerHint(message);
        String prefix = speaker.label();
        if (hint != null && !hint.isBlank()) {
            prefix = prefix + " (" + hint + ")";
        }
        return prefix + ": " + message.getContent().strip();
    }

    private static String speakerHint(MessageEntity message) {
        String username = safeString(message.getSenderUsername());
        if (username != null && !username.isBlank()) {
            return username.startsWith("@") ? username : "@" + username;
        }

        String first = safeString(message.getSenderFirstName());
        String last = safeString(message.getSenderLastName());
        String full = (first == null ? "" : first.strip()) + (last == null || last.isBlank() ? "" : " " + last.strip());
        if (!full.isBlank()) {
            return full;
        }

        String name = safeString(message.getSenderName());
        if (name != null && !name.isBlank()) {
            return name;
        }
        return null;
    }

    private static String safeString(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private record Speaker(boolean isSelf, String label, Long senderId) { }
}

