package vn.edu.course.helloworld;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.os.ParcelFileDescriptor;
import androidx.test.core.app.ActivityScenario;
import androidx.lifecycle.ViewModelProvider;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import android.os.Handler;
import android.os.Looper;
import io.socket.client.Socket;
import static androidx.test.espresso.Espresso.onView;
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
        context = CollaborationTestEnvironment.requireFixture();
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
        Instrumentation.ActivityMonitor pinMonitor = instrumentation.addMonitor(
                HistoryPinActivity.class.getName(), null, false);
        try {
            context.startActivity(new Intent(context, HomeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            HistoryPinActivity pin = (HistoryPinActivity) instrumentation.waitForMonitorWithTimeout(pinMonitor, 5_000);
            // A fresh login may open the optional history PIN screen over Home.
            if (pin != null) instrumentation.runOnMainSync(pin::finish);
        } finally {
            instrumentation.removeMonitor(pinMonitor);
        }
        {
            onView(allOf(withId(R.id.nav_messages), isDisplayed())).perform(click());
            onView(withId(R.id.openUniSpaceButton)).perform(scrollTo(), click());
            openUniSpaceScrollItem(space.getString("name"));
            openUniSpaceScrollItem("Mở Cộng tác");
            waitForText(space.getString("name"));
            onView(withText("Đăng nhập Cộng tác")).check(doesNotExist());
            onView(withText("Đang dùng chung phiên đăng nhập Zolo")).check(doesNotExist());
            pressSystemBack();
            waitForText("UniSpace của bạn");
            pressSystemBack();
            waitForText("Mở Cộng tác");
            pressSystemBack();
            instrumentation.waitForIdleSync();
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
                onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(
                        hasDescendant(isAssignableFrom(android.widget.DatePicker.class)))).perform(click());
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
                for (int i = 0; i < 45; i++) {
                    api.authenticated("POST", "/conversations/" + conversationId + "/messages",
                            new JSONObject().put("content", "Later message " + i));
                }
                Instrumentation.ActivityMonitor sourceMonitor = instrumentation.addMonitor(
                        ChatActivity.class.getName(), null, false);
                try {
                    onView(withText("Xem tin nhắn gốc")).perform(scrollTo(), click());
                    waitForText("Mở hội thoại");
                    onView(withText("Mở hội thoại")).perform(click());
                    ChatActivity sourceChat = (ChatActivity) instrumentation.waitForMonitorWithTimeout(sourceMonitor, 5_000);
                    assertNotNull(sourceChat);
                    try { waitForText(text); }
                    catch (AssertionError missingSource) {
                        AtomicReference<String> position = new AtomicReference<>();
                        instrumentation.runOnMainSync(() -> {
                            androidx.recyclerview.widget.RecyclerView list = sourceChat.findViewById(R.id.chatRecycler);
                            ChatActivity.MessageAdapter messages = (ChatActivity.MessageAdapter) list.getAdapter();
                            androidx.recyclerview.widget.LinearLayoutManager layout = (androidx.recyclerview.widget.LinearLayoutManager) list.getLayoutManager();
                            position.set("sourceId=" + message.optLong("id") + ", sourcePosition="
                                    + messages.positionOfMessage(message.optLong("id")) + ", items=" + messages.getItemCount()
                                    + ", visible=" + layout.findFirstVisibleItemPosition() + ".." + layout.findLastVisibleItemPosition());
                        });
                        throw new AssertionError("Source navigation after Room update: " + position.get(), missingSource);
                    }
                    onView(withText(text)).check(matches(isDescendantOfA(isActivated())));
                    instrumentation.runOnMainSync(() -> sourceChat.getOnBackPressedDispatcher().onBackPressed());
                    instrumentation.waitForIdleSync();
                    instrumentation.runOnMainSync(() -> {
                        CollaborationViewModel model = new ViewModelProvider(collaboration).get(CollaborationViewModel.class);
                        assertEquals(spaceId, model.group().optLong("id"));
                    });
                } finally { instrumentation.removeMonitor(sourceMonitor); }
                instrumentation.runOnMainSync(collaboration::finish);
                instrumentation.waitForIdleSync();
                assertTrue(socket.connected());
                assertTrue(socket.hasListeners("new_message"));
            } finally { instrumentation.removeMonitor(monitor); }
        }
    }

    @Test public void returningFromSourceRestoresPreviousChatListeners() throws Exception {
        JSONObject space = newSpace();
        long spaceId = space.getLong("id");
        long conversationId = space.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        String text = "Source return " + System.nanoTime();
        JSONObject message = (JSONObject) api.authenticated("POST", "/conversations/" + conversationId + "/messages",
                new JSONObject().put("content", text));
        try (ActivityScenario<ChatActivity> original = ActivityScenario.launch(
                ChatActivity.newIntent(context, conversationId, "Original Chat", spaceId))) {
            waitForText(text);
            AtomicReference<ChatActivity> originalScreen = new AtomicReference<>();
            original.onActivity(originalScreen::set);
            Socket socket = SharedSocketManager.get(context).socket();
            waitConnected(socket);
            Instrumentation.ActivityMonitor sourceMonitor = instrumentation.addMonitor(ChatActivity.class.getName(), null, false);
            try {
                original.onActivity(screen -> screen.startActivity(ChatActivity.forSourceMessage(
                        context, conversationId, "Source Chat", spaceId, message.optLong("id"))));
                ChatActivity sourceScreen = (ChatActivity) instrumentation.waitForMonitorWithTimeout(sourceMonitor, 5_000);
                assertNotNull(sourceScreen);
                assertNotSame(originalScreen.get(), sourceScreen);
                // The real channel metadata replaces the Intent's temporary display name.
                waitForText(text);
                instrumentation.runOnMainSync(() -> assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED,
                        sourceScreen.getLifecycle().getCurrentState()));
                pressSystemBack();
                // A shell Back event is asynchronous: ActivityScenario can still
                // expose the original stopped Activity before it resumes. Wait
                // for the same instance, not a replacement Chat or a fixed sleep.
                waitForOriginalChatResume(originalScreen.get(), sourceScreen);
                original.onActivity(screen -> {
                    assertSame(originalScreen.get(), screen);
                    assertEquals(androidx.lifecycle.Lifecycle.State.RESUMED, screen.getLifecycle().getCurrentState());
                });
                String followup = "Message after return " + System.nanoTime();
                api.authenticated("POST", "/conversations/" + conversationId + "/messages",
                        new JSONObject().put("content", followup));
                waitForText(followup);
                assertSame(socket, SharedSocketManager.get(context).socket());
                assertEquals(1, socket.listeners("new_message").size());
            } finally { instrumentation.removeMonitor(sourceMonitor); }
        }
    }

    @Test public void refreshReauthenticatesSharedSocketAndRetainsChatAndSpaceListeners() throws Exception {
        JSONObject space = newSpace();
        long spaceId = space.getLong("id");
        long conversationId = space.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        api.logout();
        ttl("3s");
        login();
        Socket socket = SharedSocketManager.get(context).socket();
        waitConnected(socket);
        String oldConnection = socket.id();
        ArrayBlockingQueue<ChatApi.MessageDto> chats = new ArrayBlockingQueue<>(10);
        SharedSocketManager manager = SharedSocketManager.get(context);
        Object owner = new Object();
        manager.claimChat(owner);
        manager.setMessageListener(chats::offer);
        manager.joinConversation(owner, conversationId);
        ArrayBlockingQueue<Long> spaces = new ArrayBlockingQueue<>(10);
        AtomicReference<CollaborationRealtime> realtime = new AtomicReference<>();
        instrumentation.runOnMainSync(() -> {
            realtime.set(new CollaborationRealtime(socket, new Handler(Looper.getMainLooper()),
                    manager::isConnected, spaces::offer));
            realtime.get().watchSpace(spaceId);
        });
        assertNotNull(spaces.poll(8, TimeUnit.SECONDS));
        int listenerCount = socket.listeners("collaboration_changed").size();
        String old = api.getAccessToken();
        ttl("15m");
        Thread.sleep(4_000);
        int refreshBefore = refreshCount();
        ExecutorService requests = Executors.newFixedThreadPool(6);
        try {
            List<Future<Object>> responses = new ArrayList<>();
            for (int i = 0; i < 6; i++) responses.add(requests.submit(() -> api.authenticated("GET", "/me", null)));
            for (Future<Object> response : responses) assertNotNull(response.get(15, TimeUnit.SECONDS));
        } finally { requests.shutdownNow(); }
        assertEquals(refreshBefore + 1, refreshCount());
        assertNotEquals(old, api.getAccessToken());
        assertSame(socket, SharedSocketManager.get(context).socket());
        assertNotNull(spaces.poll(8, TimeUnit.SECONDS));
        waitConnected(socket);
        assertNotEquals(oldConnection, socket.id());
        assertEquals(listenerCount, socket.listeners("collaboration_changed").size());
        ArrayBlockingQueue<JSONObject> replies = new ArrayBlockingQueue<>(1);
        socket.emit("collaboration_join", new Object[]{new JSONObject().put("spaceId", spaceId)},
                (io.socket.client.Ack) args -> replies.offer((JSONObject) args[0]));
        JSONObject reply = replies.poll(8, TimeUnit.SECONDS);
        assertNotNull(reply);
        assertTrue(reply.toString(), reply.getBoolean("success"));
        manager.sendMessage(conversationId, "Chat after refresh", "refresh-" + System.nanoTime(), null, "TEXT", null);
        assertEquals("Chat after refresh", chats.poll(8, TimeUnit.SECONDS).content);
        api.authenticated("POST", "/collaboration/groups/" + spaceId + "/polls",
                new JSONObject().put("question", "After refresh").put("options", new JSONArray().put("A").put("B")));
        assertNotNull(spaces.poll(8, TimeUnit.SECONDS));
        instrumentation.runOnMainSync(() -> realtime.get().watchSpace(0));
        assertTrue(socket.hasListeners("new_message"));
        api.logout();
        waitDisconnected(socket);
        assertFalse(socket.isActive());
        assertFalse(socket.hasListeners("new_message"));
    }

    @Test public void revokedRefreshSessionDisconnectsAndRemovesListeners() throws Exception {
        Socket socket = SharedSocketManager.get(context).socket();
        waitConnected(socket);
        for (ZoloApi.DeviceDto device : api.devices()) {
            if (device.isCurrent) { api.revokeDevice(device.id); break; }
        }
        try {
            api.authenticated("GET", "/me", null);
            fail("Revoked session must fail");
        } catch (java.io.IOException expected) {
            assertFalse(api.hasSession());
        }
        waitDisconnected(socket);
        assertFalse(socket.isActive());
        assertFalse(socket.hasListeners("new_message"));
    }

    @Test public void secondSocketClientUpdatesUiAndReconnectRestoresMissedChanges() throws Exception {
        JSONObject space = newSpace();
        long id = space.getLong("id");
        api.authenticated("POST", "/spaces/" + id + "/members", new JSONObject().put("username", "bao.tran"));
        JSONObject detail = (JSONObject) api.authenticated("GET", "/spaces/" + id, null);
        long memberId = 0, adminRole = 0;
        JSONArray members = detail.getJSONArray("members"), roles = detail.getJSONArray("roles");
        for (int i = 0; i < members.length(); i++) {
            if ("bao.tran".equals(members.getJSONObject(i).optString("username"))) memberId = members.getJSONObject(i).getLong("userId");
        }
        for (int i = 0; i < roles.length(); i++) {
            if ("Admin".equals(roles.getJSONObject(i).getString("name"))) adminRole = roles.getJSONObject(i).getLong("id");
        }
        assertTrue(memberId > 0 && adminRole > 0);
        api.authenticated("PATCH", "/spaces/" + id + "/members/" + memberId, new JSONObject().put("roleId", adminRole));
        try (ActivityScenario<CollaborationActivity> activity = ActivityScenario.launch(CollaborationActivity.forSpace(context, id))) {
            waitForText(space.getString("name"));
            Socket socket = SharedSocketManager.get(context).socket();
            waitConnected(socket);
            JSONObject first = peerChange(id);
            waitForResources(activity, first);
            int listeners = socket.listeners("collaboration_changed").size();
            socket.disconnect();
            waitDisconnectedConnectionOnly(socket);
            JSONObject missed = peerChange(id);
            assertSame(socket, SharedSocketManager.get(context).socket());
            waitConnected(socket);
            waitForResources(activity, missed);
            assertEquals(listeners, socket.listeners("collaboration_changed").size());
        }
    }

    private JSONObject peerChange(long spaceId) throws Exception {
        String base = context.getString(R.string.zolo_api_url).replace("/api/v1", "");
        HttpURLConnection connection = (HttpURLConnection) new URL(base + "/__test/peer-change").openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            connection.setReadTimeout(10_000);
            connection.getOutputStream().write(new JSONObject().put("spaceId", spaceId)
                    .put("question", "Peer poll " + System.nanoTime())
                    .put("title", "Peer task " + System.nanoTime()).toString().getBytes(StandardCharsets.UTF_8));
            assertEquals(200, connection.getResponseCode());
            try (java.util.Scanner input = new java.util.Scanner(connection.getInputStream()).useDelimiter("\\A")) {
                return new JSONObject(input.next());
            }
        } finally { connection.disconnect(); }
    }

    private void waitForResources(ActivityScenario<CollaborationActivity> activity, JSONObject resources) throws Exception {
        long pollId = resources.getJSONObject("poll").getLong("id");
        long taskId = resources.getJSONObject("task").getLong("id");
        AtomicBoolean loaded = new AtomicBoolean();
        for (int attempt = 0; attempt < 80 && !loaded.get(); attempt++) {
            activity.onActivity(screen -> {
                JSONObject group = new ViewModelProvider(screen).get(CollaborationViewModel.class).group();
                if (group == null) return;
                boolean hasPoll = false, hasTask = false;
                JSONArray polls = group.optJSONArray("polls"), tasks = group.optJSONArray("tasks");
                for (int i = 0; polls != null && i < polls.length(); i++) hasPoll |= polls.optJSONObject(i).optLong("id") == pollId;
                for (int i = 0; tasks != null && i < tasks.length(); i++) hasTask |= tasks.optJSONObject(i).optLong("id") == taskId;
                loaded.set(hasPoll && hasTask);
            });
            if (!loaded.get()) Thread.sleep(100);
        }
        assertTrue("UI must reload Poll/Task without manual refresh", loaded.get());
    }

    private void waitDisconnectedConnectionOnly(Socket socket) throws Exception {
        for (int i = 0; i < 50 && socket.connected(); i++) Thread.sleep(100);
        assertFalse(socket.connected());
    }

    private void waitDisconnected(Socket socket) throws Exception {
        for (int i = 0; i < 50 && socket.connected(); i++) Thread.sleep(100);
        assertFalse(socket.connected());
        for (int i = 0; i < 50 && socket.hasListeners("new_message"); i++) Thread.sleep(20);
    }

    private int refreshCount() throws Exception {
        String base = context.getString(R.string.zolo_api_url).replace("/api/v1", "");
        HttpURLConnection request = (HttpURLConnection) new URL(base + "/__test/stats").openConnection();
        try {
            try (java.util.Scanner input = new java.util.Scanner(request.getInputStream()).useDelimiter("\\A")) {
                return new JSONObject(input.next()).getInt("refreshCount");
            }
        } finally { request.disconnect(); }
    }

    private void waitConnected(Socket socket) throws Exception {
        assertNotNull(socket);
        for (int i = 0; i < 100 && !socket.connected(); i++) Thread.sleep(100);
        assertTrue("Shared socket should connect", socket.connected());
    }

    /** The UniSpace list is scrollable: wait for the actual row to be bound, then
     * bring it into the viewport and require it to be visible before clicking.
     * Requiring visibility before scrollTo deadlocks on smaller CI screens. */
    private void openUniSpaceScrollItem(String text) throws Exception {
        org.hamcrest.Matcher<android.view.View> item = allOf(withText(text),
                isDescendantOfA(withId(R.id.spaceScroll)), withEffectiveVisibility(Visibility.VISIBLE));
        long deadline = android.os.SystemClock.uptimeMillis() + 15_000;
        AtomicBoolean bound = new AtomicBoolean();
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            onView(isRoot()).check((root, error) -> {
                if (error != null) throw error;
                bound.set(hasDescendant(item).matches(root));
            });
            if (bound.get()) {
                onView(item).perform(scrollTo()).check(matches(isDisplayed())).perform(click());
                return;
            }
            Thread.sleep(100);
        }
        // Keep the failing assertion and Espresso hierarchy for a real missing row.
        onView(item).check(matches(isDisplayed()));
        fail("UniSpace item did not become available within 15 seconds: " + text);
    }

    private void waitForText(String text) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 15_000;
        AtomicBoolean visible = new AtomicBoolean();
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            // Poll without triggering Espresso's expensive screenshot handler on every miss.
            // The acceptance condition is unchanged: the requested text must be visible.
            onView(isRoot()).check((root, error) -> {
                if (error != null) throw error;
                visible.set(hasDescendant(allOf(withText(text), isDisplayed())).matches(root));
            });
            if (visible.get()) return;
            Thread.sleep(100);
        }
        fail("Text must become visible within 15 seconds: " + text);
    }

    private void waitForOriginalChatResume(ChatActivity original, ChatActivity source) throws Exception {
        long deadline = android.os.SystemClock.uptimeMillis() + 15_000;
        AtomicBoolean ready = new AtomicBoolean();
        AtomicReference<String> states = new AtomicReference<>();
        while (android.os.SystemClock.uptimeMillis() < deadline) {
            instrumentation.runOnMainSync(() -> {
                androidx.lifecycle.Lifecycle.State originalState = original.getLifecycle().getCurrentState();
                androidx.lifecycle.Lifecycle.State sourceState = source.getLifecycle().getCurrentState();
                states.set("original=" + originalState + ", source=" + sourceState
                        + ", sourceFinishing=" + source.isFinishing());
                ready.set(originalState == androidx.lifecycle.Lifecycle.State.RESUMED
                        && !original.isFinishing() && !original.isDestroyed()
                        && sourceState == androidx.lifecycle.Lifecycle.State.DESTROYED);
            });
            if (ready.get()) return;
            Thread.sleep(100);
        }
        fail("Back must finish the source Chat and resume the original instance within 15 seconds: "
                + states.get());
    }

    private void pressSystemBack() throws Exception {
        try (ParcelFileDescriptor fd = instrumentation.getUiAutomation().executeShellCommand("input keyevent KEYCODE_BACK");
             ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] buffer = new byte[256];
            while (input.read(buffer) != -1) { /* Drain the shell process output. */ }
        }
    }
}
