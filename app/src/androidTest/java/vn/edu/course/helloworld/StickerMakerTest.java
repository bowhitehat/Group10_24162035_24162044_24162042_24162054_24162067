package vn.edu.course.helloworld;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;

import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Uses real Android pixels and ML Kit. Never logs in, uploads, or sends into a user's chat. */
@RunWith(AndroidJUnit4.class)
public class StickerMakerTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();

    @Test public void cropPreservesAlphaAndOutlineStaysOutsideSubject() throws Exception {
        Bitmap source = Bitmap.createBitmap(200, 160, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(source);
        Paint paint = new Paint(); paint.setColor(Color.RED);
        canvas.drawRect(40, 60, 160, 100, paint);
        Bitmap plain = StickerBitmapProcessor.prepare(source, false);
        Bitmap outlined = StickerBitmapProcessor.prepare(source, true);
        assertEquals(512, plain.getWidth()); assertEquals(512, plain.getHeight());
        assertEquals(0, Color.alpha(plain.getPixel(0, 0)));
        assertEquals(Color.RED, plain.getPixel(256, 256));
        assertEquals(Color.RED, outlined.getPixel(256, 256));
        assertEquals(0, Color.alpha(plain.getPixel(28, 256)));
        assertEquals(Color.WHITE, outlined.getPixel(28, 256));
        assertEquals(0, Color.alpha(outlined.getPixel(0, 0)));
        File artifacts = new File(context.getExternalFilesDir(null), "sticker-test"); artifacts.mkdirs();
        write(outlined, new File(artifacts, "processing-fixture.png"), Bitmap.CompressFormat.PNG);
    }

    @Test public void emptyAndUnsegmentedImagesCannotBeSavedAsCutouts() {
        Bitmap source = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
        assertThrows(IllegalArgumentException.class, () -> StickerBitmapProcessor.prepare(source, false));
        source.eraseColor(Color.BLUE);
        assertThrows(IllegalArgumentException.class, () -> StickerBitmapProcessor.prepare(source, true));
    }

    @Test public void decodingBoundsLargePhotosAndHonorsExif() throws Exception {
        File image = new File(context.getCacheDir(), "sticker-large-test.jpg");
        Bitmap large = Bitmap.createBitmap(2400, 1200, Bitmap.Config.ARGB_8888);
        large.eraseColor(Color.GREEN);
        try {
            write(large, image, Bitmap.CompressFormat.JPEG);
            ExifInterface exif = new ExifInterface(image.getAbsolutePath());
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(ExifInterface.ORIENTATION_ROTATE_90));
            exif.saveAttributes();
            Bitmap decoded = StickerBitmapProcessor.decode(context, Uri.fromFile(image));
            assertTrue(decoded.getHeight() > decoded.getWidth());
            assertTrue(Math.max(decoded.getWidth(), decoded.getHeight()) <= StickerBitmapProcessor.INPUT_EDGE);
        } finally { image.delete(); large.recycle(); }
        File invalid = new File(context.getCacheDir(), "sticker-invalid-test.jpg");
        try {
            Files.write(invalid.toPath(), new byte[]{1, 2, 3});
            assertThrows(Exception.class, () -> StickerBitmapProcessor.decode(context, Uri.fromFile(invalid)));
        } finally { invalid.delete(); }
    }

    @Test public void privateLibrarySeparatesAccountsAndRetainsPngTransparency() throws Exception {
        LocalStickerStore first = new LocalStickerStore(context, 9_000_000_041L);
        LocalStickerStore second = new LocalStickerStore(context, 9_000_000_042L);
        Bitmap image = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        image.setPixel(256, 256, Color.MAGENTA);
        String id = first.save(image);
        try {
            assertTrue(first.list().contains(id));
            assertFalse(second.list().contains(id));
            assertThrows(java.io.IOException.class, () -> second.file(id));
            assertThrows(java.io.IOException.class, () -> first.file("../../shared_prefs/session"));
            Bitmap stored = BitmapFactory.decodeFile(first.file(id).getAbsolutePath());
            assertEquals(Color.MAGENTA, stored.getPixel(256, 256));
            assertEquals(0, Color.alpha(stored.getPixel(0, 0)));
        } finally { first.delete(id); }
        assertFalse(first.list().contains(id));
    }

    @Test public void realPhotoIsSegmentedAndSurvivesActivityRecreation() throws Exception {
        long owner = LocalStickerStore.currentOwner(context);
        assertTrue("Keep the emulator's existing signed-in session", owner > 0);
        File sample = new File(context.getCacheDir(), "sticker-mlkit-sample.jpg");
        try (InputStream input = instrumentation.getContext().getAssets().open("sticker/latte.jpg")) {
            Files.copy(input, sample.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        AtomicReference<StickerMakerViewModel> model = new AtomicReference<>();
        try (ActivityScenario<StickerMakerActivity> scenario = ActivityScenario.launch(StickerMakerActivity.newIntent(context, owner))) {
            scenario.onActivity(activity -> {
                model.set(new ViewModelProvider(activity).get(StickerMakerViewModel.class));
                assertFalse(activity.findViewById(R.id.stickerMakerSave).isEnabled());
                model.get().choose(Uri.fromFile(sample));
            });
            StickerMakerViewModel.State ready = waitFor(scenario, model, StickerMakerViewModel.Phase.READY);
            assertTrue("Real ML output needs both foreground and transparent background", transparentPixels(ready.result) > 512 * 100);
            assertTrue(transparentPixels(ready.result) < 512 * 500);
            screenshot("cutout-after.png");
            scenario.onActivity(activity -> activity.findViewById(R.id.stickerMakerOriginal).performClick());
            screenshot("cutout-original.png");
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertSame(model.get(), new ViewModelProvider(activity).get(StickerMakerViewModel.class));
                assertTrue(activity.findViewById(R.id.stickerMakerSave).isEnabled());
                activity.findViewById(R.id.stickerMakerResult).performClick();
                model.get().setOutline(false);
            });
            StickerMakerViewModel.State plain = waitFor(scenario, model, StickerMakerViewModel.Phase.READY);
            assertFalse(plain.outline);
            assertTrue(transparentPixels(plain.result) >= transparentPixels(ready.result));
            File artifacts = new File(context.getExternalFilesDir(null), "sticker-test");
            artifacts.mkdirs();
            write(plain.result, new File(artifacts, "real-cutout.png"), Bitmap.CompressFormat.PNG);
            screenshot("cutout-no-outline.png");
            // Saving is tested without upload or delivery. Delete only this test-created UUID afterwards.
            scenario.onActivity(activity -> model.get().save());
            long deadline = SystemClock.elapsedRealtime() + 10_000;
            AtomicReference<StickerMakerViewModel.State> saved = new AtomicReference<>();
            while (SystemClock.elapsedRealtime() < deadline) {
                instrumentation.runOnMainSync(() -> saved.set(model.get().state().getValue()));
                if (saved.get().phase == StickerMakerViewModel.Phase.SAVED) break;
                SystemClock.sleep(100);
            }
            assertEquals(StickerMakerViewModel.Phase.SAVED, saved.get().phase);
            new LocalStickerStore(context, owner).delete(saved.get().savedId);
        } finally { sample.delete(); }
    }

    @Test public void badPhotoShowsRecoverableErrorAndPreservesItAcrossRecreation() throws Exception {
        long owner = LocalStickerStore.currentOwner(context);
        assertTrue("Use the existing session", owner > 0);
        AtomicReference<StickerMakerViewModel> model = new AtomicReference<>();
        try (ActivityScenario<StickerMakerActivity> scenario = ActivityScenario.launch(StickerMakerActivity.newIntent(context, owner))) {
            screenshot("maker-empty.png");
            scenario.onActivity(activity -> {
                model.set(new ViewModelProvider(activity).get(StickerMakerViewModel.class));
                model.get().choose(Uri.fromFile(new File(context.getCacheDir(), "missing-sticker-test.jpg")));
            });
            waitFor(scenario, model, StickerMakerViewModel.Phase.ERROR);
            scenario.recreate();
            scenario.onActivity(activity -> {
                assertEquals(StickerMakerViewModel.Phase.ERROR, model.get().state().getValue().phase);
                assertTrue(activity.findViewById(R.id.stickerMakerChoose).isEnabled());
                assertFalse(activity.findViewById(R.id.stickerMakerSave).isEnabled());
                assertEquals(View.GONE, activity.findViewById(R.id.stickerMakerProgress).getVisibility());
            });
        }
    }

    @Test public void accountQuotaIsEnforcedWithoutChangingExistingStickers() throws Exception {
        LocalStickerStore store = new LocalStickerStore(context, 9_000_000_043L);
        java.util.List<String> created = new java.util.ArrayList<>();
        Bitmap image = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        try {
            for (int i = 0; i < 100; i++) created.add(store.save(image));
            assertEquals(100, store.list().size());
            java.io.IOException error = assertThrows(java.io.IOException.class, () -> store.save(image));
            assertEquals("STICKER_LIMIT", error.getMessage());
            assertEquals(100, store.list().size());
        } finally { for (String id : created) store.delete(id); }
    }

    @Test public void chatExposesMakerAndUsesQuickExpressionLabel() throws Exception {
        assertTrue("Use the existing session", LocalStickerStore.currentOwner(context) > 0);
        Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(StickerMakerActivity.class.getName(), null, false);
        try (ActivityScenario<ChatActivity> scenario = ActivityScenario.launch(
                ChatActivity.newIntent(context, -900_004L, "Xem thử sticker"))) {
            scenario.onActivity(activity -> {
                activity.findViewById(R.id.chatStickerButton).performClick();
                activity.findViewById(R.id.tabEmojis).performClick();
                assertEquals("88 biểu cảm nhanh", ((android.widget.TextView) activity.findViewById(R.id.quickEmojiStatus)).getText().toString());
            });
            screenshot("emoji-label.png");
            scenario.onActivity(activity -> {
                activity.findViewById(R.id.tabStickers).performClick();
                assertTrue(activity.findViewById(R.id.createStickerButton).isEnabled());
            });
            screenshot("sticker-picker.png");
            scenario.onActivity(activity -> activity.findViewById(R.id.createStickerButton).performClick());
            android.app.Activity maker = instrumentation.waitForMonitorWithTimeout(monitor, 5000);
            assertNotNull("Chat must open the sticker maker", maker);
            instrumentation.runOnMainSync(maker::finish);
            instrumentation.waitForIdleSync();
            scenario.onActivity(activity -> assertEquals(View.VISIBLE, activity.findViewById(R.id.chatStickerPanel).getVisibility()));
        } finally { instrumentation.removeMonitor(monitor); }
    }

    private StickerMakerViewModel.State waitFor(ActivityScenario<StickerMakerActivity> scenario,
            AtomicReference<StickerMakerViewModel> model, StickerMakerViewModel.Phase phase) {
        AtomicReference<StickerMakerViewModel.State> state = new AtomicReference<>();
        long deadline = SystemClock.elapsedRealtime() + 200_000;
        StickerMakerViewModel.Phase previous = null;
        while (SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity(activity -> state.set(model.get().state().getValue()));
            if (state.get().phase != previous) {
                previous = state.get().phase;
                android.util.Log.i("StickerTest", "Phase " + previous);
            }
            if (state.get().phase == phase) return state.get();
            if (state.get().phase == StickerMakerViewModel.Phase.ERROR) {
                fail(context.getString(state.get().message));
            }
            SystemClock.sleep(250);
        }
        throw new AssertionError("Timed out waiting for " + phase);
    }

    private int transparentPixels(Bitmap bitmap) {
        int[] pixels = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(pixels, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
        int count = 0; for (int pixel : pixels) if (Color.alpha(pixel) == 0) count++;
        return count;
    }

    private void screenshot(String name) throws Exception {
        instrumentation.waitForIdleSync(); SystemClock.sleep(300);
        File directory = new File(context.getExternalFilesDir(null), "sticker-test"); directory.mkdirs();
        write(instrumentation.getUiAutomation().takeScreenshot(), new File(directory, name), Bitmap.CompressFormat.PNG);
    }

    private void write(Bitmap bitmap, File file, Bitmap.CompressFormat format) throws Exception {
        try (FileOutputStream output = new FileOutputStream(file)) { assertTrue(bitmap.compress(format, 95, output)); }
    }
}
