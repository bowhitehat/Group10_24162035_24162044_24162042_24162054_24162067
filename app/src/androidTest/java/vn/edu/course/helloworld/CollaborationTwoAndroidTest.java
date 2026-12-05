package vn.edu.course.helloworld;

import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.util.Log;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import io.socket.client.Socket;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBackUnconditionally;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/** Launch simultaneously with -e tv4TwoAndroid owner/member on two separate emulators. */
@RunWith(AndroidJUnit4.class)
@androidx.test.filters.SdkSuppress(minSdkVersion = 33)
public class CollaborationTwoAndroidTest {
    private Context context;
    private ZoloApi api;
    private String role;
    private ActivityScenario<CollaborationActivity> collaboration;
    private long spaceId, conversationId, memberId;
    private final String taskTitle = "Task hai Android";
    private final String sourceText = "Nguồn Smart Action hai Android";

    @Test public void collaborationAcrossTwoIndependentAndroidDevices() throws Exception {
        role = InstrumentationRegistry.getArguments().getString("tv4TwoAndroid", "");
        org.junit.Assume.assumeTrue(role.equals("owner") || role.equals("member"));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        CollaborationTestEnvironment.prepare(context);
        api = ZoloApi.get(context);
        api.clearSession();
        try {
            login();
            if (role.equals("owner")) owner(); else member();
            mark("complete");
        } catch (Throwable error) {
            try { put(role + "_failure", new JSONObject().put("message", error.toString())); }
            catch (Exception ignored) { }
            throw error;
        } finally {
            if (collaboration != null) collaboration.close();
            try { api.logout(); } catch (Exception ignored) { api.clearSession(); }
        }
    }

    private void login() throws Exception {
        ZoloApi.LoginData login = api.login(role.equals("owner") ? "minh.nguyen@gmail.com" : "bao.tran@gmail.com", "123456");
        if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
        assertTrue(api.hasSession());
    }

    private Object rest(String method, String path, JSONObject body) throws Exception {
        return api.authenticated(method, path, body);
    }
    private String group() { return "/collaboration/groups/" + spaceId; }
    private JSONObject task(String title) throws Exception {
        return new JSONObject().put("title", title).put("description", JSONObject.NULL)
                .put("assigneeId", memberId).put("dueDate", JSONObject.NULL);
    }

    private void owner() throws Exception {
        JSONObject space = (JSONObject) rest("POST", "/spaces", new JSONObject().put("name", "TV4 hai Android"));
        spaceId = space.getLong("id");
        rest("POST", "/spaces/" + spaceId + "/members", new JSONObject().put("username", "bao.tran"));
        rest("POST", group() + "/enable", null);
        JSONObject detail = (JSONObject) rest("GET", "/spaces/" + spaceId, null);
        conversationId = detail.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        JSONArray members = detail.getJSONArray("members");
        for (int i=0; i<members.length(); i++) if (members.getJSONObject(i).optString("username").equals("bao.tran"))
            memberId = members.getJSONObject(i).getLong("userId");
        assertTrue(memberId > 0);
        put("space", new JSONObject().put("id",spaceId).put("conversationId",conversationId).put("memberId",memberId));
        openCollaboration();
        await("member_ready");
        // Create through the real Android form; the other Android must reload itself.
        onView(withText("Tạo bình chọn")).perform(scrollTo(), click());
        onView(withHint("Câu hỏi")).perform(replaceText("Poll hai Android"));
        onView(withHint("Mỗi lựa chọn một dòng")).perform(replaceText("Sáng\nChiều"), closeSoftKeyboard());
        onView(withText("Lưu")).perform(click());
        await("member_voted");
        awaitGroup(g -> resource(g,"polls","question","Poll hai Android") != null
                && resource(g,"polls","question","Poll hai Android").optJSONArray("options").optJSONObject(0).optInt("votes") == 1);
        pass("poll");

        JSONObject created = (JSONObject) rest("POST",group()+"/tasks",task(taskTitle));
        put("task",created);
        await("member_task_updated");
        awaitGroup(g -> "IN_PROGRESS".equals(resource(g,"tasks","title",taskTitle).optString("status")));
        pass("task");

        ChatActivity chat = openChat("Kênh test hai Android");
        try {
            onView(withId(R.id.chatInput)).perform(replaceText(sourceText), closeSoftKeyboard());
            onView(withId(R.id.chatSendButton)).perform(click());
            waitText(sourceText);
            android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
            android.app.Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(CollaborationActivity.class.getName(),null,false);
            try {
                onView(withText(sourceText)).perform(longClick());
                onView(withText("Tạo công việc từ tin nhắn")).perform(click());
                CollaborationActivity screen = (CollaborationActivity) instrumentation.waitForMonitorWithTimeout(monitor,15_000);
                assertNotNull(screen);
                waitText("Lưu");
                onView(withText("Lưu")).perform(click());
                waitUntil(() -> {
                    try { return resource((JSONObject) rest("GET",group(),null),"tasks","title",sourceText) != null; }
                    catch (Exception error) { return false; }
                }, 30_000, "Linked task saved");
                JSONObject linked = resource((JSONObject) rest("GET",group(),null),"tasks","title",sourceText);
                assertTrue(linked.optLong("sourceMessageId") > 0);
                // Put source outside the newest page before B navigates to it.
                for(int i=0;i<35;i++) rest("POST","/conversations/"+conversationId+"/messages",new JSONObject().put("content","Later "+i));
                put("smart_task",linked);
                await("member_source_opened");
                instrumentation.runOnMainSync(screen::finish);
                instrumentation.waitForIdleSync();
            } finally { instrumentation.removeMonitor(monitor); }
        } finally { finish(chat); }
        pass("smart_action");
        sharedChat();
        await("member_offline_start");
        waitUntil(() -> {
            try {
                JSONArray users = state().getJSONArray("connectedUsers");
                for(int i=0;i<users.length();i++) if(users.optLong(i)==memberId) return false;
                return true;
            } catch(Exception error) { return false; }
        },70_000,"B actually disconnected after disabling Wi-Fi/data");
        rest("PUT",group()+"/tasks/"+created.getLong("id"),task("Task đổi khi B mất mạng"));
        mark("offline_edited");
        await("member_reconnected");
        pass("reconnect");

        await("member_refreshed");
        rest("POST",group()+"/polls",new JSONObject().put("question","Poll sau refresh").put("options",new JSONArray().put("A").put("B")));
        await("member_refresh_received");
        pass("refresh");
        await("member_logged_out");
        rest("POST",group()+"/tasks",task("Task sau logout"));
        mark("after_logout");
        await("member_logout_checked");
        pass("logout");

        await("member_rejoined");
        rest("DELETE","/spaces/"+spaceId+"/members/"+memberId,null);
        rest("POST",group()+"/polls",new JSONObject().put("question","Poll sau xóa thành viên").put("options",new JSONArray().put("A").put("B")));
        mark("removed");
        await("member_denied");
        pass("revocation");
    }

