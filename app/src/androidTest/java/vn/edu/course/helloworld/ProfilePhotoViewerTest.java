package vn.edu.course.helloworld;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.widget.ImageView;
import android.view.View;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.matcher.RootMatchers.withDecorView;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ProfilePhotoViewerTest {
    @Test public void closingPhotoDoesNotOpenNotificationsOnImmediateSecondTap() {
        android.content.Context context = androidx.test.platform.app.InstrumentationRegistry
                .getInstrumentation().getTargetContext();
        org.junit.Assume.assumeTrue(ZoloApi.get(context).hasSession());
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.notificationButton))
                    .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                            androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            HomeActivity[] host = new HomeActivity[1];
            View[] root = new View[1];
            scenario.onActivity(activity -> {
                host[0] = activity;
                root[0] = activity.getWindow().getDecorView();
                NetworkImageView source = activity.findViewById(R.id.profileAvatarImage);
                source.setDraftBitmap(Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888));
                source.performClick();
            });
            onView(withText(R.string.action_close)).inRoot(withDecorView(not(is(root[0]))))
                    .perform(new androidx.test.espresso.ViewAction() {
                        public org.hamcrest.Matcher<View> getConstraints() { return androidx.test.espresso.matcher.ViewMatchers.isDisplayed(); }
                        public String getDescription() { return "Close photo then immediately tap underlying notification button"; }
                        public void perform(androidx.test.espresso.UiController controller, View view) {
                            view.performClick();
                            host[0].findViewById(R.id.notificationButton).performClick();
                            controller.loopMainThreadUntilIdle();
                        }
                    });
            onView(withText(R.string.tv1_home_notifications)).check(doesNotExist());
        }
    }

    @Test public void fullPhotoFitsAndZoomResetsWithoutChangingThumbnail() {
        try (ActivityScenario<PolicyActivity> scenario = ActivityScenario.launch(PolicyActivity.class)) {
            NetworkImageView[] source = new NetworkImageView[1];
            View[] activityRoot = new View[1];
            scenario.onActivity(activity -> {
                activityRoot[0] = activity.getWindow().getDecorView();
                source[0] = new NetworkImageView(activity);
                source[0].setDraftBitmap(Bitmap.createBitmap(800, 200, Bitmap.Config.ARGB_8888));
                ProfilePhotoViewer.bind(activity, source[0], R.string.profile_photo_cover);
                source[0].performClick();
            });
            float[] initial = new float[9];
            onView(withContentDescription(R.string.profile_photo_cover)).inRoot(withDecorView(not(is(activityRoot[0])))).check((view, error) -> {
                if (error != null) throw error;
                ImageView photo = (ImageView) view;
                photo.getImageMatrix().getValues(initial);
                RectF rect = new RectF(0, 0, photo.getDrawable().getIntrinsicWidth(), photo.getDrawable().getIntrinsicHeight());
                photo.getImageMatrix().mapRect(rect);
                assertTrue(rect.left >= -1 && rect.top >= -1);
                assertTrue(rect.right <= photo.getWidth() + 1 && rect.bottom <= photo.getHeight() + 1);
            });
            onView(withText(R.string.profile_photo_zoom_in)).inRoot(withDecorView(not(is(activityRoot[0])))).perform(click());
            onView(withContentDescription(R.string.profile_photo_cover)).inRoot(withDecorView(not(is(activityRoot[0])))).check((view, error) -> {
                float[] scaled = new float[9];
                ((ImageView) view).getImageMatrix().getValues(scaled);
                assertTrue(scaled[Matrix.MSCALE_X] > initial[Matrix.MSCALE_X]);
            });
            onView(withText(R.string.profile_photo_zoom_out)).inRoot(withDecorView(not(is(activityRoot[0])))).perform(click());
            onView(withContentDescription(R.string.profile_photo_cover)).inRoot(withDecorView(not(is(activityRoot[0])))).check((view, error) -> {
                float[] reset = new float[9];
                ((ImageView) view).getImageMatrix().getValues(reset);
                assertEquals(initial[Matrix.MSCALE_X], reset[Matrix.MSCALE_X], 0.001f);
            });
            onView(withText(R.string.action_close)).inRoot(withDecorView(not(is(activityRoot[0])))).perform(click());
            onView(withText(R.string.profile_photo_hint)).check(doesNotExist());
            scenario.onActivity(activity -> {
                assertNotNull(source[0].getDrawable());
                source[0].performClick();
            });
            scenario.moveToState(Lifecycle.State.CREATED);
            scenario.moveToState(Lifecycle.State.RESUMED);
            onView(withText(R.string.profile_photo_hint)).check(doesNotExist());
        }
    }
}
