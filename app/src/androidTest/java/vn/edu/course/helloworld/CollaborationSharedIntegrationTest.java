package vn.edu.course.helloworld;

import android.app.Instrumentation;
import android.content.Context;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import io.socket.client.Socket;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBackUnconditionally;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.longClick;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/** Run only against the disposable TV4 fixture with the tv4Integration argument. */
@RunWith(AndroidJUnit4.class)
public class CollaborationSharedIntegrationTest {
    private Context context;
    private ZoloApi api;
    private Instrumentation instrumentation;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv4Integration", "false")));
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession();
        ttl("15m");
        login();
    }

    @After public void cleanup() throws Exception {
        if (api != null) { ttl("15m"); api.clearSession(); }
    }

    private void login() throws Exception {
        ZoloApi.LoginData login = api.login("minh.nguyen@gmail.com", "123456");
        if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
        assertTrue(api.hasSession());
    }

    private void ttl(String value) throws Exception {
        String base = context.getString(R.string.zolo_api_url).replace("/api/v1", "");
        HttpURLConnection request = (HttpURLConnection) new URL(base + "/__test/token-ttl").openConnection();
        try {
            request.setRequestMethod("POST");
            request.setDoOutput(true);
            request.setConnectTimeout(5_000);
            request.setReadTimeout(5_000);
            request.getOutputStream().write(value.getBytes(StandardCharsets.UTF_8));
            assertEquals(204, request.getResponseCode());
        } finally { request.disconnect(); }
    }

    private JSONObject newSpace() throws Exception {
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", "TV4 Android " + System.nanoTime()));
        api.authenticated("POST", "/collaboration/groups/" + space.getLong("id") + "/enable", null);
        return (JSONObject) api.authenticated("GET", "/spaces/" + space.getLong("id"), null);
    }

    @Test public void homeUniSpaceCollaborationUsesMainSession() throws Exception {
        JSONObject space = newSpace();
        try (ActivityScenario<HomeActivity> home = ActivityScenario.launch(HomeActivity.class)) {
            onView(withId(R.id.nav_messages)).perform(click());
            onView(withId(R.id.openUniSpaceButton)).perform(scrollTo(), click());
            waitForText(space.getString("name"));
            onView(withText(space.getString("name"))).perform(click());
            waitForText("Mở Cộng tác");
            onView(withText("Mở Cộng tác")).perform(scrollTo(), click());
            waitForText(space.getString("name"));
            onView(withText("Đăng nhập Cộng tác")).check(doesNotExist());
            onView(withText("Đang dùng chung phiên đăng nhập Zolo")).check(doesNotExist());
            pressBackUnconditionally();
            waitForText("UniSpace của bạn");
            pressBackUnconditionally();
            waitForText("Mở Cộng tác");
        }
    }

    @Test public void chatTextCreatesTaskAndPreservesSharedChatSocket() throws Exception {
        JSONObject space = newSpace();
        long spaceId = space.getLong("id");
        long conversationId = space.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        String text = "Báo cáo TV4 " + System.nanoTime();
        JSONObject message = (JSONObject) api.authenticated("POST", "/conversations/" + conversationId + "/messages",
                new JSONObject().put("content", text));
        Socket socket = SharedSocketManager.get(context).socket();
        waitConnected(socket);
        try (ActivityScenario<ChatActivity> chat = ActivityScenario.launch(
                ChatActivity.newIntent(context, conversationId, "TV4 Chat", spaceId))) {
            waitForText(text);
            Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(CollaborationActivity.class.getName(), null, false);
            try {
                onView(withText(text)).perform(longClick());
                onView(withText("Tạo công việc từ tin nhắn")).perform(click());
                CollaborationActivity collaboration = (CollaborationActivity) instrumentation.waitForMonitorWithTimeout(monitor, 5_000);
                assertNotNull(collaboration);
                waitForText("Lưu");
                onView(allOf(withHint("Tên công việc"), isDisplayed())).check(matches(withText(text)));
                onView(withText("Chưa giao")).perform(scrollTo(), click());
                onView(withText("Minh Nguyễn")).perform(click());
                onView(withText("Chọn ngày đến hạn")).perform(scrollTo(), click());
                onView(withId(android.R.id.button1)).perform(click());
                onView(withText("Lưu")).perform(click());
                JSONObject task = null;
                for (int i = 0; i < 50; i++) {
                    JSONObject group = (JSONObject) api.authenticated("GET", "/collaboration/groups/" + spaceId, null);
                    JSONArray tasks = group.getJSONArray("tasks");
                    if (tasks.length() > 0) { task = tasks.getJSONObject(0); break; }
                    Thread.sleep(100);
                }
                assertNotNull(task);
                assertEquals(message.getLong("id"), task.getLong("sourceMessageId"));
                assertFalse(task.isNull("dueDate"));
                assertFalse(task.isNull("assigneeId"));
                chat.close(); // Closing Chat clears only Chat-owned listeners.
                assertSame(socket, SharedSocketManager.get(context).socket());
                assertTrue(socket.connected());
                assertTrue(socket.hasListeners("collaboration_changed"));
                instrumentation.runOnMainSync(collaboration::finish);
                instrumentation.waitForIdleSync();
                assertTrue(socket.connected());
                assertTrue(socket.hasListeners("new_message"));
            } finally { instrumentation.removeMonitor(monitor); }
        }
    }

    @Test public void reproducesExpiredSocketTokenAfterSharedRestRefresh() throws Exception {
        JSONObject space = newSpace();
        api.logout();
        ttl("3s");
        login();
        Socket socket = SharedSocketManager.get(context).socket();
        waitConnected(socket);
        String old = api.getAccessToken();
        ttl("15m");
        Thread.sleep(4_000);
        api.authenticated("GET", "/me", null);
        assertNotEquals(old, api.getAccessToken());
        assertSame(socket, SharedSocketManager.get(context).socket());
        ArrayBlockingQueue<JSONObject> replies = new ArrayBlockingQueue<>(1);
        socket.emit("collaboration_join", new Object[]{new JSONObject().put("spaceId", space.getLong("id"))},
                (io.socket.client.Ack) args -> replies.offer((JSONObject) args[0]));
        JSONObject reply = replies.poll(8, TimeUnit.SECONDS);
        assertNotNull(reply);
        assertFalse(reply.getBoolean("success"));
        assertEquals("INVALID_TOKEN", reply.getJSONObject("error").getString("code"));
    }

    private void waitConnected(Socket socket) throws Exception {
        assertNotNull(socket);
        for (int i = 0; i < 100 && !socket.connected(); i++) Thread.sleep(100);
        assertTrue("Shared socket should connect", socket.connected());
    }

    private void waitForText(String text) throws Exception {
        AssertionError last = null;
        for (int i = 0; i < 80; i++) {
            try { onView(withText(text)).check(matches(isDisplayed())); return; }
            catch (androidx.test.espresso.NoMatchingViewException | AssertionError error) {
                last = new AssertionError(error);
                Thread.sleep(100);
            }
        }
        throw last;
    }
}