    private void member() throws Exception {
        JSONObject space = await("space");
        spaceId=space.getLong("id"); conversationId=space.getLong("conversationId"); memberId=space.getLong("memberId");
        openCollaboration(); mark("ready");
        awaitGroup(g -> resource(g,"polls","question","Poll hai Android") != null);
        onView(withText("Sáng · 0 phiếu")).perform(scrollTo(),click());
        mark("voted"); pass("poll");
        JSONObject created=await("task");
        awaitGroup(g -> resource(g,"tasks","title",taskTitle)!=null);
        assertEquals(memberId,resource(snapshot(),"tasks","title",taskTitle).getLong("assigneeId"));
        onView(withText("Cập nhật trạng thái")).perform(scrollTo(),click());
        onView(withText("Đang làm")).perform(click());
        awaitGroup(g -> "IN_PROGRESS".equals(resource(g,"tasks","title",taskTitle).optString("status")));
        mark("task_updated"); pass("task");

        JSONObject linked=await("smart_task");
        awaitGroup(g -> resource(g,"tasks","title",sourceText)!=null);
        Socket before=SharedSocketManager.get(context).socket();
        onView(withText("Xem tin nhắn gốc")).perform(scrollTo(),click());
        waitText("Mở hội thoại"); onView(withText("Mở hội thoại")).perform(click());
        waitText(sourceText); onView(withText(sourceText)).check(matches(isDescendantOfA(isActivated())));
        assertSame(before,SharedSocketManager.get(context).socket());
        pressBackUnconditionally();
        awaitGroup(g -> resource(g,"tasks","title",sourceText).optLong("sourceMessageId")==linked.optLong("sourceMessageId"));
        mark("source_opened"); pass("smart_action");
        sharedChat();

        Socket offline=SharedSocketManager.get(context).socket();
        int listeners=offline.listeners("collaboration_changed").size();
        mark("offline_start");
        try {
            shell("svc wifi disable"); shell("svc data disable");
            waitUntil(() -> !offline.connected(),60_000,"B socket disconnected without calling disconnect()");
            // Keep the device offline past Socket.IO's default heartbeat deadline
            // so A can verify the server no longer has B before editing the Task.
            Thread.sleep(50_000);
        } finally { shell("svc wifi enable"); shell("svc data enable"); }
        await("owner_offline_edited");
        waitUntil(offline::connected,90_000,"B socket reconnects");
        awaitGroup(g -> resource(g,"tasks","title","Task đổi khi B mất mạng")!=null);
        assertEquals(listeners,offline.listeners("collaboration_changed").size());
        assertEquals(2,snapshot().getJSONArray("tasks").length());
        mark("reconnected"); pass("reconnect");

        collaboration.close(); collaboration=null; api.logout();
        ttl("3s"); login(); ttl("15m"); openCollaboration();
        Socket refreshed=SharedSocketManager.get(context).socket();
        String old=refreshed.id(); int refreshListeners=refreshed.listeners("collaboration_changed").size();
        Thread.sleep(4_000); rest("GET","/me",null);
        waitUntil(() -> refreshed.connected() && !old.equals(refreshed.id()),30_000,"Same Android Socket reauthenticates");
        assertSame(refreshed,SharedSocketManager.get(context).socket());
        assertEquals(refreshListeners,refreshed.listeners("collaboration_changed").size());
        mark("refreshed");
        awaitGroup(g -> resource(g,"polls","question","Poll sau refresh")!=null);
        mark("refresh_received"); pass("refresh");

        api.logout();
        waitUntil(() -> !refreshed.connected() && !refreshed.isActive(),15_000,"Logout stops reconnect");
        mark("logged_out"); await("owner_after_logout"); Thread.sleep(1_000);
        assertFalse(refreshed.hasListeners("collaboration_changed"));
        assertFalse(refreshed.hasListeners("new_message")); assertFalse(api.hasSession());
        mark("logout_checked"); pass("logout");
        collaboration.close(); collaboration=null; login(); openCollaboration();
        Socket removed=SharedSocketManager.get(context).socket();
        java.util.concurrent.atomic.AtomicInteger changes=new java.util.concurrent.atomic.AtomicInteger();
        io.socket.emitter.Emitter.Listener changed=args -> changes.incrementAndGet();
        removed.on("collaboration_changed",changed);
        mark("rejoined"); await("owner_removed"); Thread.sleep(1_000);
        assertEquals(0,changes.get());
        try { rest("GET",group(),null); fail("Removed member REST must fail"); }
        catch(CollaborationApi.ApiException error) { assertTrue(error.status==403 || error.status==404); }
        try { rest("GET","/conversations/"+conversationId+"/messages",null); fail("Removed member Chat must fail"); }
        catch(CollaborationApi.ApiException error) { assertTrue(error.status==403 || error.status==404); }
        assertFalse(join(removed).getBoolean("success"));
        removed.off("collaboration_changed",changed);
        mark("denied"); pass("revocation");
    }

