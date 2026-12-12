package vn.edu.course.helloworld;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.Observer;
import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Checks that the same Room data used by ChatActivity remains readable without a server. */
@RunWith(AndroidJUnit4.class)
public class ChatCacheDaoTest {
    @Test
    public void observesSavedMessagesAndKeepsAccountsSeparate() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ChatDatabase database = Room.inMemoryDatabaseBuilder(context, ChatDatabase.class).build();
        LiveData<List<CachedMessage>> messages = database.chatCacheDao().observeMessages(11, 42);
        CountDownLatch firstMessage = new CountDownLatch(1);
        CountDownLatch secondMessage = new CountDownLatch(1);
        Observer<List<CachedMessage>> observer = rows -> {
            if (rows.size() == 1) firstMessage.countDown();
            if (rows.size() == 2) secondMessage.countDown();
        };
        try {
            CachedConversation alice = conversation(11, 42, 7);
            CachedConversation bob = conversation(22, 42, 8);
            database.chatCacheDao().upsertConversations(Arrays.asList(alice, bob));
            assertNotNull(database.chatCacheDao().directConversation(11, 7));
            assertNull(database.chatCacheDao().directConversation(22, 7));

            InstrumentationRegistry.getInstrumentation().runOnMainSync(
                    () -> messages.observeForever(observer));
            database.chatCacheDao().upsertMessages(Arrays.asList(message(11, 101, 42)));
            assertTrue("Room did not publish the cached message",
                    firstMessage.await(5, TimeUnit.SECONDS));

            database.chatCacheDao().upsertMessages(Arrays.asList(
                    message(22, 102, 42), message(11, 103, 42)));
            assertTrue("Room did not publish the next saved message",
                    secondMessage.await(5, TimeUnit.SECONDS));
            assertEquals(2, database.chatCacheDao().recentMessages(11, 42, 30).size());
            assertEquals(1, database.chatCacheDao().recentMessages(22, 42, 30).size());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(
                    () -> messages.removeObserver(observer));
            database.close();
        }
    }

    @Test
    public void outgoingFriendRequestsRemainCachedAndAreAccountScoped() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ChatDatabase database = Room.inMemoryDatabaseBuilder(context, ChatDatabase.class).build();
        try {
            CachedOutgoingFriendRequest alice = outgoingRequest(11, 91, 27, "Bảo Trân");
            CachedOutgoingFriendRequest anotherAlice = outgoingRequest(11, 92, 28, "Hà Linh");
            CachedOutgoingFriendRequest bob = outgoingRequest(22, 91, 29, "Minh Nguyễn");
            database.chatCacheDao().upsertOutgoingFriendRequests(Arrays.asList(alice, anotherAlice, bob));

            List<CachedOutgoingFriendRequest> saved = database.chatCacheDao().outgoingFriendRequests(11);
            assertEquals(2, saved.size());
            assertEquals("Bảo Trân", saved.get(1).addresseeDisplayName);
            assertEquals(1, database.chatCacheDao().outgoingFriendRequests(22).size());
            assertEquals(27, database.chatCacheDao().outgoingFriendRequests(11).get(1).addresseeId);
        } finally {
            database.close();
        }
    }

    private static CachedConversation conversation(long accountId, long id, long otherMemberId) {
        CachedConversation row = new CachedConversation();
        row.accountId = accountId;
        row.id = id;
        row.type = "DIRECT";
        row.otherMemberId = otherMemberId;
        row.isListed = true;
        return row;
    }

    private static CachedMessage message(long accountId, long id, long conversationId) {
        CachedMessage row = new CachedMessage();
        row.accountId = accountId;
        row.id = id;
        row.conversationId = conversationId;
        row.content = "Tin đã lưu " + id;
        row.type = "TEXT";
        return row;
    }

    private static CachedOutgoingFriendRequest outgoingRequest(long accountId, long id,
                                                               long addresseeId, String name) {
        CachedOutgoingFriendRequest row = new CachedOutgoingFriendRequest();
        row.accountId = accountId;
        row.id = id;
        row.addresseeId = addresseeId;
        row.addresseeDisplayName = name;
        row.createdAt = "2026-12-12T00:00:00Z";
        return row;
    }
}
