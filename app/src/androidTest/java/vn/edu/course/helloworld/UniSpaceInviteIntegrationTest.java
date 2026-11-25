package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.json.JSONObject;
import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicReference;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceInviteIntegrationTest {
    private Context context;
    private ZoloApi api;
    private long spaceId;
    private String name;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        login("minh.nguyen@gmail.com");
        name = "Invite Studio " + System.nanoTime() % 10000;
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", name));
        spaceId = space.getLong("id");
    }

    @After public void cleanup() {
        if (api != null) api.clearSession();
    }

    private void login(String email) throws Exception {
        api.clearSession();
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
    }

    @Test public void createsScannableQrCopiesLinkAndRevokesFromUi() throws Exception {
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            waitFor("Tham gia bằng lời mời");
            onView(withContentDescription("Mở UniSpace " + name)).perform(click());
            waitFor("Mở Cộng tác");
            onView(withContentDescription("Tab Thành viên")).perform(click());
            onView(withText("Link và QR mời")).perform(scrollTo(), click());
            onView(withText("+ Tạo lời mời")).perform(click());
            onView(withHint("Số lượt tham gia (1–1000)")).perform(replaceText("1"), closeSoftKeyboard());
            onView(withText("Lưu")).perform(click());
            waitFor("Link và QR đã tạo");
            capture("tv3-invite-qr");
            AtomicReference<String> decoded = new AtomicReference<>();
            onView(withContentDescription("QR mời vào UniSpace")).check((view, error) -> {
                if (error != null) throw error;
                Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
                view.draw(new Canvas(bitmap));
                int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
                bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
                try {
                    decoded.set(new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(
                            new RGBLuminanceSource(bitmap.getWidth(), bitmap.getHeight(), pixels)))).getText());
                } catch (Exception invalid) { throw new AssertionError("QR must decode to an invitation link", invalid); }
                finally { bitmap.recycle(); }
            });
            String token = SpaceInviteLink.tokenFrom(decoded.get());
            assertNotNull(token);
            capture("tv3-invite-qr");
            onView(withText("Sao chép link")).perform(click());
            AtomicReference<String> copied = new AtomicReference<>();
            screen.onActivity(activity -> {
                android.content.ClipboardManager clipboard = activity.getSystemService(android.content.ClipboardManager.class);
                copied.set(clipboard.getPrimaryClip().getItemAt(0).coerceToText(activity).toString());
            });
            assertEquals(decoded.get(), copied.get());
            JSONObject metadata = (JSONObject) api.authenticated("GET", "/spaces/" + spaceId + "/invites", null);
            long id = metadata.getJSONArray("items").getJSONObject(0).getLong("id");
            assertEquals(0, metadata.getJSONArray("items").getJSONObject(0).getInt("uses"));
            onView(withText("Link và QR mời")).perform(scrollTo(), click());
            onView(withSubstring("#" + id + " ·")).perform(click());
            onView(withText("Xác nhận")).perform(click());
            waitFor("Đã thu hồi");
            JSONObject after = (JSONObject) api.authenticated("GET", "/spaces/" + spaceId + "/invites", null);
            assertFalse(after.getJSONArray("items").getJSONObject(0).isNull("revokedAt"));
            try {
                api.authenticated("POST", "/spaces/invites/preview", new JSONObject().put("token", token));
                fail("Revoked QR must not work");
            } catch (CollaborationApi.ApiException invalid) { assertEquals("INVITE_REVOKED", invalid.code); }
        }
    }

    @Test public void existingProfileQrStillDecodesAtDifferentSizes() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (int size : new int[]{240, 577}) {
                QrCodeView qr = new QrCodeView(context);
                String profile = "https://zolo.app/p/abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQ";
                qr.setContent(profile);
                qr.layout(0, 0, size, size);
                Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                qr.draw(new Canvas(bitmap));
                int[] pixels = new int[size * size];
                bitmap.getPixels(pixels, 0, size, 0, 0, size, size);
                try {
                    String decoded = new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(
                            new RGBLuminanceSource(size, size, pixels)))).getText();
                    assertEquals(profile, decoded);
                } catch (Exception invalid) { throw new AssertionError("Existing profile QR must still scan", invalid); }
                finally { bitmap.recycle(); }
            }
        });
    }

    @Test public void deepLinkSurvivesLoginRequiresConfirmationAndJoinsAsMember() throws Exception {
        JSONObject invite = (JSONObject) api.authenticated("POST", "/spaces/" + spaceId + "/invites",
                new JSONObject().put("maxUses", 1).put("expiresInHours", 1));
        String token = invite.getString("token");
        api.clearSession();
        Intent deep = new Intent(Intent.ACTION_VIEW, Uri.parse(invite.getString("link")))
                .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(context.getPackageName());
        assertNotNull(deep.resolveActivity(context.getPackageManager()));
        try (ActivityScenario<MainActivity> login = ActivityScenario.launch(deep)) {
            assertEquals(token, context.getSharedPreferences("zolo_deep_links", Context.MODE_PRIVATE)
                    .getString("pending_space_invite", null));
            login("ha.linh@gmail.com");
            try (ActivityScenario<HomeActivity> home = ActivityScenario.launch(HomeActivity.class)) {
                waitFor("Lời mời: " + name);
                capture("tv3-invite-confirm");
                onView(withText("Hủy")).perform(click());
                waitFor("Tham gia bằng lời mời");
                JSONArray spaces = (JSONArray) api.authenticated("GET", "/spaces", null);
                for (int i = 0; i < spaces.length(); i++) assertNotEquals(spaceId, spaces.getJSONObject(i).getLong("id"));
                try (ActivityScenario<UniSpaceActivity> join = ActivityScenario.launch(
                        new Intent(context, UniSpaceActivity.class).putExtra("invite_token", token))) {
                    waitFor("Lời mời: " + name);
                    onView(withText("Tham gia")).perform(click());
                    waitFor("Mở Cộng tác");
                    JSONObject detail = (JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null);
                    assertEquals("Member", detail.getJSONObject("access").getJSONObject("role").getString("name"));
                    assertEquals(2, detail.getJSONArray("members").length());
                    onView(withContentDescription("Tab Thành viên")).perform(click());
                    onView(withText("Link và QR mời")).check(doesNotExist());
                    capture("tv3-invite-joined");
                }
            }
        }
    }

    private void waitFor(String text) throws Exception {
        for (int i = 0; i < 80; i++) {
            try { onView(isRoot()).check(matches(hasDescendant(allOf(withSubstring(text), isDisplayed())))); return; }
            catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) { Thread.sleep(100); }
        }
        onView(withText(text)).check(matches(isDisplayed()));
    }

    private void capture(String filename) throws Exception {
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), filename + ".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        } finally { bitmap.recycle(); }
    }
}
