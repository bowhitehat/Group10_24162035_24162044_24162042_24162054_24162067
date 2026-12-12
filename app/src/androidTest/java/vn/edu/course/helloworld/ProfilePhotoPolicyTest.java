package vn.edu.course.helloworld;

import static org.junit.Assert.*;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.SystemClock;
import android.widget.CheckBox;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class ProfilePhotoPolicyTest {
    private Context context() { return InstrumentationRegistry.getInstrumentation().getTargetContext(); }

    @Test public void normalRotatedAndMirroredExifOrientationsKeepCorrectPixelOrder() {
        int[] colors = { Color.RED, Color.GREEN, Color.BLUE, Color.CYAN, Color.MAGENTA, Color.YELLOW };
        int[][] order = { {0,1,2,3,4,5}, {2,1,0,5,4,3}, {5,4,3,2,1,0}, {3,4,5,0,1,2},
                {0,3,1,4,2,5}, {3,0,4,1,5,2}, {5,2,4,1,3,0}, {2,5,1,4,0,3} };
        for (int orientation = 1; orientation <= 8; orientation++) {
            Bitmap original = Bitmap.createBitmap(colors, 3, 2, Bitmap.Config.ARGB_8888);
            Bitmap result = ProfileImageEncoder.orient(original, orientation);
            assertEquals(orientation >= 5 ? 2 : 3, result.getWidth());
            int[] pixels = new int[6];
            result.getPixels(pixels, 0, result.getWidth(), 0, 0, result.getWidth(), result.getHeight());
            for (int i = 0; i < pixels.length; i++) assertEquals("EXIF " + orientation + " pixel " + i, colors[order[orientation-1][i]], pixels[i]);
            if (result != original) result.recycle();
            original.recycle();
        }
    }

    private File photo(int orientation) throws Exception {
        File file = File.createTempFile("test-profile-", ".jpg", context().getCacheDir());
        Bitmap source = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888);
        source.eraseColor(Color.RED);
        try (FileOutputStream stream = new FileOutputStream(file)) { source.compress(Bitmap.CompressFormat.JPEG, 95, stream); }
        source.recycle();
        ExifInterface exif = new ExifInterface(file.getAbsolutePath());
        exif.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(orientation));
        exif.saveAttributes();
        return file;
    }

    @Test public void jpegExifIsAppliedExactlyOnceDuringEncoding() throws Exception {
        for (int orientation : new int[]{1, 6, 8}) {
            File file = photo(orientation);
            try {
                String url = ProfileImageEncoder.compressImage(context(), Uri.fromFile(file), 512);
                byte[] bytes = android.util.Base64.decode(url.substring(url.indexOf(',') + 1), android.util.Base64.DEFAULT);
                Bitmap result = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                assertEquals(orientation == 1 ? 80 : 40, result.getWidth());
                assertEquals(orientation == 1 ? 40 : 80, result.getHeight());
                assertTrue(bytes.length <= 320_000);
                result.recycle();
            } finally { file.delete(); }
        }
    }

    private void awaitReady(ActivityScenario<EditProfileActivity> scenario) {
        AtomicBoolean ready = new AtomicBoolean();
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity(activity -> ready.set(activity.findViewById(R.id.saveProfileButton).isEnabled()));
            if (ready.get()) return;
            SystemClock.sleep(100);
        }
        fail("Profile editor did not finish loading/preparing the draft");
    }

    @Test public void selectingPhotosRecreatingAndLeavingKeepsDraftLocal() throws Exception {
        ZoloApi api = ZoloApi.get(context());
        ZoloApi.UserDto before = api.hasSession() ? api.me() : null;
        File file = photo(6);
        String[] draftPaths = new String[2];
        try (ActivityScenario<EditProfileActivity> scenario = ActivityScenario.launch(EditProfileActivity.class)) {
            awaitReady(scenario);
            // Without a login, exercise local drafts with a loaded form fixture; no account is created.
            if (before == null) scenario.onActivity(activity -> {
                try {
                    java.lang.reflect.Field field = EditProfileActivity.class.getDeclaredField("profileLoaded");
                    field.setAccessible(true);
                    field.setBoolean(activity, true);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            });
            scenario.onActivity(activity -> activity.stageSelectedImage(Uri.fromFile(file), "AVATAR"));
            awaitReady(scenario);
            scenario.onActivity(activity -> activity.stageSelectedImage(Uri.fromFile(file), "COVER"));
            awaitReady(scenario);
            scenario.recreate();
            awaitReady(scenario);
            scenario.onActivity(activity -> {
                assertNotNull(((NetworkImageView) activity.findViewById(R.id.editAvatarImage)).getDrawable());
                assertNotNull(((NetworkImageView) activity.findViewById(R.id.editCoverImage)).getDrawable());
                try {
                    int index = 0;
                    for (String name : new String[]{"avatarDraftPath", "coverDraftPath"}) {
                        java.lang.reflect.Field field = EditProfileActivity.class.getDeclaredField(name);
                        field.setAccessible(true);
                        draftPaths[index] = (String) field.get(activity);
                        assertTrue(new File(draftPaths[index++]).isFile());
                    }
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                activity.findViewById(R.id.backButton).performClick();
            });
        } finally { file.delete(); }
        for (String path : draftPaths) assertFalse(new File(path).exists());
        if (before != null) {
            ZoloApi.UserDto after = api.me();
            assertEquals(before.avatarUrl, after.avatarUrl);
            assertEquals(before.coverUrl, after.coverUrl);
            assertEquals(before.displayName, after.displayName);
        }
    }

    @Test public void registrationConsentStartsUncheckedAndPolicyIsReadableOffline() {
        try (ActivityScenario<RegisterActivity> scenario = ActivityScenario.launch(RegisterActivity.class)) {
            scenario.onActivity(activity -> {
                assertFalse(((CheckBox) activity.findViewById(R.id.termsCheck)).isChecked());
                assertTrue(activity.findViewById(R.id.readPolicyButton).isClickable());
            });
            scenario.recreate();
            scenario.onActivity(activity -> assertFalse(((CheckBox) activity.findViewById(R.id.termsCheck)).isChecked()));
        }
        try (ActivityScenario<PolicyActivity> scenario = ActivityScenario.launch(PolicyActivity.class)) {
            scenario.onActivity(activity -> assertTrue(((TextView) activity.findViewById(R.id.policyBody)).getText().length() > 1000));
        }
    }
}
