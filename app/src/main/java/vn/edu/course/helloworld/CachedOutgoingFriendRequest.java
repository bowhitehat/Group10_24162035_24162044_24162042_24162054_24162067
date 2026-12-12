package vn.edu.course.helloworld;

import androidx.room.Entity;

@Entity(tableName = "outgoing_friend_requests", primaryKeys = {"accountId", "id"})
public class CachedOutgoingFriendRequest {
    public long accountId;
    public long id;
    public String source;
    public String message;
    public String createdAt;
    public long addresseeId;
    public String addresseeUsername;
    public String addresseeDisplayName;
    public String addresseeAvatarUrl;

    static CachedOutgoingFriendRequest from(long accountId, ZoloApi.FriendRequestDto dto) {
        if (dto == null || dto.id <= 0 || dto.addressee == null) return null;
        CachedOutgoingFriendRequest row = new CachedOutgoingFriendRequest();
        row.accountId = accountId;
        row.id = dto.id;
        row.source = dto.source;
        row.message = dto.message;
        row.createdAt = dto.createdAt;
        row.addresseeId = dto.addressee.id;
        row.addresseeUsername = dto.addressee.username;
        row.addresseeDisplayName = dto.addressee.displayName;
        row.addresseeAvatarUrl = dto.addressee.avatarUrl;
        return row;
    }

    ZoloApi.FriendRequestDto toDto() {
        ZoloApi.FriendRequestDto dto = new ZoloApi.FriendRequestDto();
        dto.id = id;
        dto.source = source;
        dto.message = message;
        dto.createdAt = createdAt;
        dto.addressee = new ZoloApi.UserDto();
        dto.addressee.id = addresseeId;
        dto.addressee.username = addresseeUsername;
        dto.addressee.displayName = addresseeDisplayName;
        dto.addressee.avatarUrl = addresseeAvatarUrl;
        return dto;
    }
}
