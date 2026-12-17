package vn.edu.course.helloworld;

import android.content.Context;
import android.os.SystemClock;
import androidx.annotation.Nullable;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

/** Run both roles against the same disposable fixture and separate Android app sessions. */
@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 33)
public class UniSpaceChatAccessTwoAndroidTest {
    private static final String HISTORY = "Lịch sử kênh TV3–TV2";
    private Context context;
    private String role;
    private ZoloApi api;

    @Test public void openChatTracksUniSpaceAccessChanges() throws Throwable {
        role = InstrumentationRegistry.getArguments().getString("tv3ChatAccess", "");
        Assume.assumeTrue(role.equals("owner") || role.equals("member"));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (role.equals("member")) CollaborationTestEnvironment.prepare(context);
        else assertTrue(context.getPackageName().endsWith(".tv4review")
                || context.getPackageName().endsWith(".tv3owner"));
        try (EmulatorSystemDialogs ignored = role.equals("member") ? new EmulatorSystemDialogs() : null) {
            api = ZoloApi.get(context);
            api.clearSession();
            ZoloApi.LoginData login = api.login(role.equals("owner")
                    ? "minh.nguyen@gmail.com" : "bao.tran@gmail.com", "123456");
            if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
            assertTrue(api.hasSession());
            if (role.equals("owner")) owner();
            else member();
            mark(role + "_done");
        } catch (Throwable error) {
            try { write(role + "_failed", new JSONObject().put("message", error.toString())); }
            catch (Exception ignored) { /* The instrumentation result still records the failure. */ }
            throw error;
        } finally {
            if (api != null) api.clearSession();
        }
    }

    private void owner() throws Exception {
        JSONObject created = request("POST", "/spaces", new JSONObject()
                .put("name", "TV3 TV2 " + UUID.randomUUID().toString().substring(0, 8)));
        long spaceId = created.getLong("id");
        String space = "/spaces/" + spaceId;
        JSONObject member = request("POST", space + "/members", new JSONObject().put("username", "bao.tran"));
        String membership = space + "/members/" + member.getLong("userId");
        JSONObject detail = request("GET", space, null);
        JSONObject channel = detail.getJSONArray("channels").getJSONObject(0);
        long conversationId = channel.getLong("conversationId");
        String channelPath = space + "/channels/" + channel.getLong("id");

        long adminId = roleId(detail.getJSONArray("roles"), "Admin");
        long memberRoleId = roleId(detail.getJSONArray("roles"), "Member");
        request("PATCH", membership, new JSONObject().put("roleId", adminId));
        request("PATCH", channelPath + "/access", new JSONObject()
                .put("isPrivate", false).put("defaultAccess", "READ").put("rules", new JSONArray()));
        write("space", new JSONObject().put("id", spaceId).put("conversationId", conversationId));

        // Send after the member's login and subscription so the PIN history cutoff allows the message.
        await("ready_for_message");
        request("POST", "/conversations/" + conversationId + "/messages", new JSONObject().put("content", HISTORY));
        await("chat_open");
        request("PATCH", membership, new JSONObject().put("roleId", memberRoleId));
        await("read_only_seen");

        request("DELETE", membership, null);
        await("removed_chat_closed");
        request("POST", space + "/members", new JSONObject().put("username", "bao.tran"));
        mark("readmitted");
        await("chat_reopened");

        request("DELETE", channelPath, null);
        await("archived_chat_closed");
        JSONObject restored = request("POST", channelPath + "/restore", null);
        assertEquals(conversationId, restored.getLong("conversationId"));
        mark("restored");
        await("history_restored");
    }

