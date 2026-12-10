package vn.edu.course.helloworld;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assume.assumeTrue;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class CallActivityUiTest {
    @Test
    public void signedOutUserSeesSignInMessageBeforeCallPermissions() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        String token = ZoloApi.get(context).getAccessToken();
        assumeTrue("Run this test on a signed-out test device", token == null || token.isEmpty());

        Intent intent = CallActivity.newIntent(context, 1, 2, "Peer", "VIDEO", false, 0)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity activity = instrumentation.startActivitySync(intent);
        try {
            onView(withText(R.string.call_sign_in_required)).check(matches(isDisplayed()));
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }
}
