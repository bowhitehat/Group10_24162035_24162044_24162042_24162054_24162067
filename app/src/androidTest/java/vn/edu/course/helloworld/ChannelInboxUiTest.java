package vn.edu.course.helloworld;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;

import android.content.Context;
import android.content.Intent;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import okhttp3.*;

/** Requires the separate .inboxtest app and local disposable fixture; never uses the user's session. */
@RunWith(AndroidJUnit4.class)
public class ChannelInboxUiTest {
    private static final String FIXTURE = "http://127.0.0.1:3301";

    private JSONObject control(String path, JSONObject body) throws Exception {
        Request.Builder request = new Request.Builder().url(FIXTURE + "/__test/" + path);
        if (body != null) request.post(RequestBody.create(body.toString(), MediaType.get("application/json")));
        try (Response response = new OkHttpClient().newCall(request.build()).execute()) {
            assertTrue(response.isSuccessful());
            return new JSONObject(response.body().string());
        }
    }

    private void visible(int id, String text) throws Exception {
        Throwable last = null;
        for (int i = 0; i < 100; i++) {
            try { onView(allOf(withId(id), withText(text))).check(matches(isDisplayed())); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException error) {last = error; Thread.sleep(100);}
        }
        throw new AssertionError("Missing UI text: " + text, last);
    }

    @Test public void channelUnreadPreviewReadAndReconnect() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue(context.getPackageName().endsWith(".inboxtest"));
        JSONObject info = control("info", null);
        long conversation = info.getLong("conversationId");
        ZoloApi api = ZoloApi.get(context);
        api.clearSession();
        ZoloApi.LoginData login = api.login("bao.tran@gmail.com", "123456");
        if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
        try (ActivityScenario<ConversationListActivity> scenario = ActivityScenario.launch(
                ConversationListActivity.newIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) {
            SharedSocketManager socket = SharedSocketManager.get(context);
            for (int i = 0; i < 100 && !socket.isConnected(); i++) Thread.sleep(100);
            assertTrue(socket.isConnected());
            control("send", new JSONObject().put("content", "Tin mới từ kênh UniSpace"));
            visible(R.id.convName, info.getString("name"));
            visible(R.id.convPreview, "Minh Nguyễn: Tin mới từ kênh UniSpace");
            visible(R.id.convBadge, "1");
            capture("inbox-unread-text");
            control("send", new JSONObject().put("type", "IMAGE"));
            visible(R.id.convBadge, "2");
            visible(R.id.convPreview, context.getString(R.string.message_preview_from_image, "Minh Nguyễn"));
            capture("inbox-unread-image");
            control("details-fail", new JSONObject().put("enabled", true));
            onView(withText(info.getString("name"))).perform(click());
            visible(R.id.chatBlockedText, context.getString(R.string.chat_access_retry));
            onView(withId(R.id.chatInput)).check(matches(org.hamcrest.Matchers.not(isEnabled())));
            capture("channel-access-load-error");
            control("details-fail", new JSONObject().put("enabled", false));
            onView(withId(R.id.chatBlockedBanner)).perform(click());
            for (int i = 0; i < 100; i++) {
                try {onView(withId(R.id.chatInput)).check(matches(isEnabled())); break;}
                catch (AssertionError error) {if (i == 99) throw error; Thread.sleep(100);}
            }
            onView(withId(R.id.chatSendButton)).check(matches(isEnabled()));
            capture("channel-access-restored");
            final ChatActivity[] chat = new ChatActivity[1];
            for (int i = 0; i < 100 && chat[0] == null; i++) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    for (android.app.Activity a : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                        if (a instanceof ChatActivity) chat[0] = (ChatActivity) a;
                    }
                });
                if (chat[0] == null) Thread.sleep(100);
            }
            assertNotNull(chat[0]);
            assertEquals(info.getLong("spaceId"), chat[0].getIntent().getLongExtra("zolo.chat.space_id", 0));
            assertEquals(conversation, chat[0].getIntent().getLongExtra("zolo.chat.conv_id", 0));
            ChatApi chatApi = new ChatApi(UiUtils.apiUrl(context), api);
            boolean read = false;
            for (int i = 0; i < 100; i++) {
                ChatApi.ConversationDto row = chatApi.listConversations().stream().filter(c -> c.id == conversation).findFirst().orElse(null);
                if (row != null && row.unreadCount == 0) {read = true; break;}
                Thread.sleep(100);
            }
            assertTrue("Opening the channel must clear unread", read);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(chat[0]::finish);
            visible(R.id.convName, info.getString("name"));
            socket.socket().disconnect();
            for (int i = 0; i < 50 && socket.isConnected(); i++) Thread.sleep(50);
            assertFalse(socket.isConnected());
            control("send", new JSONObject().put("content", "Đồng bộ sau kết nối lại"));
            socket.connect();
            visible(R.id.convPreview, "Minh Nguyễn: Đồng bộ sau kết nối lại");
            visible(R.id.convBadge, "1");
            capture("inbox-reconnected");
        } finally {api.clearSession();}
    }

    private void capture(String name) throws Exception {
        android.graphics.Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(new java.io.File(context.getExternalFilesDir(null), name + ".png"))) {
            assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out));
        } finally {image.recycle();}
    }
}
