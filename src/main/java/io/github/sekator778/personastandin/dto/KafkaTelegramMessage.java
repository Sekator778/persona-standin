package io.github.sekator778.personastandin.dto;

 /**
  * @author Sekator
 * @created 27 Apr, 2025
  */
public class KafkaTelegramMessage {
    private long chatId;
    private long messageId; // Telegram message ID

    // Required no-args constructor for Jackson
    public KafkaTelegramMessage() {
    }

    public KafkaTelegramMessage(long chatId, long messageId) {
        this.chatId = chatId;
        this.messageId = messageId;
    }

    // Getters and Setters
    public long getChatId() {
        return chatId;
    }

    public void setChatId(long chatId) {
        this.chatId = chatId;
    }

    public long getMessageId() {
        return messageId;
    }

    public void setMessageId(long messageId) {
        this.messageId = messageId;
    }

    @Override
    public String toString() {
        return "KafkaTelegramMessage{" +
                "chatId=" + chatId +
                ", messageId=" + messageId +
                '}';
    }
}
