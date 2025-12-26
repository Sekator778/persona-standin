package io.github.sekator778.personastandin.domain;

import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Objects;

@Table("messages")
public class MessageEntity {
    @Id
    private Long id; // DB ID

    @Column("chat_id")
    private Long chatId;

    @Column("message_id")
    private Long messageId; // Telegram Message ID

    @Column("content")
    private String content;

    @Column("caption")
    private String caption;

    @Column("date")
    private Instant date;

    @Column("media_type")
    private MediaKind mediaType;

    @Column("media_file_path")
    private String mediaFilePath;

    @Column("is_outgoing")
    private boolean isOutgoing; // True if sent by this user bot

    // Sender information
    @Column("sender_id")
    private Long senderId; // Telegram User ID of the sender (null for channels/service messages)

    @Column("sender_name")
    private String senderName; // Display name of the sender at the time of message

    @Column("sender_username")
    private String senderUsername; // Telegram @username of the sender

    @Column("sender_first_name")
    private String senderFirstName; // First name of the sender

    @Column("sender_last_name")
    private String senderLastName; // Last name of the sender

    @Column("edit_date")
    private Instant editDate;

    // Sync-related fields
    @Column("imported_from_sync")
    private Boolean importedFromSync = false; // Whether this message was imported via sync operation

    @Column("sync_job_id")
    private Long syncJobId; // ID of the sync job that imported this message

    @Column("created_at")
    private LocalDateTime createdAt = LocalDateTime.now(); // When this record was created in our DB

    // Additional fields to support the new sync system
    @Column("channel_id")
    private Long channelId; // Reference to the channel

    @Column("telegram_message_id")
    private Long telegramMessageId; // Alias for messageId to match new sync system interface

    @Column("user_id")
    private Long userId; // Alias for senderId to match new sync system interface

    @Column("username")
    private String username; // Alias for senderUsername to match new sync system interface

    @Column("media_kind")
    private MediaKind mediaKind; // Alias for mediaType to match new sync system interface

    @Column("media_path")
    private String mediaPath; // Alias for mediaFilePath to match new sync system interface

    @Column("message_type")
    private MessageType messageType = MessageType.USER_MESSAGE; // Default to user message

    @Column("forward_from_chat_id")
    private Long forwardFromChatId;

    @Column("reply_to_message_id")
    private Long replyToMessageId;

    @Column("reply_to_chat_id")
    private Long replyToChatId;

    @Column("raw_message_dump")
    private String rawMessageDump;

    @Column("importance")
    private Double importance;

    @Column("content_hash")
    private String contentHash;

    @Column("matched_keywords")
    private String[] matchedKeywords;

    @Column("consensus")
    private Double consensus;

    @Column("novelty")
    private Double novelty;

    @Column("views")
    private Long views;

    @Column("forwards")
    private Long forwards;

    public Instant getEditDate() { return editDate; }
    public void setEditDate(Instant editDate) { this.editDate = editDate; }