    private void sharedChat() throws Exception {
        Socket same=SharedSocketManager.get(context).socket();
        ChatActivity chat=openChat("Chat hai Android");
        try {
            waitText("Chat hai Android"); mark("chat_ready");
            await(role.equals("owner")?"member_chat_ready":"owner_chat_ready");
            if(role.equals("owner")) {
                onView(withId(R.id.chatInput)).perform(replaceText("A gửi B qua Socket chung"),closeSoftKeyboard());
                onView(withId(R.id.chatSendButton)).perform(click());
                waitText("B trả lời A qua Socket chung"); mark("chat_received");
            } else {
                waitText("A gửi B qua Socket chung");
                onView(withId(R.id.chatInput)).perform(replaceText("B trả lời A qua Socket chung"),closeSoftKeyboard());
                onView(withId(R.id.chatSendButton)).perform(click());
                await("owner_chat_received");
            }
        } finally { finish(chat); }
        assertSame(same,SharedSocketManager.get(context).socket());
        waitUntil(() -> same.listeners("collaboration_changed").size()==1,15_000,"One TV4 listener after returning from Chat");
        pass("shared_socket");
    }

    private ChatActivity openChat(String title) {
        android.app.Instrumentation instrumentation=InstrumentationRegistry.getInstrumentation();
        android.app.Instrumentation.ActivityMonitor monitor=instrumentation.addMonitor(ChatActivity.class.getName(),null,false);
        try {
            // Nested navigation must preserve the existing task. ActivityScenario.launch
            // adds NEW_TASK|CLEAR_TASK and would destroy the underlying Collaboration.
            collaboration.onActivity(screen -> screen.startActivity(ChatActivity.newIntent(context,conversationId,title,spaceId)));
            ChatActivity chat=(ChatActivity)instrumentation.waitForMonitorWithTimeout(monitor,15_000);
            assertNotNull(chat);
            return chat;
        } finally { instrumentation.removeMonitor(monitor); }
    }
    private void finish(android.app.Activity activity) {
        android.app.Instrumentation instrumentation=InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(activity::finish);
        instrumentation.waitForIdleSync();
    }

