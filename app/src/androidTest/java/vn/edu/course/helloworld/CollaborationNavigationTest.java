package vn.edu.course.helloworld;

import android.app.Instrumentation;
import android.content.Context;
import android.view.View;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.google.android.material.bottomnavigation.BottomNavigationView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBackUnconditionally;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/** Exercises navigation with a local session fixture and an offline backend. */
@RunWith(AndroidJUnit4.class)
public class CollaborationNavigationTest {
    private Instrumentation instrumentation;
    private Context context;

    @Before
    public void setUp() throws Exception {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        if (Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv4Integration", "false"))) {
            ZoloApi api = ZoloApi.get(context);
            api.clearSession();
            ZoloApi.LoginData login = api.login("minh.nguyen@gmail.com", "123456");
            if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
            return;
        }
        new SecureSessionStore(context).save("navigation-test-access", "navigation-test-refresh");
    }

    @After
    public void tearDown() {
        ZoloApi.get(context).clearSession();
    }

    @Test
    public void collaborationReturnsToEachHomeTabAndSurvivesHomeRecreation() {
        int[] tabs = {R.id.nav_contacts, R.id.nav_profile, R.id.nav_messages};
        try (ActivityScenario<HomeActivity> home = ActivityScenario.launch(HomeActivity.class)) {
            for (int tab : tabs) {
                onView(withId(tab)).perform(click());
                assertTab(home, tab);
                Instrumentation.ActivityMonitor monitor = instrumentation.addMonitor(
                        CollaborationActivity.class.getName(), null, false);
                try {
                    onView(withId(R.id.nav_collaboration)).perform(click());
                    CollaborationActivity collaboration = (CollaborationActivity)
                            instrumentation.waitForMonitorWithTimeout(monitor, 5_000);
                    assertNotNull("Home must launch Collaboration", collaboration);
                    if (tab == R.id.nav_profile) {
                        onView(withContentDescription("Quay lại")).perform(click());
                    } else {
                        pressBackUnconditionally();
                    }
                    instrumentation.waitForIdleSync();
                    assertTab(home, tab);
                } finally {
                    instrumentation.removeMonitor(monitor);
                }
            }
            home.recreate();
            assertTab(home, R.id.nav_messages);
        }
    }

    private void assertTab(ActivityScenario<HomeActivity> home, int tab) {
        home.onActivity(activity -> {
            assertFalse(activity.isFinishing());
            BottomNavigationView navigation = activity.findViewById(R.id.bottomNavigation);
            assertEquals(tab, navigation.getSelectedItemId());
            assertEquals(tab == R.id.nav_contacts ? View.VISIBLE : View.GONE,
                    activity.findViewById(R.id.contactsContent).getVisibility());
            assertEquals(tab == R.id.nav_profile ? View.VISIBLE : View.GONE,
                    activity.findViewById(R.id.profileContent).getVisibility());
            assertEquals(tab == R.id.nav_messages ? View.VISIBLE : View.GONE,
                    activity.findViewById(R.id.messagesContent).getVisibility());
        });
    }
}
