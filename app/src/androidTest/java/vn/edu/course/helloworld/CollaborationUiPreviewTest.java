package vn.edu.course.helloworld;

import android.content.Context;
import android.view.View;
import android.widget.EditText;
import androidx.lifecycle.ViewModelProvider;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/** UI regression only; uses the existing disposable backend, never a production session or schema. */
@RunWith(AndroidJUnit4.class)
public class CollaborationUiPreviewTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs dialogs;
    @Before public void prepare() throws Exception {
        context = CollaborationTestEnvironment.requireFixture();
        dialogs = new EmulatorSystemDialogs(); api = CollaborationTestEnvironment.login(context);
    }
    @After public void cleanup() {
        if (api != null) api.clearSession();
        if (dialogs != null) dialogs.close();
    }
    private long space() throws Exception {
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", "TV4 UI preview"));
        long id = space.getLong("id"); api.authenticated("POST", path(id)+"/enable", null); return id;
    }
    private String path(long id) { return "/collaboration/groups/"+id; }
    private JSONObject group(long id) throws Exception { return (JSONObject) api.authenticated("GET",path(id),null); }
    private CollaborationViewModel model(CollaborationActivity activity) { return new ViewModelProvider(activity).get(CollaborationViewModel.class); }
    private void await(ActivityScenario<CollaborationActivity> scenario, Predicate<CollaborationViewModel> condition) throws Exception {
        for(int attempt=0;attempt<150;attempt++) {
            AtomicBoolean ready = new AtomicBoolean();
            scenario.onActivity(activity -> ready.set(condition.test(model(activity))));
            if(ready.get()) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            Thread.sleep(100);
        }
        fail("UI state did not settle within 15 seconds");
    }
    private void idle(ActivityScenario<CollaborationActivity> scenario) throws Exception {
        await(scenario, m -> m.group()!=null && !Boolean.TRUE.equals(m.busy().getValue()));
        // A join ACK can schedule another REST sync after the initial load becomes idle.
        // Wait for that sync before clicking controls which are intentionally disabled while busy.
        initialRoomSyncSettled(scenario);
    }
    private void initialRoomSyncSettled(ActivityScenario<CollaborationActivity> scenario) throws Exception {
        long stableSince=0;
        for(int attempt=0;attempt<200;attempt++) {
            AtomicBoolean ready=new AtomicBoolean();
            scenario.onActivity(activity -> {
                CollaborationViewModel state=model(activity);
                android.widget.TextView connection=activity.findViewById(R.id.collaborationRealtimeStatus);
                ready.set(state.group()!=null&&!Boolean.TRUE.equals(state.busy().getValue())
                        &&(!state.realtimeEnabled()||connection.getText().toString().equals(activity.getString(R.string.collab_realtime_connected))));
            });
            long now=android.os.SystemClock.uptimeMillis();
            if(!ready.get())stableSince=0;
            else if(stableSince==0)stableSince=now;
            else if(now-stableSince>=400)return;
            Thread.sleep(50);
        }
        fail("Initial join ACK and debounced REST sync must settle before injecting a vote failure");
    }
    private void edit(int id,String value) {
        onView(allOf(withId(id),isAssignableFrom(EditText.class))).perform(replaceText(value));
        androidx.test.espresso.Espresso.closeSoftKeyboard();
    }
    private void capture(String name) throws Exception {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); Thread.sleep(300);
        File directory = new File(context.getExternalFilesDir(null),"tv4-uiux-states"); directory.mkdirs();
        android.graphics.Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try(FileOutputStream output = new FileOutputStream(new File(directory,name+".png"))) {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG,100,output));
        } finally {bitmap.recycle();}
    }
    @Test public void createVoteClosePollAndCreateEditUpdateTaskThroughRealControls() throws Exception {
        long id=space();
        try(ActivityScenario<CollaborationActivity> scenario=ActivityScenario.launch(CollaborationActivity.forSpace(context,id))) {
            idle(scenario);
            onView(withText(R.string.collab_create_poll)).perform(scrollTo(),click());
            edit(R.id.question,"UI preview poll"); edit(R.id.options,"Sáng\nChiều");
            onView(withId(android.R.id.button1)).perform(click()); idle(scenario);
            onView(allOf(withId(R.id.option),withText("Sáng"))).perform(scrollTo(),click()); idle(scenario);
            onView(allOf(withId(R.id.option),withText("Sáng"))).check(matches(isChecked()));
            assertEquals(1,group(id).getJSONArray("polls").getJSONObject(0).getJSONArray("options").getJSONObject(0).getInt("votes"));
            capture("vote-selected");
            onView(withText(R.string.collab_close_poll)).perform(scrollTo(),click());
            onView(withId(android.R.id.button1)).perform(click()); idle(scenario);
            assertEquals("CLOSED",group(id).getJSONArray("polls").getJSONObject(0).getString("status"));
            onView(allOf(withId(R.id.option),withText("Sáng"))).check(matches(allOf(isChecked(),not(isEnabled()))));
            capture("poll-closed");
            onView(withText(R.string.collab_create_task)).perform(scrollTo(),click());
            edit(R.id.title,"UI preview task"); edit(R.id.description,"Task metadata and hierarchy");
            onView(withId(R.id.dueDate)).perform(scrollTo(),click());
            onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(
                    hasDescendant(isAssignableFrom(android.widget.DatePicker.class)))).perform(click());
            onView(withId(android.R.id.button1)).perform(click()); idle(scenario);
            onView(withText(R.string.collab_edit_task)).perform(scrollTo(),click());
            edit(R.id.title,"Updated UI preview task"); onView(withId(android.R.id.button1)).perform(click()); idle(scenario);
            onView(withText(R.string.collab_update_status)).perform(scrollTo(),click());
            onView(withText(R.string.collab_task_in_progress)).perform(click()); idle(scenario);
            JSONObject task=group(id).getJSONArray("tasks").getJSONObject(0);
            assertEquals("Updated UI preview task",task.getString("title")); assertEquals("IN_PROGRESS",task.getString("status"));
            capture("task-in-progress");
        }
    }
    @Test public void taskFormKeepsSaveReachableWithKeyboard() throws Exception {
        long id=space();
        try(ActivityScenario<CollaborationActivity> scenario=ActivityScenario.launch(CollaborationActivity.forSpace(context,id))) {
            idle(scenario);
            onView(withText(R.string.collab_create_task)).perform(scrollTo(),click());
            onView(allOf(withId(R.id.title),isAssignableFrom(EditText.class))).perform(click(),typeText("Keyboard preview"));
            AtomicBoolean keyboardVisible=new AtomicBoolean();
            for(int attempt=0;attempt<40&&!keyboardVisible.get();attempt++) {
                scenario.onActivity(activity -> {
                    androidx.core.view.WindowInsetsCompat insets=androidx.core.view.ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
                    keyboardVisible.set(insets!=null&&insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()));
                });
                if(!keyboardVisible.get())Thread.sleep(100);
            }
            assertTrue("The keyboard must really be open",keyboardVisible.get());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync(); Thread.sleep(600);
            java.util.concurrent.atomic.AtomicInteger keyboardTop=new java.util.concurrent.atomic.AtomicInteger();
            scenario.onActivity(activity -> {
                android.util.DisplayMetrics display=new android.util.DisplayMetrics();
                activity.getWindowManager().getDefaultDisplay().getRealMetrics(display);
                androidx.core.view.WindowInsetsCompat host=androidx.core.view.ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
                assertNotNull(host); assertTrue(host.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()));
                keyboardTop.set(display.heightPixels-host.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom);
            });
            onView(withId(android.R.id.button1)).check(matches(isDisplayed()));
            onView(withId(android.R.id.button1)).check((view,error) -> {
                if(error!=null)throw error;
                android.graphics.Rect bounds=new android.graphics.Rect(); assertTrue(view.getGlobalVisibleRect(bounds));
                int[] screen=new int[2]; view.getLocationOnScreen(screen);
                assertEquals("The entire Save button must remain visible", view.getHeight(), bounds.height());
                assertTrue("Save must be above the keyboard in screen coordinates",screen[1]+view.getHeight()<=keyboardTop.get());
            });
            capture("task-keyboard");
            androidx.test.espresso.Espresso.closeSoftKeyboard();
            onView(withId(android.R.id.button2)).perform(click());
            assertEquals(0,group(id).getJSONArray("tasks").length());
        }
    }
    @Test public void realOrientationChangePreservesPollDraftAndDoesNotCreateIt() throws Exception {
        long id=space();
        try(ActivityScenario<CollaborationActivity> scenario=ActivityScenario.launch(CollaborationActivity.forSpace(context,id))) {
            idle(scenario);
            onView(withText(R.string.collab_create_poll)).perform(scrollTo(),click());
            edit(R.id.question,"Keep during rotation"); edit(R.id.options,"One\nTwo");
            scenario.onActivity(activity -> activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
            AtomicBoolean landscape=new AtomicBoolean();
            for(int attempt=0;attempt<100&&!landscape.get();attempt++) {
                scenario.onActivity(activity -> landscape.set(activity.getResources().getConfiguration().orientation
                        == android.content.res.Configuration.ORIENTATION_LANDSCAPE));
                if(!landscape.get())Thread.sleep(100);
            }
            assertTrue("The device must actually rotate",landscape.get());
            onView(allOf(withId(R.id.question),isAssignableFrom(EditText.class))).check(matches(withText("Keep during rotation")));
            onView(allOf(withId(R.id.options),isAssignableFrom(EditText.class))).check(matches(withText("One\nTwo")));
            assertEquals(0,group(id).getJSONArray("polls").length());
            scenario.onActivity(activity -> activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        }
    }
    @Test public void pendingAndFailedVoteRemainVisibleAndRetryKeepsRestAuthoritative() throws Exception {
        long id=space();
        api.authenticated("POST",path(id)+"/polls",new JSONObject().put("question","Vote feedback").put("options",new org.json.JSONArray().put("First").put("Second")));
        CountDownLatch release=new CountDownLatch(1), started=new CountDownLatch(1);
        try(ActivityScenario<CollaborationActivity> scenario=ActivityScenario.launch(CollaborationActivity.forSpace(context,id))) {
            initialRoomSyncSettled(scenario);
            scenario.onActivity(activity -> model(activity).setAuthenticatedTransport((method,url,body) -> {
                if(url.endsWith("/vote")) {
                    started.countDown();
                    try { if(!release.await(30,TimeUnit.SECONDS)) throw new java.io.IOException("Test release timed out"); }
                    catch(InterruptedException interrupted) {Thread.currentThread().interrupt();throw new java.io.IOException(interrupted);}
                    throw new CollaborationApi.ApiException(503,"TEST_UNAVAILABLE","Test-only transport failure",null);
                }
                return api.authenticated(method,url,body);
            }));
            onView(allOf(withId(R.id.option),withText("First"))).perform(scrollTo(),click());
            assertTrue(started.await(5,TimeUnit.SECONDS));
            onView(withId(R.id.feedback)).check(matches(withText(R.string.collab_ui_vote_sending)));
            onView(allOf(withId(R.id.option),withText("First"))).check(matches(not(isEnabled())));
            capture("vote-sending"); release.countDown();
            await(scenario,m -> m.loadState().getValue()==CollaborationViewModel.LoadState.ERROR);
            onView(withId(R.id.feedback)).check(matches(withText(R.string.collab_ui_vote_retry)));
            onView(allOf(withId(R.id.option),withText("First"))).check(matches(allOf(isEnabled(),not(isChecked()))));
            capture("vote-failed");
            assertEquals(0,group(id).getJSONArray("polls").getJSONObject(0).getJSONArray("options").getJSONObject(0).getInt("votes"));
            scenario.onActivity(activity -> model(activity).setAuthenticatedTransport(api::authenticated));
            onView(allOf(withId(R.id.option),withText("First"))).perform(click()); idle(scenario);
            onView(allOf(withId(R.id.option),withText("First"))).check(matches(isChecked()));
            assertEquals(1,group(id).getJSONArray("polls").getJSONObject(0).getJSONArray("options").getJSONObject(0).getInt("votes"));
            // A later failure followed by closing the poll must not offer an impossible vote retry.
            scenario.onActivity(activity -> model(activity).setAuthenticatedTransport((method,url,body) -> {
                if(url.endsWith("/vote")) throw new CollaborationApi.ApiException(503,"TEST_UNAVAILABLE","Test-only failure",null);
                return api.authenticated(method,url,body);
            }));
            onView(allOf(withId(R.id.option),withText("Second"))).perform(scrollTo(),click());
            await(scenario,m -> m.loadState().getValue()==CollaborationViewModel.LoadState.ERROR);
            onView(withText(R.string.collab_close_poll)).perform(scrollTo(),click());
            onView(withId(android.R.id.button1)).perform(click()); idle(scenario);
            onView(withId(R.id.feedback)).check(matches(withEffectiveVisibility(Visibility.GONE)));
            assertEquals("CLOSED",group(id).getJSONArray("polls").getJSONObject(0).getString("status"));
        } finally {release.countDown();}
    }
}
