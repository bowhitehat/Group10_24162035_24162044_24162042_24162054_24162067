package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceRoleHierarchyIntegrationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    private long spaceId, workerId, baoId, haId;
    private String name;
    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession();
        login("minh.nguyen@gmail.com");
        name = "Thứ bậc " + System.nanoTime() % 100000;
        spaceId = ((JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", name))).getLong("id");
        for (String username : new String[]{"bao.tran", "ha.linh"})
            api.authenticated("POST", "/spaces/" + spaceId + "/members", new JSONObject().put("username", username));
        JSONArray members = detail().getJSONArray("members");
        for (int i = 0; i < members.length(); i++) {
            JSONObject m = members.getJSONObject(i);
            if ("bao.tran".equals(m.getString("username"))) baoId = m.getLong("userId");
            if ("ha.linh".equals(m.getString("username"))) haId = m.getLong("userId");
        }
        workerId = role("Thiết kế", new JSONObject(), "#FFFFFF").getLong("id");
    }
    @After public void cleanup() {
        if (systemDialogs != null) systemDialogs.close();
        if (api != null) api.clearSession();
    }
    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
    }
    private JSONObject detail() throws Exception { return (JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null); }
    private JSONObject role(String title, JSONObject permissions, String color) throws Exception {
        return (JSONObject) api.authenticated("POST", "/spaces/" + spaceId + "/roles",
                new JSONObject().put("name", title).put("permissions", permissions).put("colorHex", color));
    }
    private void assign(long userId, long roleId) throws Exception {
        api.authenticated("PATCH", "/spaces/" + spaceId + "/members/" + userId, new JSONObject().put("roleId", roleId));
    }
    private long lead() throws Exception {
        long id = role("Lãnh đạo", new JSONObject().put("manageRoles", true).put("manageMembers", true), "#7C3AED").getLong("id");
        api.authenticated("PATCH", "/spaces/" + spaceId + "/roles/order",
                new JSONObject().put("roleIds", new JSONArray().put(id).put(workerId)));
        return id;
    }
    private void open(String tab) {
        waitFor("UniSpace đã tham gia");
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác");
        onView(withContentDescription("Tab " + tab)).perform(click());
    }
    @Test public void ownerCreatesColoredRoleReordersAndChangesSystemColorWithoutChangingSystemRank() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open("Vai trò");
            onView(withText("+ Tạo vai trò")).perform(scrollTo(), click());
            onView(withHint("Tên vai trò")).perform(replaceText("Lãnh đạo"), closeSoftKeyboard());
            onView(withHint("Màu #RRGGBB")).perform(scrollTo(), replaceText("#7C3AED"), closeSoftKeyboard());
            onView(withText("Quản lý thành viên")).perform(scrollTo(), click());
            onView(withText("Đổi vai trò thành viên")).perform(scrollTo(), click());
            onView(withText("Lưu")).perform(click());
            waitFor("Sắp xếp thứ bậc vai trò");
            onView(withText("Sắp xếp thứ bậc vai trò")).perform(scrollTo(), click());
            onView(withContentDescription("Nâng vai trò Lãnh đạo")).perform(scrollTo(), click());
            onView(withText("Lưu thứ bậc")).perform(click());
            waitLoaded();
            JSONArray roles = detail().getJSONArray("roles");
            JSONObject first = roles.getJSONObject(2);
            assertEquals("Lãnh đạo", first.getString("name"));
            assertEquals(49, first.getInt("position"));
            assertEquals("#7C3AED", first.getString("colorHex"));
            assertTrue(first.getJSONObject("permissions").getBoolean("manageRoles"));
            onView(withText("Admin")).perform(scrollTo(), click());
            onView(withHint("Màu #RRGGBB")).perform(replaceText("#FFFFFF"), closeSoftKeyboard());
            onView(withText("Xem trước · Admin")).check((view, error) -> {
                if (error != null) throw error;
                assertEquals(Color.BLACK, ((TextView) view).getCurrentTextColor());
            });
            onView(withText("Lưu màu")).perform(click());
            waitLoaded();
            roles = detail().getJSONArray("roles");
            assertEquals(50, roles.getJSONObject(1).getInt("position"));
            assertEquals("#FFFFFF", roles.getJSONObject(1).getString("colorHex"));
            screen.recreate();
            waitFor("Sắp xếp thứ bậc vai trò");
            assertEquals("#7C3AED", detail().getJSONArray("roles").getJSONObject(2).getString("colorHex"));
            capture("tv3-role-colors-order");
        }
    }
    @Test public void managerCanChangeLowerMemberRoleButCannotAssignOwnOrHigherRole() throws Exception {
        long leadId = lead();
        assign(baoId, leadId); assign(haId, workerId);
        api.clearSession(); login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open("Thành viên");
            onView(withText("Hà Linh")).perform(scrollTo(), click());
            onView(withText("Đổi vai trò")).perform(click());
            onView(withText("Admin")).inRoot(isDialog()).check(doesNotExist());
            onView(withText("Lãnh đạo")).inRoot(isDialog()).check(doesNotExist());
            onView(withText("Member")).inRoot(isDialog()).perform(click());
            waitLoaded();
            JSONObject saved = detail();
            for (int i = 0; i < saved.getJSONArray("members").length(); i++) {
                JSONObject member = saved.getJSONArray("members").getJSONObject(i);
                if (member.getLong("userId") == haId) assertEquals("Member", member.getJSONObject("role").getString("name"));
            }
            capture("tv3-role-manager-lower");
        }
    }
    @Test public void peerMembersHaveNoManagementActionsAndBackendRejectsTheSameAttempt() throws Exception {
        long leadId = lead();
        assign(baoId, leadId); assign(haId, leadId);
        long defaultId = detail().getJSONArray("roles").getJSONObject(4).getLong("id");
        api.clearSession(); login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open("Thành viên");
            onView(withText("Hà Linh")).perform(scrollTo(), click());
            onView(withText("Đổi vai trò")).check(doesNotExist());
            onView(withText("Xóa khỏi UniSpace")).check(doesNotExist());
            try {
                api.authenticated("PATCH", "/spaces/" + spaceId + "/members/" + haId,
                        new JSONObject().put("roleId", defaultId));
                fail("Peer rank must be rejected");
            } catch (CollaborationApi.ApiException expected) { assertEquals(403, expected.status); }
        }
    }
    private void waitLoaded() {
        long end = System.currentTimeMillis() + 15000;
        do {
            try { onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Loading did not finish");
    }
    private void waitFor(String value) {
        long end = System.currentTimeMillis() + 15000;
        do {
            try {
                onView(withSubstring(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))); return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Missing UI text " + value);
    }
    private void capture(String file) {
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), file + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (Exception error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }
}
