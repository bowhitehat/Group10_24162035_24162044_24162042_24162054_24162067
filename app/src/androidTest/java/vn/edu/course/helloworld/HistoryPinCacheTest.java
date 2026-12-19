package vn.edu.course.helloworld;

import static org.junit.Assert.*;
import android.content.Context;
import android.util.Base64;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
public class HistoryPinCacheTest {
    private String token(long account, String session) {
        String claims = "{\"sub\":" + account + ",\"sid\":\"" + session
                + "\",\"hmin\":100,\"hlocked\":true,\"hstart\":1000}";
        return "test." + Base64.encodeToString(claims.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP) + ".test";
    }

    @Test public void offlineCacheRequiresUnlockPerSessionAndNeverDeletesOldHistory() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ChatDatabase db = Room.inMemoryDatabaseBuilder(context, ChatDatabase.class).build();
        String token = token(71, UUID.randomUUID().toString());
        ChatCacheRepository cache = new ChatCacheRepository(context, token, db);
        ChatApi.ConversationDto conversation = new ChatApi.ConversationDto();
        conversation.id = 9;
        ChatApi.MemberDto peer = new ChatApi.MemberDto();
        peer.id = 72;
        conversation.otherMembers.add(peer);
        ChatApi.MessageDto old = message(99, "old secret");
        ChatApi.MessageDto fresh = message(101, "new message");
        conversation.lastMessage = old;
        cache.saveConversation(conversation);
        cache.saveMessages(9, Arrays.asList(old, fresh));
        assertNull(cache.directConversation(72).lastMessage);
        assertEquals(1, cache.recentMessages(9, 30).size());
        assertEquals(101, cache.recentMessages(9, 30).get(0).id);
        assertEquals(2, db.chatCacheDao().recentMessages(71, 9, 30).size());
        CountDownLatch locked = new CountDownLatch(1), unlocked = new CountDownLatch(1);
        LiveData<List<ChatApi.MessageDto>>[] observed = new LiveData[1];
        Observer<List<ChatApi.MessageDto>> observer = rows -> {
            if (rows.size() == 1 && rows.get(0).id == 101) locked.countDown();
            if (rows.size() == 2 && rows.get(0).id == 99) unlocked.countDown();
        };
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                observed[0] = cache.observeMessages(9);
                observed[0].observeForever(observer);
            });
            assertTrue(locked.await(5, TimeUnit.SECONDS));
            HistoryPinState.save(context, token, new JSONObject().put("unlocked", true).put("minMessageId", 0));
            assertTrue(unlocked.await(5, TimeUnit.SECONDS));
            assertEquals(2, new ChatCacheRepository(context, token, db).recentMessages(9, 30).size());
            assertNotNull(cache.directConversation(72).lastMessage);
            // Same account, fresh login: cached unlock from the first session cannot be reused.
            ChatCacheRepository next = new ChatCacheRepository(context, token(71, UUID.randomUUID().toString()), db);
            assertEquals(1, next.recentMessages(9, 30).size());
            assertTrue(new ChatCacheRepository(context, token(72, UUID.randomUUID().toString()), db)
                    .recentMessages(9, 30).isEmpty());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> observed[0].removeObserver(observer));
            db.close();
        }
    }
    private ChatApi.MessageDto message(long id, String content) {
        ChatApi.MessageDto message = new ChatApi.MessageDto();
        message.id = id;
        message.conversationId = 9;
        message.content = content;
        return message;
    }

    @Test public void oldPendingMessagesWaitForPinWithoutBlockingNewSends() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ChatDatabase db = Room.inMemoryDatabaseBuilder(context, ChatDatabase.class).build();
        String token = token(81, UUID.randomUUID().toString());
        ChatCacheRepository cache = new ChatCacheRepository(context, token, db);
        try {
            for (long timestamp : new long[]{500, 1500}) {
                PendingMessage row = new PendingMessage();
                row.accountId = 81;
                row.conversationId = 9;
                row.clientMessageId = "pending-" + timestamp;
                row.createdAtEpoch = timestamp;
                row.nextAttemptAtEpoch = timestamp;
                row.content = "pending";
                // Legacy rows already present on disk before the current login.
                db.chatCacheDao().upsertPending(row);
            }
            assertNull(cache.pendingMessage("pending-500"));
            assertEquals(1, cache.pendingOutboxMessages().size());
            assertEquals(Long.valueOf(1500), cache.nextOutboxHeadAttemptAt());
            HistoryPinState.save(context, token, new JSONObject().put("unlocked", true).put("minMessageId", 0));
            assertEquals(2, cache.pendingOutboxMessages().size());
            assertEquals(Long.valueOf(500), cache.nextOutboxHeadAttemptAt());
        } finally { db.close(); }
    }

    @Test public void newTextAndImageRemainVisibleWithLockedPinAndServerClockAhead() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ChatDatabase db = Room.inMemoryDatabaseBuilder(context, ChatDatabase.class).build();
        String token = token(91, UUID.randomUUID().toString());
        ChatCacheRepository cache = new ChatCacheRepository(context, token, db);
        LiveData<List<ChatApi.MessageDto>>[] observed = new LiveData[1];
        CountDownLatch visible = new CountDownLatch(1);
        Observer<List<ChatApi.MessageDto>> observer = rows -> {
            if (rows.size() == 2) visible.countDown();
        };
        try {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                observed[0] = cache.observeMessages(9);
                observed[0].observeForever(observer);
            });
            for (String type : new String[]{"TEXT", "IMAGE"}) {
                PendingMessage row = new PendingMessage();
                row.accountId = 91; row.senderId = 91; row.conversationId = 9;
                row.clientMessageId = UUID.randomUUID().toString(); row.type = type;
                row.createdAtEpoch = 500; // Device time is behind server hstart=1000.
                row.content = "TEXT".equals(type) ? "New outgoing" : null;
                row.localFilePath = "IMAGE".equals(type) ? "/test/pending-image.jpg" : null;
                cache.enqueue(row);
                assertNotNull(cache.pendingMessage(row.clientMessageId));
            }
            assertTrue("New outgoing rows must reach the Chat observer", visible.await(5, TimeUnit.SECONDS));
            assertTrue(HistoryPinState.locked(context, token));
            assertEquals(2, cache.pendingOutboxMessages().size());
            assertNotNull(cache.nextOutboxHeadAttemptAt());
            // Recreating the repository/process must not lose session ownership.
            assertEquals(2, new ChatCacheRepository(context, token, db).pendingOutboxMessages().size());
            String nextToken = token(91, UUID.randomUUID().toString());
            ChatCacheRepository next = new ChatCacheRepository(context, nextToken, db);
            assertTrue("Prior session pending history stays private", next.pendingOutboxMessages().isEmpty());
            assertTrue(new ChatCacheRepository(context, token(92, UUID.randomUUID().toString()), db)
                    .pendingOutboxMessages().isEmpty());
            HistoryPinState.save(context, nextToken, new JSONObject().put("unlocked", true).put("minMessageId", 0));
            assertEquals(2, next.pendingOutboxMessages().size());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> observed[0].removeObserver(observer));
            db.close();
        }
    }
}
