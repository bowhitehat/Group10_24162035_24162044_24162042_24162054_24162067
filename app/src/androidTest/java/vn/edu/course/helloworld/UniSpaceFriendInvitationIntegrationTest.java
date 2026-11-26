package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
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

/** Real API and UI, opt in against the disposable Android MySQL fixture only. */
@RunWith(AndroidJUnit4.class)
public class UniSpaceFriendInvitationIntegrationTest {
    private EmulatorSystemDialogs systemDialogs;
    private Context context;
    private ZoloApi api;
    private long spaceId;
    private long recipientId;
    private String name;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession();
        login("bao.tran@gmail.com");
        recipientId = api.me().id;
        // Owned test-server image; no external network or persistent user data.
        api.authenticated("PATCH", "/me", new JSONObject()
                .put("avatarUrl", "http://10.0.2.2:3000/__test/member-avatar.png"));
        api.clearSession();
        login("minh.nguyen@gmail.com");
        name = "Mời từ danh bạ " + System.nanoTime() % 100000;
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", name).put("description", "Chấp nhận để tham gia"));
        spaceId = space.getLong("id");
    }
    @After public void cleanSession() { if (systemDialogs != null) systemDialogs.close(); if (api != null) api.clearSession(); }
    private void login(String email) throws Exception {
        ZoloApi.LoginData data = api.login(email, "123456");
        if (data.requiresOtp) api.verifyLogin(data.challengeToken, data.devOtp);
        assertTrue(api.hasSession());
    }
    private JSONObject detail() throws Exception {
        return (JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null);
    }
    private JSONObject sendInvitation() throws Exception {
        return (JSONObject) api.authenticated("POST", "/spaces/" + spaceId + "/member-invitations",
                new JSONObject().put("recipientId", recipientId));
    }
    private void openMembers() {
        waitFor("UniSpace đã tham gia", true);
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác", false);
        onView(withContentDescription("Tab Thành viên")).perform(click());
    }
    private void inbox() {
        waitFor("UniSpace đã tham gia", true);
        onView(withText(startsWith("Lời mời nhận được ("))).perform(scrollTo(), click());
        waitFor("Về danh sách UniSpace", false);
    }

    @Test public void ownerSelectsFriendByNameAndAvatarThenCanRevokePendingInvitation() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openMembers();
            onView(withText("+ Mời từ danh bạ")).perform(scrollTo(), click());
            waitFor("Bạn bè · ", true);
            onView(withHint("Tìm tên hoặc @username")).perform(replaceText("khongco-xyz"), closeSoftKeyboard());
            onView(withText("Không tìm thấy bạn bè")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withHint("Tìm tên hoặc @username")).perform(replaceText("BAO TRAN"), closeSoftKeyboard());
            waitForImage();
            capture("tv3-friend-picker");
            onView(withContentDescription("Bạn bè @bao.tran")).perform(scrollTo(), click());
            onView(withText("Gửi lời mời (1)")).perform(click());
            onView(withText("Xác nhận")).inRoot(isDialog()).perform(click());
            waitFor("Đã gửi: 1", true);
            onView(withContentDescription("Bạn bè @bao.tran")).check(matches(not(isEnabled())));
            assertEquals(1, detail().getJSONArray("members").length());
            JSONArray sent = ((JSONObject) api.authenticated("GET",
                    "/spaces/" + spaceId + "/member-invitations", null)).getJSONArray("items");
            assertEquals(1, sent.length());
            assertEquals("PENDING", sent.getJSONObject(0).getString("status"));
            onView(withText("Đóng")).perform(click());
            onView(withText("Lời mời đã gửi")).perform(scrollTo(), click());
            waitFor("Đang chờ phản hồi", true);
            onView(withText(containsString("Đang chờ phản hồi"))).perform(click());
            onView(withText("Xác nhận")).inRoot(isDialog()).perform(click());
            waitFor("Đã thu hồi", true);
            capture("tv3-friend-sent-revoked");
        }
    }

    @Test public void recipientCanDeferDeclineAndAcceptWithoutJoiningBeforeConsent() throws Exception {
        JSONObject invitation = sendInvitation();
        api.clearSession();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            inbox();
            screen.recreate();
            waitFor("Về danh sách UniSpace", false);
            onView(withId(R.id.spaceProfileName)).check(matches(withText("Bảo Trân")));
            onView(withText(name)).perform(scrollTo(), click());
            onView(withText("Để sau")).perform(scrollTo(), click());
            JSONArray joined = (JSONArray) api.authenticated("GET", "/spaces", null);
            for (int i = 0; i < joined.length(); i++) assertNotEquals(spaceId, joined.getJSONObject(i).getLong("id"));
            capture("tv3-friend-inbox");
            onView(withText(name)).perform(scrollTo(), click());
            onView(withText("Từ chối")).perform(scrollTo(), click());
            waitFor("Không có lời mời đang chờ", false);
        }
        api.clearSession();
        login("minh.nguyen@gmail.com");
        assertEquals(1, detail().getJSONArray("members").length());
        JSONObject second = sendInvitation();
        assertNotEquals(invitation.getLong("id"), second.getLong("id"));
        api.clearSession();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            inbox();
            onView(withText(name)).perform(scrollTo(), click());
            onView(withText("Chấp nhận")).perform(scrollTo(), click());
            waitFor("Mở Cộng tác", false);
            onView(withText("+ Tạo kênh")).check(doesNotExist());
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withText("+ Mời từ danh bạ")).check(doesNotExist());
            onView(withText("Lời mời đã gửi")).check(doesNotExist());
            JSONObject detail = detail();
            assertEquals(2, detail.getJSONArray("members").length());
            assertEquals("Member", detail.getJSONObject("access").getJSONObject("role").getString("name"));
            capture("tv3-friend-joined-member");
        }
    }

    @Test public void friendAlreadyInSpaceIsDisabledAndCannotReceiveDuplicateInvitations() throws Exception {
        api.authenticated("POST", "/spaces/" + spaceId + "/members", new JSONObject().put("username", "bao.tran"));
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            openMembers();
            onView(withText("+ Mời từ danh bạ")).perform(scrollTo(), click());
            waitFor("Đã là thành viên", true);
            onView(withContentDescription("Bạn bè @bao.tran")).check(matches(not(isEnabled())));
            assertEquals(0, ((JSONObject) api.authenticated("GET",
                    "/spaces/" + spaceId + "/member-invitations", null)).getJSONArray("items").length());
        }
    }

    private void waitForImage() {
        long end = System.currentTimeMillis() + 12000;
        do {
            try {
                onView(allOf(isAssignableFrom(NetworkImageView.class),
                        isDescendantOfA(withContentDescription("Bạn bè @bao.tran")))).check(matches(isDisplayed()));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        onView(allOf(isAssignableFrom(NetworkImageView.class),
                isDescendantOfA(withContentDescription("Bạn bè @bao.tran")))).check(matches(isDisplayed()));
    }
    private void capture(String file) {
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
                onView(partial ? withSubstring(value) : withText(value))
                        .check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        onView(partial ? withSubstring(value) : withText(value))
                .check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
}
