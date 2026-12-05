package vn.edu.course.helloworld;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.EditText;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/** Real Activity bounds and IME windows; never treats a resized fullscreen screenshot as split-screen. */
@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = 31)
public class CollaborationWindowTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs dialogs;
    private int originalAutomationFlags;
    private boolean automationConfigured;

    @Before public void prepare() throws Exception {
        context = CollaborationTestEnvironment.requireFixture();
        CollaborationTestEnvironment.mode(context,
                InstrumentationRegistry.getArguments().getString("windowLanguage", "vi"),
                Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("windowDark", "false")));
        dialogs = new EmulatorSystemDialogs();
        api = CollaborationTestEnvironment.login(context);
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        AccessibilityServiceInfo info = ui.getServiceInfo();
        originalAutomationFlags = info.flags;
        info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        ui.setServiceInfo(info);
        automationConfigured = true;
    }
    @After public void cleanup() {
        if (api != null) api.clearSession();
        if (dialogs != null) dialogs.close();
        if (automationConfigured) {
            UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags = originalAutomationFlags;
            ui.setServiceInfo(info);
        }
    }
    private CollaborationViewModel model(CollaborationActivity activity) {
        return new ViewModelProvider(activity).get(CollaborationViewModel.class);
    }
    private void await(ActivityScenario<CollaborationActivity> scenario,
                       Predicate<CollaborationActivity> condition) throws Exception {
        for (int i = 0; i < 160; i++) {
            AtomicBoolean ready = new AtomicBoolean();
            scenario.onActivity(activity -> ready.set(condition.test(activity)));
            if (ready.get()) {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                return;
            }
            Thread.sleep(100);
        }
        fail("Activity/window state did not settle");
    }
    private void loaded(ActivityScenario<CollaborationActivity> scenario) throws Exception {
        await(scenario, activity -> model(activity).group() != null
                && !Boolean.TRUE.equals(model(activity).busy().getValue())
                && (!model(activity).realtimeEnabled() || ((android.widget.TextView) activity.findViewById(
                        R.id.collaborationRealtimeStatus)).getText().toString().equals(
                        activity.getString(R.string.collab_realtime_connected))));
        Thread.sleep(600);
        await(scenario, activity -> !Boolean.TRUE.equals(model(activity).busy().getValue()));
    }
    private long space() throws Exception {
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces",
                new JSONObject().put("name", "TV4 window integration"));
        long id = space.getLong("id");
        api.authenticated("POST", "/collaboration/groups/" + id + "/enable", null);
        return id;
    }
    private void showKeyboard(ActivityScenario<CollaborationActivity> scenario, int fieldId) throws Exception {
        onView(allOf(withId(fieldId), isAssignableFrom(EditText.class))).perform(scrollTo(), click());
        onView(allOf(withId(fieldId), isAssignableFrom(EditText.class))).perform(new androidx.test.espresso.ViewAction() {
            @Override public org.hamcrest.Matcher<android.view.View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return "Request the real IME after split-screen focus changes"; }
            @Override public void perform(androidx.test.espresso.UiController controller, android.view.View field) {
                field.requestFocus();
                ((android.view.inputmethod.InputMethodManager) field.getContext().getSystemService(Context.INPUT_METHOD_SERVICE))
                        .showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                controller.loopMainThreadForAtLeast(100);
            }
        });
        await(scenario, activity -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
            return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
        });
        Thread.sleep(600);
        capture("focused-field-ime");
        onView(allOf(withId(fieldId), isAssignableFrom(EditText.class))).check((view, error) -> {
            if (error != null) throw error;
            Rect visible = new Rect();
            assertTrue("The focused field must remain visible", view.getGlobalVisibleRect(visible));
            assertTrue("At least one editable text line must fit above the keyboard: visible=" + visible.height()
                            + ", line=" + ((EditText) view).getLineHeight() + ", root=" + view.getRootView().getHeight(),
                    visible.height() >= ((EditText) view).getLineHeight());
        });
    }
    private void assertSaveInsideActivityAndOutsideKeyboard(ActivityScenario<CollaborationActivity> scenario,
                                                           boolean keyboard) throws Exception {
        capture(keyboard ? "last-ime-bounds-check" : "last-window-bounds-check");
        AtomicReference<Rect> activityArea = new AtomicReference<>();
        scenario.onActivity(activity -> {
            android.view.WindowMetrics metrics = activity.getWindowManager().getCurrentWindowMetrics();
            Rect bounds = new Rect(metrics.getBounds());
            android.graphics.Insets bars = metrics.getWindowInsets().getInsets(
                    android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            bounds.inset(bars.left, bars.top, bars.right, bars.bottom);
            activityArea.set(bounds);
        });
        Rect ime = null;
        if (keyboard) {
            for (AccessibilityWindowInfo window : InstrumentationRegistry.getInstrumentation().getUiAutomation().getWindows()) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                    ime = new Rect(); window.getBoundsInScreen(ime); break;
                }
            }
            assertNotNull("The actual IME window must be present", ime);
            assertFalse(ime.isEmpty());
        }
        final Rect keyboardArea = ime;
        onView(withId(android.R.id.button1)).check((view, error) -> {
            if (error != null) throw error;
            Rect visible = new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
            android.view.View parent = (android.view.View) view.getParent();
            android.view.ViewGroup.MarginLayoutParams margins = (android.view.ViewGroup.MarginLayoutParams) view.getLayoutParams();
            assertEquals("Save is vertically clipped; parent=" + parent.getHeight() + ", padding=" + parent.getPaddingTop()
                    + "/" + parent.getPaddingBottom() + ", margins=" + margins.topMargin + "/" + margins.bottomMargin,
                    view.getHeight(), visible.height());
            assertEquals("Save is horizontally clipped", view.getWidth(), visible.width());
            int[] screen = new int[2]; view.getLocationOnScreen(screen);
            Rect button = new Rect(screen[0], screen[1], screen[0] + view.getWidth(), screen[1] + view.getHeight());
            assertTrue("Save must stay inside this Activity, not the full display: " + button + " vs " + activityArea.get(),
                    activityArea.get().contains(button));
            if (keyboardArea != null) assertFalse("Save overlaps the real IME: " + button + " vs " + keyboardArea,
                    Rect.intersects(button, keyboardArea));
            android.graphics.Bitmap sample = android.graphics.Bitmap.createBitmap(view.getRootView().getWidth(),
                    view.getRootView().getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
            try {
                android.graphics.drawable.Drawable background = view.getRootView().getBackground();
                assertNotNull(background);
                background.draw(new android.graphics.Canvas(sample));
                int surface = sample.getPixel(sample.getWidth() / 2, sample.getHeight() / 2);
                assertEquals("Dialog surface must be opaque", 255, android.graphics.Color.alpha(surface));
                int text = ((android.widget.TextView) view).getCurrentTextColor();
                assertTrue("Save text must remain readable on the real dialog surface: text=" + Integer.toHexString(text)
                                + ", surface=" + Integer.toHexString(surface),
                        androidx.core.graphics.ColorUtils.calculateContrast(text, surface) >= 4.5);
            } finally { sample.recycle(); }
        });
    }
    private void capture(String name) throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        File directory = new File(context.getExternalFilesDir(null), "tv4-window-review");
        assertTrue(directory.isDirectory() || directory.mkdirs());
        android.graphics.Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(image);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name + ".png"))) {
            assertTrue(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.recycle(); }
    }
    private String shell(String command) throws Exception {
        ParcelFileDescriptor descriptor = InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
        try (ParcelFileDescriptor.AutoCloseInputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096]; int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString(StandardCharsets.UTF_8.name());
        }
    }
    private void splitCommand(String suffix) throws Exception {
        String output = shell("dumpsys activity service com.android.systemui/.SystemUIService WMShell splitscreen " + suffix);
        assertFalse(output, output.contains("Unknown command") || output.contains("Exception"));
    }
    private void assertSplit(ActivityScenario<CollaborationActivity> scenario, boolean offset) throws Exception {
        await(scenario, activity -> activity.isInMultiWindowMode());
        scenario.onActivity(activity -> {
            Rect bounds = activity.getWindowManager().getCurrentWindowMetrics().getBounds();
            android.util.DisplayMetrics physical = new android.util.DisplayMetrics();
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(physical);
            assertTrue("The task must actually occupy only part of the display",
                    bounds.width() < physical.widthPixels || bounds.height() < physical.heightPixels);
            if (offset) assertTrue("Also exercise an Activity with a non-zero screen origin", bounds.top > 0 || bounds.left > 0);
        });
        // Moving into a stage keeps the companion app focused on some API 37 builds.
        // Accessibility window snapshots can lag a stage swap, so use current Activity bounds.
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        {
            Rect frame = new Rect();
            scenario.onActivity(activity -> frame.set(activity.getWindowManager().getCurrentWindowMetrics().getBounds()));
            float x = frame.exactCenterX(), y = frame.exactCenterY();
            long now = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
            android.view.MotionEvent up = android.view.MotionEvent.obtain(now, now + 40, android.view.MotionEvent.ACTION_UP, x, y, 0);
            down.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            up.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue(ui.injectInputEvent(down, true)); assertTrue(ui.injectInputEvent(up, true)); }
            finally { down.recycle(); up.recycle(); }
            Thread.sleep(400);
        }
    }
    @Test public void landscapePollAndTaskKeepSaveReachableWithKeyboard() throws Exception {
        long id = space();
        try (ActivityScenario<CollaborationActivity> scenario = ActivityScenario.launch(CollaborationActivity.forSpace(context, id))) {
            scenario.onActivity(activity -> activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            await(scenario, activity -> activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
            loaded(scenario);
            for (boolean task : new boolean[]{true, false}) {
                onView(withText(task ? R.string.collab_create_task : R.string.collab_create_poll)).perform(scrollTo(), click());
                int field = task ? R.id.title : R.id.question;
                onView(allOf(withId(field), isAssignableFrom(EditText.class))).perform(replaceText("Landscape draft"));
                showKeyboard(scenario, field);
                assertSaveInsideActivityAndOutsideKeyboard(scenario, true);
                capture(task ? "landscape-task-ime" : "landscape-poll-ime");
                androidx.test.espresso.Espresso.closeSoftKeyboard(); Thread.sleep(400);
                assertSaveInsideActivityAndOutsideKeyboard(scenario, false);
                onView(withId(android.R.id.button2)).perform(click());
            }
        }
    }
    @Test public void splitScreenTopAndBottomKeepDraftAndSaveInsideActivity() throws Exception {
        org.junit.Assume.assumeTrue("Split-screen unavailable", shell("am supports-split-screen-multi-window").trim().equals("true"));
        long id = space(); AtomicInteger taskId = new AtomicInteger();
        try (ActivityScenario<CollaborationActivity> scenario = ActivityScenario.launch(CollaborationActivity.forSpace(context, id))) {
            loaded(scenario);
            scenario.onActivity(activity -> taskId.set(activity.getTaskId()));
            try {
                onView(withText(R.string.collab_create_task)).perform(scrollTo(), click());
                onView(allOf(withId(R.id.title), isAssignableFrom(EditText.class))).perform(replaceText("Split task draft"), closeSoftKeyboard());
                shell("am start -W -a android.settings.SETTINGS");
                splitCommand("moveToSideStage " + taskId.get() + " 0");
                assertSplit(scenario, false);
                onView(allOf(withId(R.id.title), isAssignableFrom(EditText.class))).check(matches(withText("Split task draft")));
                showKeyboard(scenario, R.id.title);
                assertSaveInsideActivityAndOutsideKeyboard(scenario, true); capture("split-top-task-ime");
                androidx.test.espresso.Espresso.closeSoftKeyboard(); Thread.sleep(400);
                assertSaveInsideActivityAndOutsideKeyboard(scenario, false);
                onView(withId(android.R.id.button2)).perform(click());
                loaded(scenario);
                onView(withText(R.string.collab_create_poll)).perform(scrollTo(), click());
                onView(allOf(withId(R.id.question), isAssignableFrom(EditText.class))).perform(replaceText("Split poll draft"), closeSoftKeyboard());
                splitCommand("setSideStagePosition 1");
                assertSplit(scenario, true);
                onView(allOf(withId(R.id.question), isAssignableFrom(EditText.class))).check(matches(withText("Split poll draft")));
                showKeyboard(scenario, R.id.question);
                assertSaveInsideActivityAndOutsideKeyboard(scenario, true); capture("split-bottom-poll-ime");
                androidx.test.espresso.Espresso.closeSoftKeyboard(); Thread.sleep(400);
                assertSaveInsideActivityAndOutsideKeyboard(scenario, false);
                onView(withId(android.R.id.button2)).perform(click());
                JSONObject group = (JSONObject) api.authenticated("GET", "/collaboration/groups/" + id, null);
                assertEquals(0, group.getJSONArray("polls").length());
                assertEquals(0, group.getJSONArray("tasks").length());
            } finally { if (taskId.get() > 0) splitCommand("exitSplitScreen " + taskId.get()); }
        }
    }
}
