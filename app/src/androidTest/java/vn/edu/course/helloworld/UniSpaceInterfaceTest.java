package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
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
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/** Real API and UI checks. Opt in against the disposable MySQL Android fixture only. */
@RunWith(AndroidJUnit4.class)
public class UniSpaceInterfaceTest {
    private Context context;
    private ZoloApi api;
    private long spaceId;
    private String name;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession();
        login("minh.nguyen@gmail.com");
        name = "Design Studio " + (System.nanoTime() % 10000);
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", name).put("description", "Thiết kế, học tập và kết nối cùng nhóm."));
        spaceId = space.getLong("id");
        api.authenticated("POST", "/spaces/" + spaceId + "/members", new JSONObject().put("username", "bao.tran"));
    }

    @After public void cleanSession() {
        if (api != null) api.clearSession();
    }

    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
        assertTrue(api.hasSession());
    }

    private void open() {
        waitFor("UniSpace đã tham gia", true);
        onView(withContentDescription("Mở UniSpace " + name)).perform(click());
        waitFor("Mở Cộng tác", false);
    }

    @Test public void tabsRailDialogsAndRotationKeepWorking() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withId(R.id.spaceProfileName)).check(matches(withText("Minh Nguyễn")));
            capture(screen, "tv3-channels");
            onView(withText("+ Tạo kênh")).perform(scrollTo(), click());
            onView(withHint("Tên")).perform(replaceText("thiet-ke"), closeSoftKeyboard());
            onView(withHint("Mô tả (tùy chọn)")).perform(replaceText("Ý tưởng cho giao diện mới"), closeSoftKeyboard());
            onView(withText("Lưu")).perform(click());
            waitFor("thiet-ke", false);
            onView(withText("thiet-ke")).perform(scrollTo(), click());
            onView(withText("Quản lý")).perform(click());
            onView(withText("Lưu trữ kênh")).perform(click());
            onView(withText("Xác nhận")).perform(click());
            waitFor("Kênh đã lưu trữ (1)", false);
            onView(withText("Kênh đã lưu trữ (1)")).perform(scrollTo(), click());
            onView(withText("# thiet-ke")).perform(click());
            onView(withText("Khôi phục")).perform(click());
            waitFor("thiet-ke", false);

            onView(withContentDescription("Tab Thành viên")).perform(click());
            waitFor("+ Thêm thành viên", false);
            onView(withText("Bảo Trân")).perform(scrollTo()).check(matches(isDisplayed()));
            capture(screen, "tv3-members");
            onView(withContentDescription("Tab Vai trò")).perform(click());
            waitFor("+ Tạo vai trò", false);
            onView(withText("+ Tạo vai trò")).perform(scrollTo(), click());
            onView(withHint("Tên vai trò")).perform(replaceText("Designer"), closeSoftKeyboard());
            capture(screen, "tv3-role-dialog");
            onView(withText("Lưu")).perform(click());
            waitFor("Designer", false);
            screen.recreate();
            waitFor("Designer", false);
            capture(screen, "tv3-roles");

            onView(withContentDescription("Tab Quản trị")).perform(click());
            waitFor("Nhật ký quản trị", false);
            onView(withText("Chuyển quyền Owner")).perform(scrollTo(), click());
            onView(withText("Bảo Trân (@bao.tran)")).perform(click());
            onView(withText("Hủy")).perform(click());
            JSONObject current = (JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null);
            assertTrue(current.getJSONObject("access").getBoolean("isOwner"));
            onView(withText("Nhật ký quản trị")).perform(scrollTo(), click());
            waitFor("Về UniSpace", false);
            capture(screen, "tv3-audit");
            pressBackUnconditionally();
            waitFor("Chuyển quyền Owner", false);
            onView(withContentDescription("Danh sách UniSpace")).perform(click());
            waitFor("UniSpace đã tham gia", true);
            capture(screen, "tv3-spaces");
        }
    }

    @Test public void memberSeesOnlyPermittedActionsAndCanOpenChat() throws Exception {
        api.clearSession();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withText("+ Tạo kênh")).check(doesNotExist());
            onView(withText("chung")).perform(scrollTo(), click());
            onView(withText("Quản lý")).check(doesNotExist());
            onView(withText("Mở trò chuyện")).perform(click());
            onView(withId(R.id.chatInput)).check(matches(isDisplayed()));
            pressBackUnconditionally();
            waitFor("Mở Cộng tác", false);
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withText("+ Thêm thành viên")).check(doesNotExist());
            onView(withContentDescription("Tab Vai trò")).perform(click());
            onView(withText("+ Tạo vai trò")).check(doesNotExist());
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Nhật ký quản trị")).check(doesNotExist());
            onView(withText("Chuyển quyền Owner")).check(doesNotExist());
            onView(withText("Rời UniSpace")).check(matches(isDisplayed()));
            capture(screen, "tv3-member-settings");
        }
    }

    private void capture(ActivityScenario<UniSpaceActivity> screen, String file) {
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), file + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (Exception error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }

    private void waitFor(String value, boolean partial) {
        long end = System.currentTimeMillis() + 12000;
        do {
            try {
                onView(partial ? withSubstring(value) : withText(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) { }
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        onView(partial ? withSubstring(value) : withText(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
}