    public String getCaption() { return caption; }
    public void setCaption(String caption) { this.caption = caption; }
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getChatId() { return chatId; }
    public void setChatId(Long chatId) { this.chatId = chatId; }
    public Long getMessageId() { return messageId; }
    public void setMessageId(Long messageId) { this.messageId = messageId; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public Instant getDate() { return date; }
    public void setDate(Instant date) { this.date = date; }
    public MediaKind getMediaType() { return mediaType; }
    public void setMediaType(MediaKind mediaType) { this.mediaType = mediaType; }
    public String getMediaFilePath() { return mediaFilePath; }
    public void setMediaFilePath(String mediaFilePath) { this.mediaFilePath = mediaFilePath; }
    public boolean isOutgoing() { return isOutgoing; }
    public void setOutgoing(boolean outgoing) { isOutgoing = outgoing; }

    public Long getSenderId() { return senderId; }
    public void setSenderId(Long senderId) { this.senderId = senderId; }

    public String getSenderName() { return senderName; }
    public void setSenderName(String senderName) { this.senderName = senderName; }

    public String getSenderUsername() { return senderUsername; }
    public void setSenderUsername(String senderUsername) { this.senderUsername = senderUsername; }

    public String getSenderFirstName() { return senderFirstName; }
    public void setSenderFirstName(String senderFirstName) { this.senderFirstName = senderFirstName; }

    public String getSenderLastName() { return senderLastName; }
    public void setSenderLastName(String senderLastName) { this.senderLastName = senderLastName; }

    public Boolean getImportedFromSync() { return importedFromSync; }
    public void setImportedFromSync(Boolean importedFromSync) { this.importedFromSync = importedFromSync; }

    public Long getSyncJobId() { return syncJobId; }
    public void setSyncJobId(Long syncJobId) { this.syncJobId = syncJobId; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    public Long getChannelId() { return channelId; }
    public void setChannelId(Long channelId) { this.channelId = channelId; }

    public Long getTelegramMessageId() { return telegramMessageId != null ? telegramMessageId : messageId; }
    public void setTelegramMessageId(Long telegramMessageId) {
        this.telegramMessageId = telegramMessageId;
        this.messageId = telegramMessageId; // Keep both in sync
    }

    public Long getUserId() { return userId != null ? userId : senderId; }
    public void setUserId(Long userId) {
        this.userId = userId;
        this.senderId = userId; // Keep both in sync
    }

    public String getUsername() { return username != null ? username : senderUsername; }
    public void setUsername(String username) {
        this.username = username;
        this.senderUsername = username; // Keep both in sync
    }

    public MediaKind getMediaKind() { return mediaKind != null ? mediaKind : mediaType; }
    public void setMediaKind(MediaKind mediaKind) {
        this.mediaKind = mediaKind;
        this.mediaType = mediaKind; // Keep both in sync
    }

    public String getMediaPath() { return mediaPath != null ? mediaPath : mediaFilePath; }
    public void setMediaPath(String mediaPath) {
        this.mediaPath = mediaPath;
        this.mediaFilePath = mediaPath; // Keep both in sync
    }

    public MessageType getMessageType() { return messageType; }
    public void setMessageType(MessageType messageType) { this.messageType = messageType; }

    public Long getForwardFromChatId() { return forwardFromChatId; }
    public void setForwardFromChatId(Long forwardFromChatId) { this.forwardFromChatId = forwardFromChatId; }

    public Long getReplyToMessageId() { return replyToMessageId; }
    public void setReplyToMessageId(Long replyToMessageId) { this.replyToMessageId = replyToMessageId; }
    public Long getReplyToChatId() { return replyToChatId; }
    public void setReplyToChatId(Long replyToChatId) { this.replyToChatId = replyToChatId; }
    public String getRawMessageDump() { return rawMessageDump; }
    public void setRawMessageDump(String rawMessageDump) { this.rawMessageDump = rawMessageDump; }

    public Double getImportance() { return importance; }
    public void setImportance(Double importance) { this.importance = importance; }

    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }

    public String[] getMatchedKeywords() { return matchedKeywords; }
    public void setMatchedKeywords(String[] matchedKeywords) { this.matchedKeywords = matchedKeywords; }

    public Double getConsensus() { return consensus; }
    public void setConsensus(Double consensus) { this.consensus = consensus; }

    public Double getNovelty() { return novelty; }
    public void setNovelty(Double novelty) { this.novelty = novelty; }

    public Long getViews() { return views; }
    public void setViews(Long views) { this.views = views; }

    public Long getForwards() { return forwards; }
    public void setForwards(Long forwards) { this.forwards = forwards; }

    public Instant getTimestamp() { return date; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        MessageEntity that = (MessageEntity) o;
        if (id != null && that.id != null) {
            return Objects.equals(id, that.id);
        }
        return Objects.equals(chatId, that.chatId) && Objects.equals(messageId, that.messageId);
    }

    @Override
    public int hashCode() {
        if (id != null) {
            return Objects.hash(id);
        }
        return Objects.hash(chatId, messageId);
    }

    @Override
    public String toString() {
        return "MessageEntity{" +
                "id=" + id +
                ", chatId=" + chatId +
                ", messageId=" + messageId +
                ", isOutgoing=" + isOutgoing +
                ", date=" + date +
                ", mediaType=" + mediaType +
                ", content='" + (content != null ? content.substring(0, Math.min(content.length(), 50)) + "..." : "null") + '\'' +
                '}';
    }
}
