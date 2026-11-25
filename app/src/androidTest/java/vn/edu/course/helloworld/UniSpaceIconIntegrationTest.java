package vn.edu.course.helloworld;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Base64;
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
import java.io.OutputStream;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceIconIntegrationTest {
    private Context context;
    private ZoloApi api;
    private long spaceId;
    private String name;
    private Uri photo;
    private Instrumentation.ActivityMonitor monitor;
    private EmulatorSystemDialogs systemDialogs;

    @Before public void prepare() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession();
        login("minh.nguyen@gmail.com");
        name = "Ảnh UniSpace " + System.nanoTime() % 100000;
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", name).put("description", "Ảnh nhóm giữ nguyên dữ liệu"));
        spaceId = space.getLong("id");
        api.authenticated("POST", "/spaces/" + spaceId + "/members", new JSONObject().put("username", "bao.tran"));
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, "tv3-icon-" + System.nanoTime() + ".jpg");
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        photo = context.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        assertNotNull(photo);
        Bitmap bitmap = Bitmap.createBitmap(48, 24, Bitmap.Config.ARGB_8888);
        for (int x = 0; x < 48; x++) for (int y = 0; y < 24; y++)
            bitmap.setPixel(x, y, x < 24 ? Color.RED : Color.BLUE);
        try (OutputStream output = context.getContentResolver().openOutputStream(photo)) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 100, output));
        } finally { bitmap.recycle(); }
        try (ParcelFileDescriptor descriptor = context.getContentResolver().openFileDescriptor(photo, "rw")) {
            ExifInterface exif = new ExifInterface(descriptor.getFileDescriptor());
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, "6");
            exif.saveAttributes();
        }
        values.clear();
        values.put(MediaStore.Images.Media.IS_PENDING, 0);
        context.getContentResolver().update(photo, values, null, null);
    }
    @After public void cleanup() {
        if (systemDialogs != null) systemDialogs.close();
        if (monitor != null) InstrumentationRegistry.getInstrumentation().removeMonitor(monitor);
        if (photo != null) context.getContentResolver().delete(photo, null, null);
        if (api != null) api.clearSession();
    }
    private void login(String email) throws Exception {
        ZoloApi.LoginData result = api.login(email, "123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken, result.devOtp);
    }
    private JSONObject detail() throws Exception {
        return (JSONObject) api.authenticated("GET", "/spaces/" + spaceId, null);
    }
    private void open() {
        waitFor("UniSpace đã tham gia", true);
        onView(withContentDescription("Mở UniSpace " + name)).perform(scrollTo(), click());
        waitFor("Mở Cộng tác", false);
    }
    @Test public void galleryPreviewUploadRotationAndRemovalKeepTheSpaceData() throws Exception {
        IntentFilter filter = new IntentFilter(Intent.ACTION_GET_CONTENT);
        filter.addCategory(Intent.CATEGORY_OPENABLE);
        filter.addDataType("image/*");
        monitor = InstrumentationRegistry.getInstrumentation().addMonitor(filter,
                new Instrumentation.ActivityResult(Activity.RESULT_OK,
                        new Intent().setData(photo).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)), true);
        JSONObject before = detail();
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Ảnh đại diện UniSpace")).perform(scrollTo(), click());
            onView(withText("Chọn ảnh từ máy")).perform(click());
            waitFor("Lưu ảnh", false);
            assertEquals(1, monitor.getHits());
            onView(withContentDescription("Xem trước ảnh UniSpace")).check(matches(isDisplayed()));
            onView(withText("Lưu ảnh")).perform(click());
            waitImage(true);
            String url = detail().getString("iconUrl");
            assertTrue(url.startsWith("/uploads/space-" + spaceId + "-icon-"));
            capture("tv3-space-icon-owner");
            screen.recreate();
            waitFor("Ảnh đại diện UniSpace", false);
            waitImage(true);
            assertEquals(url, detail().getString("iconUrl"));
            onView(withText("Ảnh đại diện UniSpace")).perform(scrollTo(), click());
            onView(withText("Xóa ảnh hiện tại")).perform(click());
            onView(withText("Xác nhận")).perform(click());
            waitImage(false);
            assertTrue(detail().isNull("iconUrl"));
            assertEquals(before.getJSONArray("channels").toString(), detail().getJSONArray("channels").toString());
            assertEquals(before.getJSONArray("members").toString(), detail().getJSONArray("members").toString());
            capture("tv3-space-icon-removed");
        }
    }
    @Test public void memberSeesTheIconAndCannotEditIt() throws Exception {
        api.authenticated("POST", "/spaces/" + spaceId + "/icon",
                new JSONObject().put("dataUrl", SpaceIconImage.encode(context, photo)));
        api.clearSession();
        login("bao.tran@gmail.com");
        try (ActivityScenario<UniSpaceActivity> screen = ActivityScenario.launch(UniSpaceActivity.class)) {
            open();
            waitImage(true);
            onView(withContentDescription("Tab Quản trị")).perform(click());
            onView(withText("Ảnh đại diện UniSpace")).check(doesNotExist());
            onView(withText("Rời UniSpace")).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
        }
    }
    @Test public void imageEncodingHonorsExifAndProducesBoundedSquareJpeg() throws Exception {
        String encoded = SpaceIconImage.encode(context, photo);
        byte[] bytes = Base64.decode(encoded.substring(encoded.indexOf(',') + 1), Base64.DEFAULT);
        assertTrue(bytes.length <= 320000);
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        assertNotNull(bitmap);
        try {
            assertEquals(bitmap.getWidth(), bitmap.getHeight());
            assertTrue(bitmap.getWidth() <= 512);
            int top = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() / 4);
            int bottom = bitmap.getPixel(bitmap.getWidth() / 2, bitmap.getHeight() * 3 / 4);
            assertTrue(Color.red(top) > Color.blue(top) + 60);
            assertTrue(Color.blue(bottom) > Color.red(bottom) + 60);
        } finally { bitmap.recycle(); }
        Bitmap transparent = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888);
        try (OutputStream output = context.getContentResolver().openOutputStream(photo, "wt")) {
            assertTrue(transparent.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { transparent.recycle(); }
        String flattened = SpaceIconImage.encode(context, photo);
        byte[] whiteBytes = Base64.decode(flattened.substring(flattened.indexOf(',') + 1), Base64.DEFAULT);
        Bitmap white = BitmapFactory.decodeByteArray(whiteBytes, 0, whiteBytes.length);
        try {
            int pixel = white.getPixel(12, 12);
            assertTrue(Color.red(pixel) > 240 && Color.green(pixel) > 240 && Color.blue(pixel) > 240);
        } finally { white.recycle(); }
    }
    private void waitImage(boolean visible) {
        long end = System.currentTimeMillis() + 15000;
        do {
            try {
                onView(allOf(isAssignableFrom(NetworkImageView.class),
                        isDescendantOfA(withContentDescription("Mở UniSpace " + name))))
                        .check(matches(visible ? isDisplayed() : withEffectiveVisibility(Visibility.INVISIBLE)));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Sidebar icon visibility did not become " + visible);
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
        long end = System.currentTimeMillis() + 15000;
        do {
            try {
                onView(partial ? withSubstring(value) : withText(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
                return;
            } catch (AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try { Thread.sleep(100); } catch (InterruptedException error) { throw new AssertionError(error); }
        } while (System.currentTimeMillis() < end);
        throw new AssertionError("Missing text: " + value);
    }
}
