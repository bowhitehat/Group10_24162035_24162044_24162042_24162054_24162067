package vn.edu.course.helloworld;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

public class ChannelInboxContractTest {
    @Test public void channelPreviewUnreadAndSpaceRoutingSurviveRoomRoundTrip() throws Exception {
        ChatApi.ConversationDto dto = ChatApi.ConversationDto.from(new JSONObject()
                .put("id", 31).put("type", "GROUP").put("name", "AE UTE · #chung")
                .put("spaceId", 12).put("channelId", 45).put("unreadCount", 2)
                .put("lastMessage", new JSONObject().put("id", 90).put("conversationId", 31)
                        .put("senderId", 7).put("senderName", "Minh Nguyễn")
                        .put("type", "IMAGE").put("content", "/uploads/test.png")));
        ChatApi.ConversationDto restored = CachedConversation.from(8, dto).toDto();
        assertEquals("AE UTE · #chung", restored.displayName());
        assertEquals(31, restored.id);
        assertEquals(12, restored.spaceId);
        assertEquals(2, restored.unreadCount);
        assertEquals("IMAGE", restored.lastMessage.type);
        assertEquals("Minh Nguyễn", restored.lastMessage.senderName);
    }
}
