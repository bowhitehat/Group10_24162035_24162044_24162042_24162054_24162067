package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.widget.ScrollView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import io.socket.client.Socket;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceRealtimeIntegrationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    private static String sharedOwnerToken;
    private String ownerToken, name, base;
    private long spaceId, baoId, studyId, projectId, exerciseId, memberRoleId, customRoleId;
    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        if (sharedOwnerToken == null) {
            login("minh.nguyen@gmail.com");
            sharedOwnerToken = api.getAccessToken();
        }
        ownerToken = sharedOwnerToken;
        name = "Realtime " + System.nanoTime();
        spaceId = ((JSONObject)remote("POST", "/spaces", new JSONObject().put("name", name))).getLong("id");
        base = "/spaces/" + spaceId;
        // Fixture schemas can reuse IDs between runs; reset only this newly created Space's view preference.
        android.content.SharedPreferences collapsed = context.getSharedPreferences("unispace_category_collapsed", Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor edit = collapsed.edit();
        for (String key : collapsed.getAll().keySet()) {
            String[] parts = key.split(":");
            if (parts.length == 3 && parts[1].equals(String.valueOf(spaceId))) edit.remove(key);
        }
        edit.commit();
        remote("POST", base + "/members", new JSONObject().put("username", "bao.tran"));
        JSONObject data = (JSONObject)remote("GET", base, null);
        JSONArray roles = data.getJSONArray("roles"), members = data.getJSONArray("members");
        long adminRoleId = 0;
        for (int i = 0; i < roles.length(); i++) {
            JSONObject role = roles.getJSONObject(i);
            if ("Admin".equals(role.getString("name"))) adminRoleId = role.getLong("id");
            if ("Member".equals(role.getString("name"))) memberRoleId = role.getLong("id");
        }
        for (int i = 0; i < members.length(); i++) if ("bao.tran".equals(members.getJSONObject(i).getString("username")))
            baoId = members.getJSONObject(i).getLong("userId");
        remote("PATCH", base + "/members/" + baoId, new JSONObject().put("roleId", adminRoleId));
        studyId = ((JSONObject)remote("POST", base + "/categories", new JSONObject().put("name", "Học tập"))).getLong("id");
        projectId = ((JSONObject)remote("POST", base + "/categories", new JSONObject().put("name", "Dự án"))).getLong("id");
        exerciseId = ((JSONObject)remote("POST", base + "/channels",
                new JSONObject().put("name", "bai-tap").put("categoryId", studyId))).getLong("id");
        customRoleId = ((JSONObject)remote("POST", base + "/roles", new JSONObject().put("name", "Nhóm học")
                .put("colorHex", "#15803D").put("permissions", new JSONObject()))).getLong("id");
        login("bao.tran@gmail.com");
    }
    @After public void cleanup() {
        if (systemDialogs != null) systemDialogs.close();
        if (api != null) api.clearSession();
    }
    private void login(String email) throws Exception {
        api.clearSession();
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
    }
    private JSONObject remote(String method, String path, JSONObject body) throws Exception {
        String root = context.getString(R.string.zolo_api_url);
        HttpURLConnection connection = (HttpURLConnection)new URL(root + path).openConnection();
        connection.setRequestMethod(method); connection.setConnectTimeout(10000); connection.setReadTimeout(15000);
        connection.setRequestProperty("Authorization", "Bearer " + ownerToken);
        if (body != null) {
            connection.setDoOutput(true); connection.setRequestProperty("Content-Type", "application/json");
            try (OutputStream output = connection.getOutputStream()) { output.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        }
        int status = connection.getResponseCode();
        InputStream input = status < 400 ? connection.getInputStream() : connection.getErrorStream();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096]; int length;
        try (InputStream stream = input) { while ((length = stream.read(buffer)) != -1) bytes.write(buffer, 0, length); }
        connection.disconnect();
        JSONObject result = new JSONObject(bytes.toString("UTF-8"));
        assertTrue("Remote owner operation failed: " + result, status >= 200 && status < 300);
        return result.optJSONObject("data");
    }
    private void openSpace() {
        waitFor("UniSpace đã tham gia");
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác");
        waitConnected();
        waitLoaded();
    }
    private void waitConnected() {
        long end = System.currentTimeMillis() + 20000;
        do {
            if (SharedSocketManager.get(context).isConnected()) return;
            pause(150);
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Shared socket did not connect");
    }
    @Test public void contactPickerClosesImmediatelyWhenMembershipIsRevoked() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withText("+ Mời từ danh bạ")).perform(scrollTo(), click());
            waitFor("Chọn tối đa 50 bạn.");
            onView(withText("Mời từ danh bạ")).inRoot(isDialog()).check(matches(isDisplayed()));
            remote("DELETE", base + "/members/" + baoId, null);
            waitFor("UniSpace đã tham gia");
            onView(withText("Mời từ danh bạ")).check(doesNotExist());
            onView(withContentDescription("Mở UniSpace " + name)).check(doesNotExist());
        }
    }
    @Test public void membersJoinChangeRolesAndLeaveWithoutPressingRefresh() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withHint("Tìm thành viên hoặc @username")).perform(scrollTo(), replaceText("ha.linh"), closeSoftKeyboard());
            remote("POST", base + "/members", new JSONObject().put("username", "ha.linh"));
            waitFor("Hà Linh");
            onView(withHint("Tìm thành viên hoặc @username")).check(matches(withText("ha.linh")));
            JSONObject group = (JSONObject)api.authenticated("GET", base, null);
            JSONArray members = group.getJSONArray("members"); long haId = 0;
            for (int i = 0; i < members.length(); i++) if ("ha.linh".equals(members.getJSONObject(i).getString("username")))
                haId = members.getJSONObject(i).getLong("userId");
            remote("PATCH", base + "/members/" + haId, new JSONObject().put("roleId", customRoleId));
            waitFor("Nhóm học");
            capture("tv3-realtime-members");
            remote("DELETE", base + "/members/" + haId, null);
            waitFor("Không tìm thấy thành viên");
            onView(withHint("Tìm thành viên hoặc @username")).check(matches(withText("ha.linh")));
        }
    }
    @Test public void categoriesChannelsAndRoleMetadataUpdateAndKeepTheSelectedTab() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Thu gọn danh mục Học tập")).perform(scrollTo(), click());
            remote("PATCH", base + "/categories/" + studyId, new JSONObject().put("name", "Ôn tập"));
            waitFor("Ôn tập");
            onView(withContentDescription("Mở rộng danh mục Ôn tập")).perform(scrollTo()).check(matches(isDisplayed()));
            remote("PATCH", base + "/categories/order", new JSONObject().put("categoryIds", new JSONArray().put(projectId).put(studyId)));
            remote("POST", base + "/categories", new JSONObject().put("name", "Giải trí"));
            waitFor("Giải trí");
            onView(withContentDescription("Mở rộng danh mục Ôn tập")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withContentDescription("Tab Vai trò")).perform(click());
            remote("PATCH", base + "/roles/" + customRoleId, new JSONObject().put("name", "Nhóm Android").put("colorHex", "#0369A1"));
            waitFor("Nhóm Android");
            onView(withHint("Tìm kênh")).check(doesNotExist());
            screen.recreate();
            waitFor("Nhóm Android");
            assertEquals(1, SharedSocketManager.get(context).socket().listeners("unispace_changed").size());
        }
    }
    @Test public void categoryDraftSurvivesRemoteChangesAndAppliesThemAfterClosingDialog() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("+ Tạo danh mục")).perform(scrollTo(), click());
            onView(withHint("Tên danh mục")).perform(replaceText("Bản nháp của tôi"), closeSoftKeyboard());
            remote("POST", base + "/categories", new JSONObject().put("name", "Từ quản trị khác"));
            pause(900);
            onView(withHint("Tên danh mục")).check(matches(withText("Bản nháp của tôi")));
            capture("tv3-realtime-draft");
            onView(withText("Hủy")).inRoot(isDialog()).perform(click());
            waitFor("Từ quản trị khác");
        }
    }
    @Test public void remoteRemovalClosesProtectedContentAndOpenFormsImmediately() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("+ Tạo kênh")).perform(scrollTo(), click());
            onView(withHint("Tên kênh")).perform(replaceText("Bản nháp riêng"), closeSoftKeyboard());
            remote("DELETE", base + "/members/" + baoId, null);
            waitFor("UniSpace đã tham gia");
            onView(withHint("Tên kênh")).check(doesNotExist());
            onView(withContentDescription("Mở UniSpace " + name)).check(doesNotExist());
            try { api.authenticated("GET", base, null); fail("Removed member must lose access"); }
            catch (CollaborationApi.ApiException expected) { assertEquals(404, expected.status); }
            capture("tv3-realtime-removed");
        }
    }
    @Test public void permissionChangesHideManagementActionsWithoutLosingTheMemberTab() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withText("+ Mời từ danh bạ")).perform(scrollTo()).check(matches(isDisplayed()));
            remote("PATCH", base + "/members/" + baoId, new JSONObject().put("roleId", memberRoleId));
            waitFor("Member · ");
            onView(withText("+ Mời từ danh bạ")).check(doesNotExist());
            onView(withHint("Tìm thành viên hoặc @username")).perform(scrollTo()).check(matches(isDisplayed()));
        }
    }
    @Test public void reconnectReconcilesChangesMissedWhileTheSocketWasDisconnected() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            Socket socket = SharedSocketManager.get(context).socket();
            socket.io().reconnection(false); socket.disconnect();
            pause(1200); waitLoaded();
            remote("POST", base + "/categories", new JSONObject().put("name", "Khi mất kết nối"));
            socket.io().reconnection(true);
            SharedSocketManager.get(context).connect();
            waitConnected();
            waitFor("Khi mất kết nối");
        }
    }
    @Test public void foregroundResyncPreservesScrollAndDoesNotAccumulateListeners() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("+ Tạo danh mục")).perform(scrollTo());
            final int[] position = new int[1];
            screen.onActivity(activity -> position[0] = ((ScrollView)activity.findViewById(R.id.spaceScroll)).getScrollY());
            remote("POST", base + "/categories", new JSONObject().put("name", "Cuộn giữ nguyên"));
            pause(1200); waitLoaded();
            screen.onActivity(activity -> assertEquals(position[0], ((ScrollView)activity.findViewById(R.id.spaceScroll)).getScrollY()));
            screen.moveToState(Lifecycle.State.CREATED);
            assertEquals(0, SharedSocketManager.get(context).socket().listeners("unispace_changed").size());
            remote("PATCH", base + "/categories/" + projectId, new JSONObject().put("name", "Khi mở lại"));
            screen.moveToState(Lifecycle.State.RESUMED);
            waitFor("Khi mở lại");
            assertEquals(1, SharedSocketManager.get(context).socket().listeners("unispace_changed").size());
        }
    }
    @Test public void membershipInAnotherSpaceUpdatesTheRailWithoutChangingTheOpenTab() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Tab Vai trò")).perform(click());
            String otherName = "Moi " + System.nanoTime();
            JSONObject other = remote("POST", "/spaces", new JSONObject().put("name", otherName));
            remote("POST", "/spaces/" + other.getLong("id") + "/members", new JSONObject().put("username", "bao.tran"));
            long end = System.currentTimeMillis() + 20000;
            boolean found = false;
            do {
                try { onView(withContentDescription("Mở UniSpace " + otherName)).check(matches(isDisplayed())); found = true; break; }
                catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
                pause(150);
            } while (System.currentTimeMillis() < end);
            assertTrue(found);
            onView(withText("Nhóm học")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withHint("Tìm kênh")).check(doesNotExist());
        }
    }
    private void waitLoaded() {
        long end = System.currentTimeMillis() + 25000;
        do {
            try { onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            pause(150);
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Loading did not finish");
    }
    private void waitFor(String value) {
        long end = System.currentTimeMillis() + 25000;
        do {
            try { onView(withSubstring(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            pause(150);
        } while (System.currentTimeMillis() < end);
        capture("tv3-realtime-failure");
        onView(withSubstring(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
    private void pause(long milliseconds) { android.os.SystemClock.sleep(milliseconds); }
    private void capture(String file) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        pause(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), file + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (Exception error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }
}
