package vn.edu.course.helloworld;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;

@Entity(tableName = "messages", primaryKeys = {"accountId", "id"},
        foreignKeys = @ForeignKey(entity = CachedConversation.class,
                parentColumns = {"accountId", "id"},
                childColumns = {"accountId", "conversationId"},
                onDelete = ForeignKey.CASCADE),
        indices = @Index(value = {"accountId", "conversationId", "id"}))
public class CachedMessage {
    public long accountId;
    public long id;
    public long conversationId;
    public long senderId;
    public String senderName;
    public String senderAvatar;
    public String content;
    public boolean deleted;
    public String clientMessageId;
    public Long replyToMessageId;
    @NonNull public String type = "TEXT";
    public Long attachmentId;
    public String createdAt;
    public String deliveryState;

    static CachedMessage from(long accountId, ChatApi.MessageDto dto) {
        CachedMessage item = new CachedMessage();
        item.accountId = accountId;
        item.id = dto.id;
        item.conversationId = dto.conversationId;
        item.senderId = dto.senderId;
        item.senderName = dto.senderName;
        item.senderAvatar = dto.senderAvatar;
        item.content = dto.content;
        item.deleted = dto.deleted;
        item.clientMessageId = dto.clientMessageId;
        item.replyToMessageId = dto.replyToMessageId;
        item.type = dto.type == null ? "TEXT" : dto.type;
        item.attachmentId = dto.attachmentId;
        item.createdAt = dto.createdAt;
        item.deliveryState = dto.deliveryState;
        return item;
    }

    ChatApi.MessageDto toDto() {
        ChatApi.MessageDto dto = new ChatApi.MessageDto();
        dto.id = id;
        dto.conversationId = conversationId;
        dto.senderId = senderId;
        dto.senderName = senderName;
        dto.senderAvatar = senderAvatar;
        dto.content = content;
        dto.deleted = deleted;
        dto.clientMessageId = clientMessageId;
        dto.replyToMessageId = replyToMessageId;
        dto.type = type;
        dto.attachmentId = attachmentId;
        dto.createdAt = createdAt;
        dto.deliveryState = deliveryState;
        return dto;
    }
}
