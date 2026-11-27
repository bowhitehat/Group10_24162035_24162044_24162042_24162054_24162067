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
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceCategoryIntegrationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    private long spaceId, studyId, projectId, playId, originalConversationId, exerciseId;
    private String name, base;
    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession(); login("minh.nguyen@gmail.com");
        name = "Danh mục " + System.nanoTime() % 100000;
        spaceId = ((JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", name))).getLong("id");
        base = "/spaces/" + spaceId;
        // Reset only this disposable Space's local view preferences; exercise persistence inside each test.
        android.content.SharedPreferences preferences = context.getSharedPreferences("unispace_category_collapsed", Context.MODE_PRIVATE);
        android.content.SharedPreferences.Editor reset = preferences.edit();
        for (String key : preferences.getAll().keySet()) {
            String[] parts = key.split(":");
            if (parts.length == 3 && parts[1].equals(String.valueOf(spaceId))) reset.remove(key);
        }
        reset.commit();
        api.authenticated("POST", base + "/members", new JSONObject().put("username", "bao.tran"));
        String[] names = {"Học tập", "Dự án", "Giải trí", "Tài liệu", "Hỏi đáp", "Thông báo", "Hoạt động", "Khác"};
        long[] ids = new long[names.length];
        for (int i = 0; i < names.length; i++) ids[i] = ((JSONObject)api.authenticated("POST", base + "/categories",
                new JSONObject().put("name", names[i]))).getLong("id");
        studyId = ids[0]; projectId = ids[1]; playId = ids[2];
        JSONObject exercise = createChannel("bai-tap", studyId, false);
        exerciseId = exercise.getLong("id"); originalConversationId = exercise.getLong("conversationId");
        createChannel("on-tap", studyId, false);
        createChannel("du-an", projectId, false);
        createChannel("quan-tri", ids[5], true);
    }
    @After public void cleanup() {
        if (systemDialogs != null) systemDialogs.close();
        if (api != null) api.clearSession();
    }
    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
    }
    private JSONObject createChannel(String title, long categoryId, boolean privateChannel) throws Exception {
        return (JSONObject)api.authenticated("POST", base + "/channels",
                new JSONObject().put("name", title).put("categoryId", categoryId).put("isPrivate", privateChannel));
    }
    private JSONObject detail() throws Exception { return (JSONObject)api.authenticated("GET", base, null); }
    private JSONObject channel(long id) throws Exception {
        JSONArray channels = detail().getJSONArray("channels");
        for (int i = 0; i < channels.length(); i++) if (channels.getJSONObject(i).getLong("id") == id) return channels.getJSONObject(i);
        throw new AssertionError("Channel not found");
    }
    private JSONObject category(String title) throws Exception {
        JSONArray categories = detail().getJSONArray("categories");
        for (int i = 0; i < categories.length(); i++) if (title.equals(categories.getJSONObject(i).getString("name"))) return categories.getJSONObject(i);
        throw new AssertionError("Category not found: " + title);
    }
    private void openSpace() {
        waitFor("UniSpace đã tham gia");
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác");
    }
    private void manage(String title) {
        onView(withContentDescription("Quản lý danh mục " + title)).perform(scrollTo(), click());
    }
    private void choose(String description, String value) {
        onView(withContentDescription(description)).perform(scrollTo(), click());
        onData(allOf(is(instanceOf(String.class)), is(value))).inRoot(isPlatformPopup()).perform(click());
    }
    @Test public void ownerCreatesRenamesAndReordersManyCategories() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("+ Tạo danh mục")).perform(scrollTo(), click());
            onView(withHint("Tên danh mục")).perform(replaceText("Kiểm thử"), closeSoftKeyboard());
            onView(withText("Tạo")).perform(click());
            waitLoaded();
            assertEquals(9, detail().getJSONArray("categories").length());
            manage("Kiểm thử");
            onData(allOf(is(instanceOf(String.class)), is("Đổi tên danh mục"))).inRoot(isDialog()).perform(click());
            onView(withHint("Tên danh mục")).perform(replaceText("Tổng kết"), closeSoftKeyboard());
            onView(withText("Lưu")).perform(click());
            waitLoaded();
            long renamed = category("Tổng kết").getLong("id");
            onView(withText("Sắp xếp danh mục")).perform(scrollTo(), click());
            onView(withContentDescription("Nâng danh mục Tổng kết")).perform(scrollTo(), click());
            onView(withText("Lưu thứ tự")).perform(click());
            waitLoaded();
            JSONArray categories = detail().getJSONArray("categories");
            assertEquals(renamed, categories.getJSONObject(7).getLong("id"));
            screen.recreate();
            waitFor("Mở Cộng tác");
            assertEquals(renamed, detail().getJSONArray("categories").getJSONObject(7).getLong("id"));
            onView(withContentDescription("Thu gọn danh mục Tổng kết")).perform(scrollTo());
            capture("tv3-many-categories");
        }
    }
    @Test public void collapsePersistsAcrossRecreationAndSearchFindsHiddenCollapsedChannels() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Thu gọn danh mục Học tập")).perform(scrollTo(), click());
            onView(withText("bai-tap")).check(doesNotExist());
            onView(withHint("Tìm kênh")).perform(scrollTo(), replaceText("BAI TAP"), closeSoftKeyboard());
            onView(withText("bai-tap")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withContentDescription("Thu gọn danh mục Học tập")).check(matches(not(isEnabled())));
            onView(withHint("Tìm kênh")).perform(scrollTo(), replaceText(""), closeSoftKeyboard());
            onView(withText("bai-tap")).check(doesNotExist());
            screen.recreate();
            waitFor("Mở Cộng tác");
            onView(withContentDescription("Mở rộng danh mục Học tập")).perform(scrollTo());
            onView(withText("bai-tap")).check(doesNotExist());
            capture("tv3-category-collapsed");
            onView(withContentDescription("Mở rộng danh mục Học tập")).perform(click());
            onView(withText("bai-tap")).perform(scrollTo()).check(matches(isDisplayed()));
        }
    }
    @Test public void movesOrdersAndDeletesCategoriesWithoutLosingChatHistory() throws Exception {
        api.authenticated("POST", "/conversations/" + originalConversationId + "/messages",
                new JSONObject().put("content", "Giữ lịch sử danh mục"));
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("bai-tap")).perform(scrollTo(), click());
            onView(withText("Quản lý")).perform(click());
            onView(withText("Chuyển danh mục")).perform(click());
            choose("Danh mục đích", "Dự án");
            onView(withText("Chuyển")).perform(click());
            waitLoaded();
            assertEquals(projectId, channel(exerciseId).getLong("categoryId"));
            manage("Dự án");
            onData(allOf(is(instanceOf(String.class)), is("Sắp xếp kênh"))).inRoot(isDialog()).perform(click());
            onView(withContentDescription("Nâng kênh bai-tap")).perform(scrollTo(), click());
            onView(withText("Lưu thứ tự")).perform(click());
            waitLoaded();
            JSONArray channels = detail().getJSONArray("channels");
            long first = 0;
            for (int i = 0; i < channels.length(); i++) if (channels.getJSONObject(i).optLong("categoryId") == projectId) {
                first = channels.getJSONObject(i).getLong("id"); break;
            }
            assertEquals(exerciseId, first);
            manage("Dự án");
            onData(allOf(is(instanceOf(String.class)), is("Xóa danh mục"))).inRoot(isDialog()).perform(click());
            onView(withText("Xác nhận")).perform(click());
            waitLoaded();
            JSONObject kept = channel(exerciseId);
            assertTrue(kept.isNull("categoryId"));
            assertEquals(originalConversationId, kept.getLong("conversationId"));
            JSONArray messages = (JSONArray)api.authenticated("GET", "/conversations/" + originalConversationId + "/messages", null);
            assertEquals("Giữ lịch sử danh mục", messages.getJSONObject(0).getString("content"));
            capture("tv3-category-move-delete");
        }
    }
    @Test public void memberCannotSeePrivateOnlyCategoriesOrUseManagementActions() throws Exception {
        api.clearSession(); login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            assertEquals(2, detail().getJSONArray("categories").length());
            onView(withContentDescription("Thu gọn danh mục Thông báo")).check(doesNotExist());
            onView(withContentDescription("Thu gọn danh mục Giải trí")).check(doesNotExist());
            onView(withContentDescription("Quản lý danh mục Học tập")).check(doesNotExist());
            onView(withText("+ Tạo danh mục")).check(doesNotExist());
            onView(withText("Sắp xếp danh mục")).check(doesNotExist());
            onView(withContentDescription("Thu gọn danh mục Học tập")).perform(scrollTo(), click());
            onView(withText("bai-tap")).check(doesNotExist());
            try {
                api.authenticated("POST", base + "/categories", new JSONObject().put("name", "Không được tạo"));
                fail("Member must not manage categories");
            } catch (CollaborationApi.ApiException expected) { assertEquals(403, expected.status); }
            capture("tv3-category-member-privacy");
        }
    }
    @Test public void createsChannelDirectlyInsideChosenCategory() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            manage("Giải trí");
            onData(allOf(is(instanceOf(String.class)), is("Tạo kênh ở đây"))).inRoot(isDialog()).perform(click());
            onView(withContentDescription("Danh mục kênh mới")).check(matches(withSpinnerText("Giải trí")));
            onView(withHint("Tên kênh")).perform(replaceText("tro-choi"), closeSoftKeyboard());
            onView(withText("Tạo")).perform(click());
            waitLoaded();
            JSONArray channels = detail().getJSONArray("channels");
            boolean found = false;
            for (int i = 0; i < channels.length(); i++) if ("tro-choi".equals(channels.getJSONObject(i).getString("name"))) {
                assertEquals(playId, channels.getJSONObject(i).getLong("categoryId")); found = true;
            }
            assertTrue(found);
            onView(withText("tro-choi")).perform(scrollTo()).check(matches(isDisplayed()));
            capture("tv3-category-new-channel");
        }
    }
    private void waitLoaded() {
        long end = System.currentTimeMillis() + 20000;
        do {
            try { onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            pause();
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Loading did not finish");
    }
    private void waitFor(String value) {
        long end = System.currentTimeMillis() + 20000;
        do {
            try { onView(withSubstring(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            pause();
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Missing UI text " + value);
    }
    private void pause() { try { Thread.sleep(150); } catch (InterruptedException e) { throw new AssertionError(e); } }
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
