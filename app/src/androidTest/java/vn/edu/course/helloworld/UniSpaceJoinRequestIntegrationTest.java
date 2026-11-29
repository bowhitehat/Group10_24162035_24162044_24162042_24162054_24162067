package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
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
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceJoinRequestIntegrationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    private String name, base, token;
    private JSONObject policy;
    private long spaceId;
    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession(); login("minh.nguyen@gmail.com");
        name = "Xet duyet " + System.nanoTime() % 100000;
        spaceId = ((JSONObject)api.authenticated("POST", "/spaces", new JSONObject().put("name", name))).getLong("id");
        base = "/spaces/" + spaceId;
        api.authenticated("POST", base + "/members", new JSONObject().put("username", "bao.tran"));
        JSONObject data = (JSONObject)api.authenticated("GET", base, null);
        JSONArray roles = data.getJSONArray("roles");
        long adminId = 0, baoId = 0;
        for (int i = 0; i < roles.length(); i++) if ("Admin".equals(roles.getJSONObject(i).getString("name")))
            adminId = roles.getJSONObject(i).getLong("id");
        JSONArray members = data.getJSONArray("members");
        for (int i = 0; i < members.length(); i++) if ("bao.tran".equals(members.getJSONObject(i).getString("username")))
            baoId = members.getJSONObject(i).getLong("userId");
        assertTrue(baoId > 0 && adminId > 0);
        api.authenticated("PATCH", base + "/members/" + baoId, new JSONObject().put("roleId", adminId));
        api.authenticated("POST", base + "/channels", new JSONObject().put("name", "secret").put("isPrivate", true));
        token = ((JSONObject)api.authenticated("POST", base + "/invites", new JSONObject().put("maxUses", 10).put("expiresInHours", 24))).getString("token");
        policy = configure(true);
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
    private JSONObject configure(boolean enabled) throws Exception {
        return (JSONObject)api.authenticated("PATCH", base + "/join-policy", new JSONObject().put("enabled", enabled)
                .put("questions", new JSONArray().put(new JSONObject().put("prompt", "Lý do tham gia").put("required", true))
                        .put(new JSONObject().put("prompt", "Môn học yêu thích").put("required", false))));
    }
    private JSONObject submitAsHa() throws Exception {
        login("ha.linh@gmail.com");
        JSONArray questions = policy.getJSONArray("questions");
        JSONArray answers = new JSONArray();
        for (int i = 0; i < questions.length(); i++) answers.put(new JSONObject()
                .put("questionId", questions.getJSONObject(i).getString("id")).put("answer", i == 0 ? "Cùng học Android" : ""));
        return (JSONObject)api.authenticated("POST", "/spaces/invites/apply",
                new JSONObject().put("token", token).put("policyVersion", policy.getInt("version")).put("answers", answers));
    }
    private JSONObject myRequest(long id) throws Exception {
        JSONArray items = ((JSONObject)api.authenticated("GET", "/spaces/join-requests/mine", null)).getJSONArray("items");
        for (int i = 0; i < items.length(); i++) if (items.getJSONObject(i).getLong("id") == id) return items.getJSONObject(i);
        throw new AssertionError("Request missing");
    }
    private void openSpace() {
        waitFor("UniSpace đã tham gia");
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác");
    }
    private void openQueue(long id) {
        openSpace();
        onView(withContentDescription("Tab Thành viên")).perform(click());
        onView(withSubstring("Yêu cầu tham gia (")).perform(scrollTo(), click());
        waitFor("Duyệt thành viên");
        onView(withContentDescription("Mở đơn tham gia " + id)).perform(scrollTo(), click());
        onView(withText("Cùng học Android")).perform(scrollTo()).check(matches(isDisplayed()));
    }
    private void pasteInvite() {
        waitFor("UniSpace đã tham gia");
        onView(withText("Tham gia bằng lời mời")).perform(scrollTo(), click());
        onView(withHint("Link hoặc mã mời")).perform(replaceText("zolo://invite/" + token), closeSoftKeyboard());
        onView(withText("Xem lời mời")).perform(click());
    }
    @Test public void ownerConfiguresQuestionsAndRequiredFlagsThroughUi() throws Exception {
        configure(false);
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Điều kiện tham gia")).perform(scrollTo(), click());
            waitFor("Lưu điều kiện");
            onView(withText("Bật duyệt khi vào bằng link/QR")).perform(scrollTo(), click());
            onView(withHint("Câu hỏi 1")).perform(scrollTo(), replaceText("Bạn học lớp nào?"), closeSoftKeyboard());
            onView(withHint("Câu hỏi 2")).perform(scrollTo(), replaceText("Mục tiêu của bạn?"), closeSoftKeyboard());
            onView(withText("Bắt buộc câu 2")).perform(scrollTo(), click());
            onView(withText("Lưu điều kiện")).perform(click());
            waitLoaded();
            JSONObject saved = (JSONObject)api.authenticated("GET", base + "/join-policy", null);
            assertTrue(saved.getBoolean("enabled"));
            assertEquals(2, saved.getJSONArray("questions").length());
            assertEquals("Bạn học lớp nào?", saved.getJSONArray("questions").getJSONObject(0).getString("prompt"));
            assertTrue(saved.getJSONArray("questions").getJSONObject(1).getBoolean("required"));
        }
    }
    @Test public void applicantSubmitsRequiredAnswersSeesPendingAfterRotationAndWithdraws() throws Exception {
        login("ha.linh@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            pasteInvite();
            waitFor("Gửi yêu cầu");
            onView(withText("Gửi yêu cầu")).perform(click());
            waitFor("Gửi yêu cầu tham gia");
            capture("tv3-join-form");
            onView(withText("Gửi đơn")).perform(click());
            onView(withHint("Trả lời câu 1")).check(matches(hasErrorText("Câu hỏi bắt buộc")));
            onView(withHint("Trả lời câu 1")).perform(scrollTo(), replaceText("Cùng học Android"), closeSoftKeyboard());
            onView(withText("Gửi đơn")).perform(click());
            waitFor("Đơn xin tham gia");
            JSONObject applied = ((JSONObject)api.authenticated("GET", "/spaces/join-requests/mine", null)).getJSONArray("items").getJSONObject(0);
            assertEquals("PENDING", applied.getString("status"));
            assertFalse(applied.getBoolean("joined"));
            try { api.authenticated("GET", base, null); fail("Pending users cannot enter"); }
            catch (CollaborationApi.ApiException expected) { assertEquals(404, expected.status); }
            screen.recreate();
            waitFor("Đơn xin tham gia");
            onView(withContentDescription("Mở đơn tham gia " + applied.getLong("id"))).perform(scrollTo(), click());
            onView(withText("Cùng học Android")).perform(scrollTo()).check(matches(isDisplayed()));
            capture("tv3-join-pending");
            onView(withText("Rút đơn")).perform(click());
            onView(withText("Xác nhận")).inRoot(isDialog()).perform(click());
            waitLoaded();
            assertEquals("WITHDRAWN", myRequest(applied.getLong("id")).getString("status"));
        }
    }
    @Test public void ownerReviewsAnswersApprovesAndApplicantCanOpenOnlyAllowedChannels() throws Exception {
        JSONObject applied = submitAsHa();
        login("minh.nguyen@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openQueue(applied.getLong("id"));
            capture("tv3-join-review");
            onView(withText("Chấp nhận")).perform(scrollTo(), click());
            waitFor("Chấp nhận yêu cầu?");
            onView(withHint("Ghi chú cho người gửi")).perform(replaceText("Chào mừng bạn"), closeSoftKeyboard());
            onView(withText("Chấp nhận")).perform(click());
            waitLoaded();
            assertEquals(3, ((JSONObject)api.authenticated("GET", base, null)).getJSONArray("members").length());
        }
        login("ha.linh@gmail.com");
        assertEquals("APPROVED", myRequest(applied.getLong("id")).getString("status"));
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            onView(withText("Đơn xin tham gia của tôi")).perform(scrollTo(), click());
            waitFor("Đơn xin tham gia");
            onView(withContentDescription("Mở đơn tham gia " + applied.getLong("id"))).perform(scrollTo(), click());
            onView(withText("Mở UniSpace")).perform(click());
            waitFor("Mở Cộng tác");
            onView(withText("secret")).check(doesNotExist());
        }
    }
    @Test public void adminCannotChangePolicyButRejectsWithANoteVisibleToApplicant() throws Exception {
        JSONObject applied = submitAsHa();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Điều kiện tham gia")).check(doesNotExist());
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withSubstring("Yêu cầu tham gia (")).perform(scrollTo(), click());
            waitFor("Duyệt thành viên");
            onView(withContentDescription("Mở đơn tham gia " + applied.getLong("id"))).perform(scrollTo(), click());
            onView(withText("Từ chối")).perform(scrollTo(), click());
            waitFor("Từ chối yêu cầu?");
            onView(withHint("Ghi chú cho người gửi")).perform(replaceText("Cần bổ sung thông tin lớp"), closeSoftKeyboard());
            onView(withText("Từ chối")).perform(click());
            waitLoaded();
        }
        login("ha.linh@gmail.com");
        JSONObject result = myRequest(applied.getLong("id"));
        assertEquals("REJECTED", result.getString("status"));
        assertFalse(result.getBoolean("joined"));
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("UniSpace đã tham gia");
            onView(withText("Đơn xin tham gia của tôi")).perform(scrollTo(), click());
            waitFor("Đơn xin tham gia");
            onView(withContentDescription("Mở đơn tham gia " + applied.getLong("id"))).perform(scrollTo(), click());
            onView(withText("Cần bổ sung thông tin lớp")).perform(scrollTo()).check(matches(isDisplayed()));
            capture("tv3-join-rejected");
        }
    }
    @Test public void deepLinkQrTokenOpensApplicationInsteadOfJoiningImmediately() throws Exception {
        login("ha.linh@gmail.com");
        Intent intent = new Intent(context, UniSpaceActivity.class).putExtra("invite_token", token);
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(intent)) {
            waitFor("Gửi yêu cầu");
            onView(withText("Gửi yêu cầu")).perform(click());
            waitFor("Gửi yêu cầu tham gia");
            onView(withHint("Trả lời câu 1")).perform(scrollTo(), replaceText("Từ QR lời mời"), closeSoftKeyboard());
            onView(withText("Gửi đơn")).perform(click());
            waitFor("Đơn xin tham gia");
            JSONObject applied = ((JSONObject)api.authenticated("GET", "/spaces/join-requests/mine", null)).getJSONArray("items").getJSONObject(0);
            assertEquals(spaceId, applied.getLong("spaceId"));
            assertEquals("PENDING", applied.getString("status"));
        }
    }
    @Test public void inviteStillJoinsDirectlyWhenOwnerDisablesApproval() throws Exception {
        configure(false);
        login("ha.linh@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            pasteInvite();
            waitFor("Tham gia");
            onView(withText("Tham gia")).perform(click());
            waitFor("Mở Cộng tác");
            JSONObject data = (JSONObject)api.authenticated("GET", base, null);
            assertEquals(3, data.getJSONArray("members").length());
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
        } catch (Exception error) { throw new AssertionError(error); }
        finally { bitmap.recycle(); }
    }
}
