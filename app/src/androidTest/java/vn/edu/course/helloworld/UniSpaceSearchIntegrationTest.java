package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.EditText;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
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
import static androidx.test.espresso.Espresso.pressBackUnconditionally;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/** Opt in with tv3Integration=true against the disposable MySQL fixture only. */
@RunWith(AndroidJUnit4.class)
public class UniSpaceSearchIntegrationTest {
    private Context context;
    private ZoloApi api;
    private long spaceId;
    private long customRoleId;
    private long defaultRoleId;
    private long conversationId;
    private String name;
    private String otherName;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession();
        login("minh.nguyen@gmail.com");
        name = "Dự án Thiết kế " + (System.nanoTime() % 100000);
        otherName = "Lập trình " + (System.nanoTime() % 100000);
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", name).put("description", "Nhóm Đồ án"));
        spaceId = space.getLong("id");
        api.authenticated("POST", "/spaces", new JSONObject().put("name", otherName).put("description", "Tài liệu khác"));
        String base = "/spaces/" + spaceId;
        api.authenticated("POST", base + "/members", new JSONObject().put("username", "bao.tran"));
        api.authenticated("POST", base + "/members", new JSONObject().put("username", "ha.linh"));
        JSONObject role = (JSONObject) api.authenticated("POST", base + "/roles",
                new JSONObject().put("name", "Thiết kế").put("permissions", new JSONObject()));
        customRoleId = role.getLong("id");
        JSONObject detail = (JSONObject) api.authenticated("GET", base, null);
        JSONArray roles = detail.getJSONArray("roles");
        for (int i = 0; i < roles.length(); i++) {
            JSONObject candidate = roles.getJSONObject(i);
            if (candidate.optBoolean("isDefault")) defaultRoleId = candidate.getLong("id");
        }
        assertTrue(defaultRoleId > 0);
        JSONArray members = detail.getJSONArray("members");
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.getJSONObject(i);
            if ("ha.linh".equals(member.getString("username")))
                api.authenticated("PATCH", base + "/members/" + member.getLong("userId"),
                        new JSONObject().put("roleId", customRoleId));
        }
        JSONObject channel = (JSONObject) api.authenticated("POST", base + "/channels",
                new JSONObject().put("name", "Thiết kế").put("description", "Bản vẽ ĐỒ ÁN"));
        conversationId = channel.getLong("conversationId");
        api.authenticated("POST", base + "/channels",
                new JSONObject().put("name", "Lập trình").put("description", "API nhóm"));
    }

    @After public void cleanSession() { if (api != null) api.clearSession(); }

    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
        assertTrue(api.hasSession());
    }

    private void open() {
        waitFor("UniSpace đã tham gia", true);
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác", false);
    }

    private void query(String hint, String text) {
        onView(withHint(hint)).perform(scrollTo(), replaceText(text), closeSoftKeyboard());
    }

    private void role(String value) {
        onView(withContentDescription("Lọc thành viên theo vai trò")).perform(scrollTo(), click());
        androidx.test.espresso.Espresso.onData(is((Object)value)).inRoot(isDialog()).perform(click());
    }

    @Test public void spaceAndChannelSearchPreserveFocusRotationAndChatId() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia", true);
            query("Tìm UniSpace", "DO AN");
            onView(withText(otherName)).check(doesNotExist());
            onView(withText(name)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            screen.recreate();
            waitFor("UniSpace đã tham gia", true);
            onView(withHint("Tìm UniSpace")).check(matches(withText("DO AN")));
            query("Tìm UniSpace", "khongco-xyz");
            onView(withText("Không tìm thấy UniSpace")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withContentDescription("Xóa tìm unispace")).perform(scrollTo(), click());
            onView(withText(otherName)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            query("Tìm UniSpace", "du an");
            onView(withText(name)).perform(scrollTo(), click());
            waitFor("Mở Cộng tác", false);
            query("Tìm kênh", "DO AN");
            onView(withText("Kênh trò chuyện · 1/3")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withText("Lập trình")).check(doesNotExist());
            query("Tìm kênh", "khongco-xyz");
            onView(withText("Không tìm thấy kênh")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withText("+ Tạo kênh")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            query("Tìm kênh", "thiet");
            onView(withHint("Tìm kênh")).perform(new ViewAction() {
                @Override public org.hamcrest.Matcher<View> getConstraints() { return isAssignableFrom(EditText.class); }
                @Override public String getDescription() { return "commit characters through the existing search input connection"; }
                @Override public void perform(UiController ui, View view) {
                    EditText input = (EditText) view;
                    input.requestFocus();
                    input.setSelection(input.length());
                    InputConnection connection = input.onCreateInputConnection(new EditorInfo());
                    assertNotNull(connection);
                    for (char letter : " ke".toCharArray()) {
                        assertTrue(connection.commitText(String.valueOf(letter), 1));
                        assertTrue(input.hasFocus());
                        assertEquals(input.length(), input.getSelectionStart());
                    }
                    connection.closeConnection();
                    ui.loopMainThreadUntilIdle();
                }
            }, closeSoftKeyboard());
            onView(withHint("Tìm kênh")).check(matches(allOf(withText("thiet ke"), hasFocus())));
            capture("tv3-search-channels");
            onView(withText("Thiết kế")).perform(scrollTo(), click());
            onView(withSubstring("ID hội thoại: " + conversationId)).check(matches(isDisplayed()));
            onView(withText("Mở trò chuyện")).perform(click());
            onView(withId(R.id.chatInput)).check(matches(isDisplayed()));
            java.util.concurrent.atomic.AtomicLong openedId=new java.util.concurrent.atomic.AtomicLong(-1);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                for(android.app.Activity activity:androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED))
                    if(activity instanceof ChatActivity) openedId.set(activity.getIntent().getLongExtra("zolo.chat.conv_id",-1));
            });
            assertEquals(conversationId,openedId.get());
            pressBackUnconditionally();
            waitFor("Mở Cộng tác", false);
            onView(withHint("Tìm kênh")).check(matches(withText("thiet ke")));
            onView(withContentDescription("Danh sách UniSpace")).perform(click());
            waitFor("UniSpace đã tham gia", true);
            onView(withHint("Tìm UniSpace")).check(matches(withText("du an")));
        }
    }

    @Test public void memberSearchCombinesWithCustomRoleAndSurvivesRefreshAndRecreation() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withContentDescription("Tab Thành viên")).perform(click());
            query("Tìm thành viên hoặc @username", "bao");
            onView(withText("Mọi người · 1/3")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            role("Thiết kế");
            onView(withText("Không tìm thấy thành viên")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            role("Tất cả vai trò");
            onView(withText("Bảo Trân")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            role("Member");
            onView(withContentDescription("Xóa tìm thành viên hoặc @username")).perform(scrollTo(), click());
            onView(withText("Mọi người · 1/3")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            role("Thiết kế");
            query("Tìm thành viên hoặc @username", "@ha.linh");
            capture("tv3-search-members");
            onView(withText("Hà Linh")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            screen.recreate();
            waitFor("Mọi người · 1/3", false);
            onView(withHint("Tìm thành viên hoặc @username")).check(matches(withText("@ha.linh")));
            onView(withText("Vai trò: Thiết kế")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withId(R.id.spaceRefresh)).perform(click());
            waitLoaded();
            waitFor("Mọi người · 1/3", false);
            onView(withContentDescription("Tab Kênh")).perform(click());
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withHint("Tìm thành viên hoặc @username")).check(matches(withText("@ha.linh")));
            // Deleting the selected role moves members to Member; refresh resets the stale role ID.
            api.authenticated("DELETE", "/spaces/" + spaceId + "/roles/" + customRoleId,
                    new JSONObject().put("replacementRoleId", defaultRoleId));
            onView(withId(R.id.spaceRefresh)).perform(click());
            waitFor("Vai trò: Tất cả", false);
            onView(withText("Hà Linh")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
        }
    }

    @Test public void ordinaryMemberCanSearchWithoutGainingManagementActions() throws Exception {
        api.clearSession();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            query("Tìm kênh", "# THIET KE");
            onView(withText("Thiết kế")).perform(scrollTo(), click());
            onView(withText("Quản lý")).check(doesNotExist());
            onView(withText("Đóng")).perform(click());
            onView(withContentDescription("Tab Thành viên")).perform(click());
            role("Owner");
            query("Tìm thành viên hoặc @username", "MINH NGUYEN");
            onView(withText("Mọi người · 1/3")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withText("+ Thêm thành viên")).check(doesNotExist());
            onView(withText("Link và QR mời")).check(doesNotExist());
            onView(withText("Minh Nguyễn")).perform(scrollTo(), click());
            onView(withText("Đổi vai trò")).check(doesNotExist());
            onView(withText("Xóa thành viên")).check(doesNotExist());
            onView(withContentDescription("Danh sách UniSpace")).perform(click());
            waitFor("UniSpace đã tham gia", true);
            query("Tìm UniSpace", "lap trinh");
            onView(withText("Không tìm thấy UniSpace")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            // A space the current account hasn't joined never enters its searchable list.
            onView(withText(otherName)).check(doesNotExist());
        }
    }

    private void capture(String file) {
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), file + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (Exception error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }

    private void waitLoaded() {
        long end = System.currentTimeMillis() + 12000;
        do {
            try {
                onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE)));
                return;
            } catch (AssertionError ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE)));
    }

    private void waitFor(String value, boolean partial) {
        long end = System.currentTimeMillis() + 12000;
        do {
            try {
                onView(partial ? withSubstring(value) : withText(value))
                        .check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) { }
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        onView(partial ? withSubstring(value) : withText(value))
                .check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
}
