package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceTemplateIntegrationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    private String sourceName, copyName, base;
    private long sourceId;

    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession(); login("minh.nguyen@gmail.com");
        String suffix = String.valueOf(System.nanoTime() % 100000);
        sourceName = "Nguon mau " + suffix; copyName = "Ban sao " + suffix;
        sourceId = ((JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", sourceName))).getLong("id");
        base = "/spaces/" + sourceId;
        api.authenticated("POST", base + "/members", new JSONObject().put("username", "bao.tran"));
        JSONObject category = (JSONObject) api.authenticated("POST", base + "/categories", new JSONObject().put("name", "Đồ án"));
        JSONObject role = (JSONObject) api.authenticated("POST", base + "/roles", new JSONObject().put("name", "Đánh giá")
                .put("colorHex", "#15803D").put("permissions", new JSONObject().put("manageChannels", false)
                        .put("manageMembers", false).put("manageRoles", false)));
        api.authenticated("POST", base + "/channels", new JSONObject().put("name", "review").put("isPrivate", true)
                .put("categoryId", category.getLong("id")).put("rules", new JSONArray().put(new JSONObject()
                        .put("subjectType", "ROLE").put("subjectId", role.getLong("id")).put("access", "READ"))));
    }
    @After public void cleanup() {
        if (systemDialogs != null) systemDialogs.close();
        if (api != null) api.clearSession();
    }
    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
    }
    private JSONObject findSpace(String title) throws Exception {
        JSONArray spaces = (JSONArray) api.authenticated("GET", "/spaces", null);
        for (int i = 0; i < spaces.length(); i++) if (title.equals(spaces.getJSONObject(i).getString("name")))
            return (JSONObject) api.authenticated("GET", "/spaces/" + spaces.getJSONObject(i).getLong("id"), null);
        throw new AssertionError("Space missing: " + title);
    }
    private void chooseTemplate(String title) {
        onView(withText("+ Tạo UniSpace")).perform(scrollTo(), click());
        waitFor("Chọn mẫu UniSpace");
        onData(allOf(is(instanceOf(String.class)), containsString(title))).inRoot(isDialog()).perform(click());
        waitFor("Xem trước mẫu");
    }
    private void createFromPreview() {
        onView(withHint("Tên UniSpace mới")).perform(scrollTo(), replaceText(copyName), closeSoftKeyboard());
        onView(withText("Tạo từ mẫu")).perform(click());
        waitLoaded(); waitFor("UniSpace đã tham gia");
    }
    @Test public void previewsClassroomAndCreatesAllCategoriesChannelsRoles() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            chooseTemplate("Lớp học");
            onView(withSubstring("3 danh mục · 6 kênh · 6 vai trò")).check(matches(isDisplayed()));
            capture("tv3-template-preview");
            onView(withText("Giảng viên")).perform(scrollTo()).check(matches(isDisplayed()));
            createFromPreview();
            JSONObject created = findSpace(copyName);
            assertEquals(3, created.getJSONArray("categories").length());
            assertEquals(6, created.getJSONArray("channels").length());
            assertEquals(6, created.getJSONArray("roles").length());
            assertEquals(1, created.getJSONArray("members").length());
            onView(withContentDescription("Mở UniSpace " + copyName)).perform(scrollTo(), click());
            waitFor("Mở Cộng tác");
            onView(withSubstring("Thông tin lớp")).perform(scrollTo()).check(matches(isDisplayed()));
            capture("tv3-template-classroom");
        }
    }
    @Test public void ownerSavesReusesAndDeletesOwnTemplateWhileSourceStaysIntact() throws Exception {
        String savedName = "Mau " + sourceName;
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            onView(withContentDescription("Mở UniSpace " + sourceName)).perform(scrollTo(), click());
            waitFor("Mở Cộng tác");
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Lưu UniSpace thành mẫu")).perform(scrollTo(), click());
            onView(withHint("Tên mẫu")).perform(replaceText(savedName), closeSoftKeyboard());
            onView(withText("Lưu mẫu")).perform(click());
            waitLoaded();
            JSONArray templates = (JSONArray) api.authenticated("GET", "/spaces/templates", null);
            String key = null;
            for (int i = 0; i < templates.length(); i++) if (savedName.equals(templates.getJSONObject(i).getString("name")))
                key = templates.getJSONObject(i).getString("id");
            assertNotNull(key);
            onView(withContentDescription("Danh sách UniSpace")).perform(click());
            waitFor("UniSpace đã tham gia");
            chooseTemplate("Đã lưu · " + savedName);
            createFromPreview();
            JSONObject created = findSpace(copyName);
            assertEquals(1, created.getJSONArray("categories").length());
            assertEquals(2, created.getJSONArray("channels").length());
            assertEquals(4, created.getJSONArray("roles").length());
            assertEquals(1, created.getJSONArray("members").length());
            JSONObject source = (JSONObject) api.authenticated("GET", base, null);
            assertEquals(2, source.getJSONArray("members").length());
            assertNotEquals(sourceId, created.getLong("id"));
            chooseTemplate("Đã lưu · " + savedName);
            onView(withText("Xóa mẫu đã lưu")).perform(scrollTo(), click());
            onView(withText("Xác nhận")).perform(click());
            waitFor("Chọn mẫu UniSpace");
            onView(withText("Hủy")).perform(click());
            try {
                api.authenticated("GET", "/spaces/templates/" + key, null);
                fail("Deleted template must be unavailable");
            } catch (CollaborationApi.ApiException expected) { assertEquals(404, expected.status); }
            assertEquals(2, findSpace(copyName).getJSONArray("channels").length());
        }
    }
    @Test public void removedTemplateShowsErrorAndKeepsNewSpaceNameForRetry() throws Exception {
        JSONObject saved = (JSONObject) api.authenticated("POST", base + "/templates", new JSONObject().put("name", "Stale " + sourceName));
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            chooseTemplate("Đã lưu · Stale " + sourceName);
            onView(withHint("Tên UniSpace mới")).perform(replaceText(copyName), closeSoftKeyboard());
            api.authenticated("DELETE", "/spaces/templates/" + saved.getString("id"), null);
            onView(withText("Tạo từ mẫu")).perform(click());
            waitFor("không thuộc tài khoản");
            onView(withHint("Tên UniSpace mới")).perform(scrollTo()).check(matches(withText(copyName)));
            onView(withText("Hủy")).perform(click());
        }
    }
    @Test public void memberCannotSaveOwnerConfiguration() throws Exception {
        api.clearSession(); login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            onView(withContentDescription("Mở UniSpace " + sourceName)).perform(scrollTo(), click());
            waitFor("Mở Cộng tác");
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Rời UniSpace")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Lưu UniSpace thành mẫu")).check(doesNotExist());
            try {
                api.authenticated("POST", base + "/templates", new JSONObject().put("name", "Not allowed"));
                fail("Member must not save templates");
            } catch (CollaborationApi.ApiException expected) { assertEquals(403, expected.status); }
        }
    }
    @Test public void keepsBlankSpaceCreationAvailable() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            onView(withText("+ Tạo UniSpace")).perform(scrollTo(), click());
            waitFor("Chọn mẫu UniSpace");
            onData(allOf(is(instanceOf(String.class)), containsString("Không dùng mẫu"))).inRoot(isDialog()).perform(click());
            onView(withHint("Tên")).perform(replaceText(copyName), closeSoftKeyboard());
            onView(withText("Lưu")).perform(click());
            waitLoaded();
            JSONObject created = findSpace(copyName);
            assertEquals(1, created.getJSONArray("channels").length());
            assertEquals(0, created.getJSONArray("categories").length());
            assertEquals(3, created.getJSONArray("roles").length());
        }
    }
    private void waitLoaded() {
        long end = System.currentTimeMillis() + 25000;
        do {
            try { onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            android.os.SystemClock.sleep(150);
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Loading did not finish");
    }
    private void waitFor(String value) {
        long end = System.currentTimeMillis() + 25000;
        do {
            try { onView(withSubstring(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            android.os.SystemClock.sleep(150);
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Missing UI text " + value);
    }
    private void capture(String file) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        android.os.SystemClock.sleep(200);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), file + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } catch (Exception e) { throw new AssertionError(e); }
        finally { bitmap.recycle(); }
    }
}
