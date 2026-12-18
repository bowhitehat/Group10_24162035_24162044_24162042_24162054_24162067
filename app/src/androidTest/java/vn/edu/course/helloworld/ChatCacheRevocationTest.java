package vn.edu.course.helloworld;

import android.content.Context;
import android.util.Base64;
import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;
import static org.junit.Assert.*;

/** A kick clears private offline data and blocks stale asynchronous cache writes. */
@RunWith(AndroidJUnit4.class)
public class ChatCacheRevocationTest {
    @Test public void revocationClearsMessagesDraftOutboxAndAttachment() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ChatDatabase database = Room.inMemoryDatabaseBuilder(context, ChatDatabase.class).build();
        long accountId = 1_000_000L + Integer.toUnsignedLong(UUID.randomUUID().hashCode());
        long conversationId = accountId + 1;
        String token = token(accountId);
        ChatCacheRepository cache = new ChatCacheRepository(context, token, database);
        File attachment = File.createTempFile("revoked-chat-", ".bin", context.getCacheDir());
        try {
            ChatApi.ConversationDto conversation = conversation(conversationId);
            cache.saveConversation(conversation);
            cache.saveMessages(conversationId, Collections.singletonList(message(conversationId, 50)));
            cache.saveConversationUiState(conversationId, "private draft", 4, 4, 50, 0, true);

            PendingMessage pending = new PendingMessage();
            pending.accountId = accountId;
            pending.conversationId = conversationId;
            pending.clientMessageId = UUID.randomUUID().toString();
            pending.senderId = accountId;
            pending.localFilePath = attachment.getAbsolutePath();
            pending.content = "pending attachment";
            pending.createdAtEpoch = System.currentTimeMillis();
            cache.enqueue(pending);
            assertEquals(1, cache.recentMessages(conversationId, 10).size());
            assertEquals(1, cache.pendingOutboxMessages().size());
            assertEquals("private draft", cache.conversationUiState(conversationId).draftText);

            long revision = cache.markConversationRevoked(conversationId);
            cache.saveConversation(conversation);
            cache.saveMessages(conversationId, Collections.singletonList(message(conversationId, 51)));
            cache.enqueue(pending);
            cache.clearRevokedConversation(conversationId, revision);

            assertTrue(cache.recentMessages(conversationId, 10).isEmpty());
            assertTrue(cache.pendingOutboxMessages().isEmpty());
            assertNull(cache.conversationUiState(conversationId));
            assertNull(cache.directConversation(77));
            assertNull(database.chatCacheDao().conversationUiState(accountId, conversationId));
            assertNull(database.chatCacheDao().pendingMessage(accountId, pending.clientMessageId));
            assertTrue(database.chatCacheDao().recentMessages(accountId, conversationId, 10).isEmpty());
            assertFalse(attachment.exists());

            assertTrue(cache.confirmConversationAccess(conversationId, revision));
            cache.saveConversation(conversation);
            cache.saveMessages(conversationId, Collections.singletonList(message(conversationId, 52)));
            assertEquals(1, cache.recentMessages(conversationId, 10).size());
        } finally {
            attachment.delete();
            database.close();
        }
    }

    private static String token(long accountId) {
        String claims = "{\"sub\":" + accountId + ",\"sid\":\"" + UUID.randomUUID() + "\"}";
        return "test." + Base64.encodeToString(claims.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP) + ".test";
    }

    private static ChatApi.ConversationDto conversation(long id) {
        ChatApi.ConversationDto dto = new ChatApi.ConversationDto();
        dto.id = id;
        dto.type = "DIRECT";
        ChatApi.MemberDto member = new ChatApi.MemberDto();
        member.id = 77;
        member.displayName = "Peer";
        dto.otherMembers.add(member);
        return dto;
    }

    private static ChatApi.MessageDto message(long conversationId, long id) {
        ChatApi.MessageDto dto = new ChatApi.MessageDto();
        dto.id = id;
        dto.conversationId = conversationId;
        dto.senderId = 77;
        dto.type = "TEXT";
        dto.content = "cached message " + id;
        return dto;
    }
}