    private void openCollaboration() throws Exception {
        collaboration=ActivityScenario.launch(CollaborationActivity.forSpace(context,spaceId));
        awaitGroup(g -> g.optLong("id")==spaceId);
        Socket socket=SharedSocketManager.get(context).socket();
        waitUntil(socket::connected,30_000,"Socket connected");
        assertTrue(join(socket).getBoolean("success"));
        Thread.sleep(300);
    }
    private JSONObject join(Socket socket) throws Exception {
        ArrayBlockingQueue<JSONObject> replies=new ArrayBlockingQueue<>(1);
        socket.emit("collaboration_join",new Object[]{new JSONObject().put("spaceId",spaceId)},
                (io.socket.client.Ack) args -> replies.offer((JSONObject)args[0]));
        JSONObject reply=replies.poll(15,TimeUnit.SECONDS); assertNotNull(reply); return reply;
    }
    private JSONObject snapshot() {
        AtomicReference<JSONObject> group=new AtomicReference<>();
        collaboration.onActivity(screen -> group.set(new ViewModelProvider(screen).get(CollaborationViewModel.class).group()));
        return group.get();
    }
    private void awaitGroup(Predicate<JSONObject> condition) throws Exception {
        waitUntil(() -> {
            JSONObject group=snapshot();
            try { return group!=null && condition.test(group); }
            catch(NullPointerException ignored) { return false; }
        },60_000,"Realtime snapshot on "+role);
    }
    private static JSONObject resource(JSONObject group,String collection,String field,String text) {
        JSONArray values=group.optJSONArray(collection);
        for(int i=0;values!=null && i<values.length();i++) {
            JSONObject value=values.optJSONObject(i);
            if(text.equals(value.optString(field))) return value;
        }
        return null;
    }
    private void waitText(String text) throws Exception {
        waitUntil(() -> {
            try { onView(withText(text)).check(matches(isDisplayed())); return true; }
            catch(androidx.test.espresso.NoMatchingViewException | AssertionError error) { return false; }
        },45_000,"Text visible: "+text);
    }
    private void waitUntil(BooleanSupplier condition,long timeout,String message) throws Exception {
        long end=android.os.SystemClock.elapsedRealtime()+timeout;
        while(android.os.SystemClock.elapsedRealtime()<end) {
            if(condition.getAsBoolean()) return;
            Thread.sleep(250);
        }
        fail(message);
    }
    private void mark(String name) throws Exception { put(role+"_"+name,new JSONObject().put("ok",true)); }
    private void pass(String name) throws Exception {
        Log.i("TV4TwoAndroid","PASS "+role+" "+name);
        mark("pass_"+name);
    }
    private JSONObject await(String key) throws Exception {
        long end=android.os.SystemClock.elapsedRealtime()+120_000;
        while(android.os.SystemClock.elapsedRealtime()<end) {
            try {
                JSONObject values=state();
                assertFalse(values.toString(),values.has("owner_failure") || values.has("member_failure"));
                if(values.has(key)) return values.getJSONObject(key);
            } catch(java.io.IOException offline) {
                // Wi-Fi enable is asynchronous. Retry coordination while routing
                // recovers, without changing or manually reconnecting the app Socket.
            }
            Thread.sleep(300);
        }
        throw new AssertionError("Timed out waiting for "+key);
    }
    private String base() { return context.getString(R.string.zolo_api_url).replace("/api/v1",""); }
    private JSONObject state() throws Exception {
        HttpURLConnection request=(HttpURLConnection)new URL(base()+"/__test/two-android").openConnection();
        request.setConnectTimeout(5_000); request.setReadTimeout(5_000);
        try(java.io.InputStream input=request.getInputStream()) {
            return new JSONObject(new String(input.readAllBytes(),StandardCharsets.UTF_8));
        } finally { request.disconnect(); }
    }
    private void put(String key,JSONObject body) throws Exception {
        HttpURLConnection request=(HttpURLConnection)new URL(base()+"/__test/two-android/"+key).openConnection();
        request.setRequestMethod("POST"); request.setRequestProperty("Content-Type","application/json");
        request.setConnectTimeout(5_000); request.setReadTimeout(5_000); request.setDoOutput(true);
        try { request.getOutputStream().write(body.toString().getBytes(StandardCharsets.UTF_8)); assertEquals(204,request.getResponseCode()); }
        finally { request.disconnect(); }
    }
    private void ttl(String value) throws Exception {
        HttpURLConnection request=(HttpURLConnection)new URL(base()+"/__test/token-ttl").openConnection();
        request.setRequestMethod("POST"); request.setDoOutput(true);
        try { request.getOutputStream().write(value.getBytes(StandardCharsets.UTF_8)); assertEquals(204,request.getResponseCode()); }
        finally { request.disconnect(); }
    }
    private void shell(String command) throws Exception {
        ParcelFileDescriptor output=InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
        try(java.io.InputStream input=new ParcelFileDescriptor.AutoCloseInputStream(output)) { input.readAllBytes(); }
    }
}
