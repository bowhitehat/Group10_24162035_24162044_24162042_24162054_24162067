package vn.edu.course.helloworld;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;

@Entity(tableName = "conversations", primaryKeys = {"accountId", "id"},
        indices = @Index(value = {"accountId", "lastMessageAt"}))
public class CachedConversation {
    public long accountId;
    public long id;
    @NonNull public String type = "DIRECT";
    public String name;
    public String lastMessageAt;
    public int unreadCount;
    public long spaceId;
    public boolean isMessageBlocked;
    public boolean isBlockedByMe;
    public boolean isBlockedByOther;
    public long otherMemberId;
    public String otherMemberName;
    public String otherMemberAvatar;
    public String otherMemberUsername;
    public long lastMessageId;
    public String lastMessageContent;
    public String lastMessageSenderName;
    public String lastMessageType;
    public boolean lastMessageDeleted;
    public boolean isListed;

    static CachedConversation from(long accountId, ChatApi.ConversationDto dto) {
        CachedConversation item = new CachedConversation();
        item.accountId = accountId;
        item.id = dto.id;
        item.type = dto.type == null ? "DIRECT" : dto.type;
        item.name = dto.name;
        item.lastMessageAt = dto.lastMessageAt;
        item.unreadCount = dto.unreadCount;
        item.spaceId = dto.spaceId;
        item.isMessageBlocked = dto.isMessageBlocked;
        item.isBlockedByMe = dto.isBlockedByMe;
        item.isBlockedByOther = dto.isBlockedByOther;
        item.isListed = true;
        if (!dto.otherMembers.isEmpty()) {
            ChatApi.MemberDto member = dto.otherMembers.get(0);
            item.otherMemberId = member.id;
            item.otherMemberName = member.displayName;
            item.otherMemberAvatar = member.avatarUrl;
            item.otherMemberUsername = member.username;
        }
        if (dto.lastMessage != null) {
            item.lastMessageId = dto.lastMessage.id;
            item.lastMessageContent = dto.lastMessage.content;
            item.lastMessageSenderName = dto.lastMessage.senderName;
            item.lastMessageType = dto.lastMessage.type;
            item.lastMessageDeleted = dto.lastMessage.deleted;
        }
        return item;
    }

    ChatApi.ConversationDto toDto() {
        ChatApi.ConversationDto dto = new ChatApi.ConversationDto();
        dto.id = id;
        dto.type = type;
        dto.name = name;
        dto.lastMessageAt = lastMessageAt;
        dto.unreadCount = unreadCount;
        dto.spaceId = spaceId;
        dto.isMessageBlocked = isMessageBlocked;
        dto.isBlockedByMe = isBlockedByMe;
        dto.isBlockedByOther = isBlockedByOther;
        if (otherMemberId > 0) {
            ChatApi.MemberDto member = new ChatApi.MemberDto();
            member.id = otherMemberId;
            member.displayName = otherMemberName;
            member.avatarUrl = otherMemberAvatar;
            member.username = otherMemberUsername;
            dto.otherMembers.add(member);
        }
        if (lastMessageId > 0) {
            ChatApi.MessageDto message = new ChatApi.MessageDto();
            message.id = lastMessageId;
            message.content = lastMessageContent;
            message.senderName = lastMessageSenderName;
            message.type = lastMessageType;
            message.deleted = lastMessageDeleted;
            dto.lastMessage = message;
        }
        return dto;
    }
}
