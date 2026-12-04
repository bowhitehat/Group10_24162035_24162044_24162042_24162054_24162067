package vn.edu.course.helloworld;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.util.Base64;

import androidx.test.espresso.NoMatchingViewException;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.nio.charset.StandardCharsets;
import java.util.Collections;

/** ChatActivity must render an existing Room message even when server requests fail. */
@RunWith(AndroidJUnit4.class)
public class ChatCacheOfflineUiTest {
    @Test
    public void opensCachedConversationWithoutServer() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ZoloApi api = ZoloApi.get(context);
        SecureSessionStore store = new SecureSessionStore(context);
        SecureSessionStore.Credentials original = store.load();
        long originalId = original == null ? 0
                : ChatCacheRepository.accountIdFromToken(original.accessToken);
        long testAccountId = 9000000001L;
        long testConversationId = 9000000002L;
        String messageText = "Tin nhắn Room vẫn đọc được khi offline";
        String payload = Base64.encodeToString(("{\"sub\":" + testAccountId + "}")
                .getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP);
        store.save("test." + payload + ".offline", "offline-refresh");
        assertTrue(api.switchAccount(String.valueOf(testAccountId)));
        ChatCacheDao dao = ChatDatabase.get(context).chatCacheDao();
        try {
            CachedConversation conversation = new CachedConversation();
            conversation.accountId = testAccountId;
            conversation.id = testConversationId;
            conversation.name = "Offline test";
            conversation.isListed = true;
            dao.upsertConversations(Collections.singletonList(conversation));

            CachedMessage message = new CachedMessage();
            message.accountId = testAccountId;
            message.id = 9000000003L;
            message.conversationId = testConversationId;
            message.senderId = 9000000004L;
            message.content = messageText;
            message.type = "TEXT";
            dao.upsertMessages(Collections.singletonList(message));

            Intent intent = ChatActivity.newIntent(context, testConversationId, "Offline test")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ChatActivity activity = (ChatActivity) InstrumentationRegistry.getInstrumentation()
                    .startActivitySync(intent);
            try {
                Throwable lastError = null;
                boolean visible = false;
                for (int attempt = 0; attempt < 40; attempt++) {
                    try {
                        onView(withText(messageText)).check(matches(isDisplayed()));
                        visible = true;
                        break;
                    } catch (AssertionError | NoMatchingViewException error) {
                        lastError = error;
                        Thread.sleep(100);
                    }
                }
                if (!visible) throw new AssertionError("Room message was not shown", lastError);
            } finally {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(activity::finish);
            }
        } finally {
            dao.deleteConversation(testAccountId, testConversationId);
            if (ChatCacheRepository.accountIdFromToken(api.getAccessToken()) == testAccountId) {
                api.clearSession();
            }
            if (original != null && originalId > 0) {
                store.save(original.accessToken, original.refreshToken);
                assertTrue(api.switchAccount(String.valueOf(originalId)));
                assertEquals(originalId,
                        ChatCacheRepository.accountIdFromToken(api.getAccessToken()));
            }
        }
    }
}
