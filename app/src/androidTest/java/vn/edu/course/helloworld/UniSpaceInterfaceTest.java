package vn.edu.course.helloworld;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.os.SystemClock;
import androidx.appcompat.app.AppCompatDelegate;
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
import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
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
    private EmulatorSystemDialogs systemDialogs;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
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
        if (systemDialogs != null) systemDialogs.close();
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
            onView(withHint("Tên kênh")).perform(replaceText("thiet-ke"), closeSoftKeyboard());
            onView(withHint("Mô tả")).perform(replaceText("Ý tưởng cho giao diện mới"), closeSoftKeyboard());
            onView(withText("Tạo")).perform(click());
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
            waitFor("+ Mời từ danh bạ", false);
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

    @Test public void channelDraftAndSuggestionsSurvivePhysicalRotationInDarkMode() throws Exception {
        api.authenticated("POST", "/spaces/" + spaceId + "/categories", new JSONObject().put("name", "Dự án"));
        int oldNight = AppCompatDelegate.getDefaultNightMode();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(
                () -> AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES));
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.newIntent(context, spaceId))) {
            waitFor("+ Tạo kênh", false);
            screen.onActivity(activity -> assertEquals(Configuration.UI_MODE_NIGHT_YES,
                    activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK));
            capture(screen, "tv3-channel-dark");
            onView(withHint("Tìm kênh")).perform(replaceText("chung"), closeSoftKeyboard());
            onView(withText("+ Tạo kênh")).perform(scrollTo(), click());
            onView(withHint("Tên kênh")).perform(replaceText("ke-hoach"), closeSoftKeyboard());
            onView(withHint("Mô tả")).perform(replaceText("Nội dung đang nhập"), closeSoftKeyboard());
            onView(withContentDescription("Danh mục kênh mới")).perform(scrollTo(), click());
            capture(screen, "tv3-channel-picker-dark");
            onData(is("Dự án")).inRoot(isPlatformPopup()).perform(click());
            onView(withText("Kênh riêng tư")).perform(scrollTo(), click());

            rotate(screen, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, Configuration.ORIENTATION_LANDSCAPE);
            onView(withHint("Tên kênh")).check(matches(withText("ke-hoach")));
            onView(withHint("Mô tả")).check(matches(withText("Nội dung đang nhập")));
            onView(withContentDescription("Danh mục kênh mới")).check(matches(withSpinnerText("Dự án")));
            onView(withText("Kênh riêng tư")).check(matches(isChecked()));
            capture(screen, "tv3-channel-draft-landscape");
            onView(withText("Tạo")).check(matches(isDisplayed())).perform(click());
            waitFor("Mở Cộng tác", false);
            waitFor("+ Tạo danh mục", false);
            onView(withHint("Tìm kênh")).check(matches(withText("chung")));
            org.json.JSONArray channels = ((JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null))
                    .getJSONArray("channels");
            JSONObject created = null;
            for (int i = 0; i < channels.length(); i++) {
                JSONObject channel = channels.getJSONObject(i);
                if ("ke-hoach".equals(channel.optString("name"))) created = channel;
            }
            assertNotNull(created);
            assertTrue(created.getBoolean("isPrivate"));
            assertTrue(created.getLong("categoryId") > 0);
            assertEquals("Nội dung đang nhập", created.getString("description"));

            onView(withText("+ Tạo danh mục")).check(matches(isDisplayed())).perform(click());
            onView(withText("Gợi ý tên danh mục")).perform(scrollTo(), click());
            rotate(screen, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, Configuration.ORIENTATION_PORTRAIT);
            onView(withText("Học tập")).perform(scrollTo()).check(matches(isDisplayed()));
            capture(screen, "tv3-category-suggestions-dark");
            onView(withText("Học tập")).perform(click());
            onView(withHint("Tên danh mục")).check(matches(withText("Học tập")));
            onView(withText("Hủy")).perform(click());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(
                    () -> AppCompatDelegate.setDefaultNightMode(oldNight));
        }
    }

    private void rotate(ActivityScenario<UniSpaceActivity> screen, int requested, int orientation) {
        screen.onActivity(activity -> activity.setRequestedOrientation(requested));
        java.util.concurrent.atomic.AtomicInteger actual = new java.util.concurrent.atomic.AtomicInteger();
        long end = SystemClock.uptimeMillis() + 12000;
        do {
            screen.onActivity(activity -> actual.set(activity.getResources().getConfiguration().orientation));
            if (actual.get() == orientation) return;
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < end);
        assertEquals(orientation, actual.get());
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
