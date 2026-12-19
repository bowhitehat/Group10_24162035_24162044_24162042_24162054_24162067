package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import static org.junit.Assert.*;

public class Tv1RotationTest {
    @Test public void notificationsSurviveRecreation() {
        try (ActivityScenario<PolicyActivity> scenario = ActivityScenario.launch(PolicyActivity.class)) {
            scenario.onActivity(activity -> HomeNotificationsDialog.create("Rotation snapshot")
                    .showNow(activity.getSupportFragmentManager(), HomeNotificationsDialog.TAG));
            scenario.recreate();
            scenario.onActivity(activity -> {
                HomeNotificationsDialog dialog = (HomeNotificationsDialog) activity
                        .getSupportFragmentManager().findFragmentByTag(HomeNotificationsDialog.TAG);
                assertNotNull(dialog);
                assertTrue(dialog.requireDialog().isShowing());
                assertEquals("Rotation snapshot", dialog.requireArguments().getString("message"));
            });
        }
    }
    @Test public void passwordDialogDraftSurvivesRecreation() {
        try (ActivityScenario<SecurityActivity> scenario = ActivityScenario.launch(SecurityActivity.class)) {
            scenario.onActivity(activity -> activity.findViewById(R.id.changePasswordRow).performClick());
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withHint(R.string.tv1_security_current_password))
                    .perform(androidx.test.espresso.action.ViewActions.replaceText("rotation-test"));
            scenario.recreate();
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withHint(R.string.tv1_security_current_password))
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.withText("rotation-test")));
        }
    }
    @Test public void homeSearchAndFilterSurviveRecreation() {
        android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        HistoryPinState.markPrompted(context, ZoloApi.get(context).getAccessToken());
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            scenario.onActivity(activity -> {
                ((android.widget.EditText) activity.findViewById(R.id.contactSearchInput)).setText("Bảo");
                ((com.google.android.material.chip.ChipGroup) activity.findViewById(R.id.friendLabelFilters)).check(R.id.filterFavorite);
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                HomeUiViewModel state = new androidx.lifecycle.ViewModelProvider(activity).get(HomeUiViewModel.class);
                assertEquals("Bảo", state.query());
                assertEquals(R.id.filterFavorite, state.filter());
            });
        }
    }
    @Test public void darkPaletteHasReadableIconsAndText() {
        android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.res.Configuration config = new android.content.res.Configuration(context.getResources().getConfiguration());
        config.uiMode = (config.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK) | android.content.res.Configuration.UI_MODE_NIGHT_YES;
        android.content.Context dark = context.createConfigurationContext(config);
        int background = dark.getColor(R.color.zolo_background);
        int surface = dark.getColor(R.color.zolo_surface);
        int primary = dark.getColor(R.color.zolo_primary);
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(primary, background) >= 4.5);
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(primary, surface) >= 4.5);
        assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(dark.getColor(R.color.zolo_text_secondary), surface) >= 4.5);
    }
    @Test public void otpCooldownDoesNotRestartOnRecreation() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Intent intent = new Intent(context, OtpActivity.class)
                .putExtra(OtpActivity.EXTRA_TARGET, "rotation@example.invalid")
                .putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_LOGIN);
        try (ActivityScenario<OtpActivity> scenario = ActivityScenario.launch(intent)) {
            scenario.onActivity(activity -> {
                OtpUiViewModel state = new androidx.lifecycle.ViewModelProvider(activity).get(OtpUiViewModel.class);
                state.resendAt = android.os.SystemClock.elapsedRealtime() + 15_000;
            });
            scenario.recreate();
            scenario.onActivity(activity -> {
                OtpUiViewModel state = new androidx.lifecycle.ViewModelProvider(activity).get(OtpUiViewModel.class);
                assertTrue(state.remaining() <= 15);
            });
        }
    }
}
