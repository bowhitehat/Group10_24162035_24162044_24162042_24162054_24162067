package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.CheckBox;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.*;
import org.junit.runner.RunWith;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class Tv1RotationRegressionTest {
    private static Context context;
    private static ZoloApi api;
    @BeforeClass public static void setup() throws Exception {
        context = CollaborationTestEnvironment.requireFixture();
        api = CollaborationTestEnvironment.login(context);
        HistoryPinState.markPrompted(context, api.getAccessToken());
    }
    @AfterClass public static void cleanup() { if (api != null) api.clearSession(); }
    private static Object field(Object owner, String name) {
        try { Field f = owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    @Test public void friendPreferencesKeepAllUnsavedFields() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(new Intent(context, HomeActivity.class))) {
            screen.onActivity(a -> {
                try {
                    ZoloApi.UserDto user = new ZoloApi.UserDto();
                    user.id = 999; user.displayName = "Rotation friend";
                    Method open = HomeActivity.class.getDeclaredMethod("showFriendPreferences", ZoloApi.UserDto.class);
                    open.setAccessible(true); open.invoke(a, user);
                    ((EditText)field(a, "friendAliasInput")).setText("Unsaved alias");
                    ((Spinner)field(a, "friendLabelInput")).setSelection(2);
                    ((CheckBox)field(a, "friendFavoriteInput")).setChecked(true);
                } catch (Exception e) { throw new AssertionError(e); }
            });
            screen.recreate();
            screen.onActivity(a -> {
                assertEquals("Unsaved alias", ((EditText)field(a, "friendAliasInput")).getText().toString());
                assertEquals(2, ((Spinner)field(a, "friendLabelInput")).getSelectedItemPosition());
                assertTrue(((CheckBox)field(a, "friendFavoriteInput")).isChecked());
            });
        }
    }
    @Test public void photoRemainsOpenAfterRecreation() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(new Intent(context, HomeActivity.class))) {
            screen.onActivity(a -> {
                NetworkImageView image = a.findViewById(R.id.profileAvatarImage);
                image.setImageBitmap(Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888));
                image.performClick();
            });
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screen.recreate();
            screen.onActivity(a -> {
                PhotoViewerViewModel model = new ViewModelProvider(a).get(PhotoViewerViewModel.class);
                assertNotNull(model.bitmap);
                assertEquals(R.string.profile_photo_avatar, model.description);
            });
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(R.string.action_close))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
        }
    }
    @Test public void pinDraftSurvivesRepeatedRecreation() throws Exception {
        try (ActivityScenario<HistoryPinActivity> screen = ActivityScenario.launch(new Intent(context, HistoryPinActivity.class))) {
            long deadline = android.os.SystemClock.uptimeMillis() + 15000;
            java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
            while (!ready.get() && android.os.SystemClock.uptimeMillis() < deadline) {
                screen.onActivity(a -> ready.set(field(a, "pin") != null));
                if (!ready.get()) Thread.sleep(100);
            }
            assertTrue("PIN form must load", ready.get());
            screen.onActivity(a -> ((EditText)field(a, "pin")).setText("123456"));
            screen.recreate(); screen.recreate();
            screen.onActivity(a -> {
                EditText pin = (EditText)field(a, "pin");
                assertEquals("123456", pin.getText().toString());
                assertFalse("Sensitive draft must not enter saved view state", pin.isSaveEnabled());
            });
        }
    }
}
