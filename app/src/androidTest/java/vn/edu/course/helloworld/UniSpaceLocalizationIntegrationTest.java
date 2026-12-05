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
public class UniSpaceLocalizationIntegrationTest {
    private Context context;
    private ZoloApi api;
    private long spaceId;
    private String name;
    private String locale, theme;
    private String previousLocale, previousTheme;
    private android.content.res.Resources vi, translated;
    private EmulatorSystemDialogs systemDialogs;
    private void applyLocale(String tag) {
        // API 33+ must also work before any AppCompat Activity delegate exists in the test process.
        if (android.os.Build.VERSION.SDK_INT >= 33)
            context.getSystemService(android.app.LocaleManager.class)
                    .setApplicationLocales(android.os.LocaleList.forLanguageTags(tag));
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(tag));
    }
    private android.content.res.Resources cachedTranslation;
    private final java.util.Map<String,String> exactTranslations = new java.util.HashMap<>();
    private final java.util.List<String[]> translationPrefixes = new java.util.ArrayList<>();
    private String tr(String value) {
        if (cachedTranslation != translated) {
            exactTranslations.clear(); translationPrefixes.clear();
            for (java.lang.reflect.Field field : R.string.class.getFields()) {
                if (!field.getName().startsWith("us_ui_") && !field.getName().startsWith("us_template_")) continue;
                try {
                    String original = vi.getString(field.getInt(null)), target = translated.getString(field.getInt(null));
                    exactTranslations.putIfAbsent(original,target);
                    if (!original.contains("%") && !original.trim().isEmpty())
                        translationPrefixes.add(new String[]{original,target});
                } catch (Exception invalid) { throw new AssertionError(invalid); }
            }
            translationPrefixes.sort((a,b) -> Integer.compare(b[0].length(),a[0].length()));
            cachedTranslation = translated;
        }
        if (exactTranslations.containsKey(value)) return exactTranslations.get(value);
        for (String[] pair : translationPrefixes)
            if (value.startsWith(pair[0])) return pair[1] + tr(value.substring(pair[0].length()));
        return value; // Member names and authored content are not translated.
    }


    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        systemDialogs = new EmulatorSystemDialogs();
        locale = InstrumentationRegistry.getArguments().getString("testLocale", "en");
        theme = InstrumentationRegistry.getArguments().getString("testTheme", "light");
        previousLocale = SettingsPreferences.getString(context, SettingsPreferences.LANGUAGE, "vi");
        previousTheme = SettingsPreferences.getString(context, SettingsPreferences.THEME_MODE, "system");
        SettingsPreferences.putString(context, SettingsPreferences.LANGUAGE, locale);
        SettingsPreferences.putString(context, SettingsPreferences.THEME_MODE, theme);
        android.content.res.Configuration configuration = new android.content.res.Configuration(context.getResources().getConfiguration());
        configuration.setLocale(java.util.Locale.forLanguageTag("vi"));
        vi = context.createConfigurationContext(configuration).getResources();
        configuration.setLocale(java.util.Locale.forLanguageTag(locale));
        translated = context.createConfigurationContext(configuration).getResources();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            applyLocale(locale);
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode("dark".equals(theme)
                    ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES : androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO);
        });
        api = ZoloApi.get(context);
        api.clearSession();
        login("minh.nguyen@gmail.com");
        name = "Design Studio " + java.util.UUID.randomUUID().toString().substring(0, 8);
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", name).put("description", "Thiết kế, học tập và kết nối cùng nhóm."));
        spaceId = space.getLong("id");
        api.authenticated("POST", "/spaces/" + spaceId + "/members", new JSONObject().put("username", "bao.tran"));
    }

    @After public void cleanSession() {
        if (api != null) api.clearSession();
        if (systemDialogs != null) systemDialogs.close();
        if (context != null && previousLocale != null) {
            SettingsPreferences.putString(context, SettingsPreferences.LANGUAGE, previousLocale);
            SettingsPreferences.putString(context, SettingsPreferences.THEME_MODE, previousTheme);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                applyLocale(previousLocale);
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode("dark".equals(previousTheme)
                        ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES : "light".equals(previousTheme)
                        ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO : androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            });
        }
    }

    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
        assertTrue(api.hasSession());
    }

    private void open() {
        waitFor(tr("UniSpace đã tham gia"), true);
        onView(withContentDescription(tr("Mở UniSpace ") + name)).perform(scrollTo(),click());
        waitFor(tr("Mở Cộng tác"), false);
    }

    @Test public void tabsRailDialogsAndRotationKeepWorking() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withId(R.id.spaceProfileName)).check(matches(withText(tr("Minh Nguyễn"))));
            capture(screen, "tv3-channels");
            onView(withText(tr("+ Tạo kênh"))).perform(scrollTo(), click());
            onView(withHint(tr("Tên kênh"))).perform(replaceText("thiet-ke"), closeSoftKeyboard());
            onView(withHint(tr("Mô tả"))).perform(replaceText("Ý tưởng cho giao diện mới"), closeSoftKeyboard());
            onView(withText(tr("Tạo"))).perform(click());
            waitFor(tr("thiet-ke"), false);
            onView(withText(tr("thiet-ke"))).perform(scrollTo(), click());
            onView(withText(tr("Quản lý"))).perform(click());
            onView(withText(tr("Lưu trữ kênh"))).perform(click());
            onView(withText(tr("Xác nhận"))).perform(click());
            waitFor(tr("Kênh đã lưu trữ (1)"), false);
            onView(withText(tr("Kênh đã lưu trữ (1)"))).perform(scrollTo(), click());
            onView(withText(tr("# thiet-ke"))).perform(click());
            onView(withText(tr("Khôi phục"))).perform(click());
            waitFor(tr("thiet-ke"), false);

            onView(withContentDescription(tr("Tab Thành viên"))).perform(click());
            waitFor(tr("+ Mời từ danh bạ"), false);
            onView(withText(tr("Bảo Trân"))).perform(scrollTo()).check(matches(isDisplayed()));
            capture(screen, "tv3-members");
            onView(withContentDescription(tr("Tab Vai trò"))).perform(click());
            waitFor(tr("+ Tạo vai trò"), false);
            onView(withText(tr("+ Tạo vai trò"))).perform(scrollTo(), click());
            onView(withHint(tr("Tên vai trò"))).perform(replaceText("Designer"), closeSoftKeyboard());
            capture(screen, "tv3-role-dialog");
            onView(withText(tr("Lưu"))).perform(click());
            waitFor(tr("Designer"), false);
            screen.recreate();
            waitFor(tr("Designer"), false);
            capture(screen, "tv3-roles");

            onView(withContentDescription(tr("Tab Quản trị"))).perform(click());
            waitFor(tr("Nhật ký quản trị"), false);
            onView(withText(tr("Chuyển quyền Owner"))).perform(scrollTo(), click());
            onView(withText(tr("Bảo Trân (@bao.tran)"))).perform(click());
            onView(withText(tr("Hủy"))).perform(click());
            JSONObject current = (JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null);
            assertTrue(current.getJSONObject("access").getBoolean("isOwner"));
            onView(withText(tr("Nhật ký quản trị"))).perform(scrollTo(), click());
            waitFor(tr("Về UniSpace"), false);
            capture(screen, "tv3-audit");
            pressBackUnconditionally();
            waitFor(tr("Chuyển quyền Owner"), false);
            onView(withContentDescription(tr("Danh sách UniSpace"))).perform(click());
            waitFor(tr("UniSpace đã tham gia"), true);
            capture(screen, "tv3-spaces");
        }
    }

    @Test public void memberSeesOnlyPermittedActionsAndCanOpenChat() throws Exception {
        api.clearSession();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withText(tr("+ Tạo kênh"))).check(doesNotExist());
            onView(withText(tr("chung"))).perform(scrollTo(), click());
            onView(withText(tr("Quản lý"))).check(doesNotExist());
            onView(withText(tr("Mở trò chuyện"))).perform(click());
            onView(withId(R.id.chatInput)).check(matches(isDisplayed()));
            pressBackUnconditionally();
            waitFor(tr("Mở Cộng tác"), false);
            onView(withContentDescription(tr("Tab Thành viên"))).perform(click());
            onView(withText(tr("+ Thêm thành viên"))).check(doesNotExist());
            onView(withContentDescription(tr("Tab Vai trò"))).perform(click());
            onView(withText(tr("+ Tạo vai trò"))).check(doesNotExist());
            onView(withContentDescription(tr("Tab Quản trị"))).perform(click());
            onView(withText(tr("Nhật ký quản trị"))).check(doesNotExist());
            onView(withText(tr("Chuyển quyền Owner"))).check(doesNotExist());
            onView(withText(tr("Rời UniSpace"))).check(matches(isDisplayed()));
            capture(screen, "tv3-member-settings");
        }
    }

    @Test public void chatEntryOpensRequestedSpaceAndKeepsItsRoleTabAfterRotation() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.newIntent(context, spaceId))) {
            waitFor(tr("Mở Cộng tác"),false);
            onView(withId(R.id.spaceTitle)).check(matches(withText(name)));
            onView(withContentDescription(tr("Tab Vai trò"))).perform(click());
            waitFor(tr("+ Tạo vai trò"),false);
            screen.recreate();
            waitFor(tr("+ Tạo vai trò"),false);
            onView(withId(R.id.spaceTitle)).check(matches(withText(name)));
        }
    }

    @Test public void languageSwitchPreservesSelectedTabSearchAndAuthoredNames() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withContentDescription(tr("Tab Thành viên"))).perform(click());
            onView(withHint(tr("Tìm thành viên hoặc @username"))).perform(scrollTo(), replaceText("bao.tran"), closeSoftKeyboard());
            String next = locale.equals("en") ? "vi" : "en";
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    applyLocale(next));
            android.content.res.Configuration config = new android.content.res.Configuration(context.getResources().getConfiguration());
            config.setLocale(java.util.Locale.forLanguageTag(next));
            translated = context.createConfigurationContext(config).getResources();
            waitForHint(tr("Tìm thành viên hoặc @username"));
            onView(withHint(tr("Tìm thành viên hoặc @username"))).perform(scrollTo()).check(matches(withText("bao.tran")));
            onView(withText("Bảo Trân")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withId(R.id.spaceTitle)).check(matches(withText(name)));
            screen.recreate();
            waitForHint(tr("Tìm thành viên hoặc @username"));
            onView(withHint(tr("Tìm thành viên hoặc @username"))).check(matches(withText("bao.tran")));
        }
    }

    @Test public void actualThemeHasReadableTextAndUnknownErrorsStayLocalized() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withText(tr("+ Tạo danh mục"))).perform(scrollTo(),click());
            onView(withText(tr("Hủy"))).perform(click());
            waitFor(tr("Mở Cộng tác"),false);
            screen.onActivity(activity -> {
                assertEquals(locale, activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                boolean dark = (activity.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
                assertEquals(theme.equals("dark"), dark);
                androidx.core.view.WindowInsetsControllerCompat bars = androidx.core.view.WindowCompat.getInsetsController(
                        activity.getWindow(), activity.getWindow().getDecorView());
                assertEquals(!dark, bars.isAppearanceLightStatusBars());
                assertEquals(!dark, bars.isAppearanceLightNavigationBars());
                int[] backgrounds = {R.color.us_background,R.color.us_panel,R.color.us_surface,R.color.us_raised};
                for (int background : backgrounds) for (int foreground : new int[]{R.color.us_text,R.color.us_muted})
                    assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(activity.getColor(foreground),activity.getColor(background)) >= 4.5);
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(activity.getColor(R.color.us_on_accent),activity.getColor(R.color.us_accent)) >= 4.5);
                assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(activity.getColor(R.color.us_danger),activity.getColor(R.color.us_danger_surface)) >= 4.5);
                assertEquals(activity.getString(R.string.us_error_generic), UniSpaceText.error(activity,"FUTURE_SERVER_CODE"));
                assertEquals(activity.getString(R.string.us_error_invite_expired), UniSpaceText.error(activity,"INVITE_EXPIRED"));
            });
            capture(screen, "tv3-localized-contrast");
        }
    }

    @Test public void templatesInvitesApplicationsCategoriesAndValidationAreLocalized() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withText(tr("+ Tạo danh mục"))).perform(scrollTo(),click());
            onView(withHint(tr("Tên danh mục"))).perform(replaceText("Danh mục của tôi"),closeSoftKeyboard());
            onView(withText(tr("Tạo"))).perform(click());
            waitFor("Danh mục của tôi",true);
            onView(withText(tr("+ Tạo kênh"))).perform(scrollTo(),click());
            onView(withText(tr("Tạo"))).perform(click());
            onView(withText(tr("Dữ liệu chưa hợp lệ."))).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText(tr("Hủy"))).perform(click());
            onView(withContentDescription(tr("Tab Thành viên"))).perform(click());
            onView(withText(tr("+ Mời từ danh bạ"))).perform(scrollTo(),click());
            waitFor(tr("Mời từ danh bạ"),false);
            capture(screen,"tv3-localized-contacts");
            onView(withText(tr("Đóng"))).perform(click());
            onView(withText(tr("Link và QR mời"))).perform(scrollTo(),click());
            onView(withText(tr("+ Tạo lời mời"))).perform(click());
            onView(withText(tr("Tạo lời mời"))).check(matches(isDisplayed()));
            onView(withText(tr("Hủy"))).perform(click());
            onView(withContentDescription(tr("Tab Quản trị"))).perform(click());
            onView(withText(tr("Điều kiện tham gia"))).perform(scrollTo(),click());
            waitFor(tr("Lưu điều kiện"),false);
            capture(screen,"tv3-localized-policy");
            onView(withText(tr("Hủy"))).perform(click());
            onView(withContentDescription(tr("Danh sách UniSpace"))).perform(click());
            waitFor(tr("UniSpace đã tham gia"),true);
            onView(withText(tr("+ Tạo UniSpace"))).perform(scrollTo(),click());
            waitFor(tr("Chọn mẫu UniSpace"),false);
            onView(withText(startsWith(tr("Lớp học")))).perform(click());
            waitFor(tr("Xem trước mẫu"),false);
            onView(withHint(tr("Tên UniSpace mới"))).check(matches(isDisplayed()));
            capture(screen,"tv3-localized-template");
            onView(withText(tr("Hủy"))).perform(click());
        }
    }

    private void capture(ActivityScenario<UniSpaceActivity> screen, String file) {
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), file + "-" + locale + "-" + theme + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (Exception error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }

    private void waitForHint(String value) {
        long end = System.currentTimeMillis() + 20000;
        do {
            try { onView(withHint(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            android.os.SystemClock.sleep(150);
        } while (System.currentTimeMillis() < end);
        onView(withHint(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }

    private void waitFor(String value, boolean partial) {
        long end = System.currentTimeMillis() + 12000;
        do {
            try {
                onView(partial ? withSubstring(value) : withText(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
                java.util.concurrent.atomic.AtomicBoolean loading = new java.util.concurrent.atomic.AtomicBoolean();
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    for (android.app.Activity activity : androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)) {
                        android.view.View progress = activity.findViewById(R.id.spaceProgress);
                        if (progress != null && progress.getVisibility() == android.view.View.VISIBLE) loading.set(true);
                    }
                });
                if (loading.get()) throw new AssertionError("API request still running");
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) { }
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        onView(partial ? withSubstring(value) : withText(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
}