    private void member() throws Exception {
        JSONObject space = await("space");
        long spaceId = space.getLong("id");
        long conversationId = space.getLong("conversationId");
        try (ActivityScenario<ChatActivity> chat = openChat(spaceId, conversationId)) {
            awaitUi(() -> onView(withId(R.id.chatInput)).check(matches(isEnabled())));
            awaitCondition(() -> {
                io.socket.client.Socket socket = SharedSocketManager.get(context).socket();
                return socket != null && socket.connected();
            }, "member chat socket is connected");
            mark("ready_for_message");
            awaitUi(() -> onView(withText(HISTORY)).check(matches(isDisplayed())));
            mark("chat_open");
            assertReadOnly();
            mark("read_only_seen");
            awaitClosed(chat, "chat closes after removal");
            mark("removed_chat_closed");
        }
        await("readmitted");
        try (ActivityScenario<ChatActivity> chat = openChat(spaceId, conversationId)) {
            assertReadOnly();
            mark("chat_reopened");
            awaitClosed(chat, "chat closes after channel archive");
            mark("archived_chat_closed");
        }
        await("restored");
        try (ActivityScenario<ChatActivity> chat = openChat(spaceId, conversationId)) {
            assertReadOnly();
            mark("history_restored");
        }
    }

    private ActivityScenario<ChatActivity> openChat(long spaceId, long conversationId) {
        return ActivityScenario.launch(ChatActivity.newIntent(context, conversationId, "# chung", spaceId));
    }

    private void assertReadOnly() {
        awaitUi(() -> onView(withSubstring("Kênh chỉ đọc")).check(matches(isDisplayed())));
        onView(withId(R.id.chatInput)).check(matches(not(isEnabled())));
        onView(withId(R.id.chatSendButton)).check(matches(not(isEnabled())));
        awaitUi(() -> onView(withText(HISTORY)).check(matches(isDisplayed())));
    }

    private void awaitClosed(ActivityScenario<ChatActivity> chat, String message) {
        awaitCondition(() -> chat.getState() == Lifecycle.State.DESTROYED, message);
    }

    private void awaitUi(Runnable assertion) {
        long deadline = SystemClock.elapsedRealtime() + 40_000;
        do {
            try {
                assertion.run();
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException pending) {
                SystemClock.sleep(150);
            }
        } while (SystemClock.elapsedRealtime() < deadline);
        assertion.run();
    }

    private static void awaitCondition(BooleanSupplier satisfied, String message) {
        long deadline = SystemClock.elapsedRealtime() + 40_000;
        while (!satisfied.getAsBoolean() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(150);
        assertTrue(message, satisfied.getAsBoolean());
    }

    private JSONObject request(String method, String path, @Nullable JSONObject body) throws Exception {
        return (JSONObject) api.authenticated(method, path, body);
    }

    private static long roleId(JSONArray roles, String name) throws Exception {
        for (int index = 0; index < roles.length(); index++) {
            JSONObject item = roles.getJSONObject(index);
            if (item.getString("name").equals(name)) return item.getLong("id");
        }
        throw new AssertionError("Missing role " + name);
    }

    private void mark(String key) throws Exception {
        write(key, new JSONObject().put("seen", true));
    }

    private JSONObject await(String name) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 90_000;
        String peer = role.equals("owner") ? "member" : "owner";
        do {
            JSONObject state = fixture("", null);
            if (state.has("tv3_" + peer + "_failed")) fail(peer + ": " + state.getJSONObject("tv3_" + peer + "_failed").optString("message"));
            JSONObject value = state.optJSONObject("tv3_" + name);
            if (value != null) return value;
            SystemClock.sleep(250);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Timed out waiting for " + name);
    }

    private void write(String key, JSONObject value) throws Exception {
        fixture("/tv3_" + key, value);
    }

    private JSONObject fixture(String suffix, @Nullable JSONObject value) throws Exception {
        String base = context.getString(R.string.zolo_api_url).replace("/api/v1", "/__test/two-android");
        HttpURLConnection connection = (HttpURLConnection) new URL(base + suffix).openConnection();
        connection.setConnectTimeout(4_000);
        connection.setReadTimeout(4_000);
        try {
            if (value != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(value.toString().getBytes(StandardCharsets.UTF_8));
                }
                assertEquals(204, connection.getResponseCode());
                return new JSONObject();
            }
            assertEquals(200, connection.getResponseCode());
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                return new JSONObject(output.toString(StandardCharsets.UTF_8.name()));
            }
        } finally {
            connection.disconnect();
        }
    }
}
