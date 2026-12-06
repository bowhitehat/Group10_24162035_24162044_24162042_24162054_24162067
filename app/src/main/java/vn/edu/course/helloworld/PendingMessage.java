package vn.edu.course.helloworld;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;

@Entity(tableName = "pending_messages",
        primaryKeys = {"accountId", "clientMessageId"},
        indices = @Index(value = {"accountId", "conversationId", "createdAtEpoch"}))
public class PendingMessage {
    public static final String STATE_PENDING = "PENDING";
    public static final String STATE_SENDING = "SENDING";
    public static final String STATE_FAILED = "FAILED";

    public long accountId;
    @NonNull public String clientMessageId = "";
    public long conversationId;
    public long senderId;
    public String senderName;
    @NonNull public String type = "TEXT";
    public String content;
    public String localFilePath;
    public Long attachmentId;
    public Long replyToMessageId;
    @NonNull public String deliveryState = STATE_PENDING;
    public int retryCount;
    public String lastError;
    /** Earliest epoch at which transient delivery may be retried. */
    public long nextAttemptAtEpoch;
    public String createdAt;
    public long createdAtEpoch;

    ChatApi.MessageDto toDto() {
        ChatApi.MessageDto dto = new ChatApi.MessageDto();
        long hashPart = clientMessageId.hashCode() & 0xFFFEL;
        dto.id = -Math.max(1L, ((createdAtEpoch & 0x7FFFFFFFFFFL) << 12) | hashPart);
        dto.conversationId = conversationId;
        dto.senderId = senderId;
        dto.senderName = senderName;
        dto.content = (content != null && !content.isEmpty()) ? content : localFilePath;
        dto.localFilePath = localFilePath;
        dto.deleted = false;
        dto.clientMessageId = clientMessageId;
        dto.replyToMessageId = replyToMessageId;
        dto.type = type;
        dto.attachmentId = attachmentId;
        dto.createdAt = createdAt;
        dto.deliveryState = deliveryState;
        dto.deliveryAttempt = retryCount;
        dto.lastError = lastError;
        return dto;
    }
}
