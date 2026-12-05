package vn.edu.course.helloworld;

import android.content.Context;
import android.widget.EditText;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;

/** Real REST + Activity recreation. Requires a disposable schema and the isolated review APK. */
@RunWith(AndroidJUnit4.class)
public class CollaborationArchitectureTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    @Before public void prepare() throws Exception {
        context = CollaborationTestEnvironment.requireFixture();
        systemDialogs = new EmulatorSystemDialogs();
        api = CollaborationTestEnvironment.login(context);
    }
    @After public void cleanup() {
        if (api != null) api.clearSession();
        if (context != null) CollaborationTestEnvironment.mode(context, "vi", false);
        if (systemDialogs != null) systemDialogs.close();
    }
    private long space() throws Exception {
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", "TV4 architecture " + System.nanoTime()));
        long id = space.getLong("id");
        api.authenticated("POST", path(id) + "/enable", null);
        return id;
    }
    private String path(long id) { return "/collaboration/groups/" + id; }
    private JSONObject group(long id) throws Exception { return (JSONObject) api.authenticated("GET", path(id), null); }
    private CollaborationViewModel model(CollaborationActivity activity) { return new ViewModelProvider(activity).get(CollaborationViewModel.class); }
    private void await(ActivityScenario<CollaborationActivity> scenario, Predicate<CollaborationViewModel> ready) throws Exception {
        for (int attempt = 0; attempt < 200; attempt++) {
            AtomicBoolean found = new AtomicBoolean();
            scenario.onActivity(activity -> found.set(ready.test(model(activity))));
            if (found.get()) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            Thread.sleep(100);
        }
        fail("Collaboration state did not become ready");
    }
    private void loaded(ActivityScenario<CollaborationActivity> scenario) throws Exception {
        await(scenario, model -> model.group() != null && !Boolean.TRUE.equals(model.busy().getValue()));
    }
    private void edit(int id, String text) {
        onView(allOf(withId(id), isAssignableFrom(EditText.class))).perform(replaceText(text));
        androidx.test.espresso.Espresso.closeSoftKeyboard();
    }
    @Test public void pollDraftSurvivesRecreationAndLanguageChangeAndSavesOnlyOnce() throws Exception {
        long id = space();
        try (ActivityScenario<CollaborationActivity> scenario = ActivityScenario.launch(CollaborationActivity.forSpace(context, id))) {
            loaded(scenario);
            onView(withText(R.string.collab_create_poll)).perform(scrollTo(), click());
            edit(R.id.question, "Keep this question"); edit(R.id.options, "First\nSecond\nThird");
            scenario.recreate();
            onView(allOf(withId(R.id.question), isAssignableFrom(EditText.class))).check(matches(withText("Keep this question")));
            onView(allOf(withId(R.id.options), isAssignableFrom(EditText.class))).check(matches(withText("First\nSecond\nThird")));
            assertEquals(0, group(id).getJSONArray("polls").length());
            CollaborationTestEnvironment.mode(context, "en", true);
            await(scenario, model -> model.draft() != null);
            onView(withId(android.R.id.button1)).check(matches(withText("Save"))).perform(click());
            await(scenario, model -> model.draft() == null && !Boolean.TRUE.equals(model.busy().getValue()));
            assertEquals(1, group(id).getJSONArray("polls").length());
            scenario.recreate(); loaded(scenario);
            scenario.onActivity(activity -> { assertNull(model(activity).draft()); assertTrue(model(activity).events().getValue().isEmpty()); });
        }
    }
    @Test public void taskDraftRetainsDescriptionAssigneeAndDateAcrossRecreation() throws Exception {
        long id = space();
        try (ActivityScenario<CollaborationActivity> scenario = ActivityScenario.launch(CollaborationActivity.forSpace(context, id))) {
            loaded(scenario);
            onView(withText(R.string.collab_create_task)).perform(scrollTo(), click());
            edit(R.id.title, "Task draft"); edit(R.id.description, "Keep this description");
            onView(withId(R.id.assignee)).perform(scrollTo(), click());
            onView(withText("Minh Nguyễn")).perform(click());
            onView(withId(R.id.dueDate)).perform(scrollTo(), click());
            onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(
                    hasDescendant(isAssignableFrom(android.widget.DatePicker.class)))).perform(click());
            AtomicReference<JSONObject> before = new AtomicReference<>();
            scenario.onActivity(activity -> before.set(model(activity).draft()));
            scenario.recreate();
            scenario.onActivity(activity -> {
                JSONObject draft = model(activity).draft();
                assertEquals("Task draft", draft.optString("title"));
                assertEquals("Keep this description", draft.optString("description"));
                assertEquals(before.get().optLong("assigneeId"), draft.optLong("assigneeId"));
                assertEquals(before.get().optString("dueDate"), draft.optString("dueDate"));
            });
            assertEquals(0, group(id).getJSONArray("tasks").length());
            onView(withId(android.R.id.button1)).perform(click());
            await(scenario, model -> model.draft() == null && !Boolean.TRUE.equals(model.busy().getValue()));
            JSONObject task = group(id).getJSONArray("tasks").getJSONObject(0);
            assertEquals(before.get().optString("dueDate"), task.optString("dueDate"));
            assertEquals(before.get().optLong("assigneeId"), task.optLong("assigneeId"));
        }
    }
    @Test public void smartActionKeepsRequestIdAndSourceAndDoesNotReplayHandledSourceDialog() throws Exception {
        long id = space();
        JSONObject detail = (JSONObject) api.authenticated("GET", "/spaces/" + id, null);
        long conversation = detail.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        JSONObject source = (JSONObject) api.authenticated("POST", "/conversations/" + conversation + "/messages", new JSONObject().put("content", "Prepare a report"));
        try (ActivityScenario<CollaborationActivity> scenario = ActivityScenario.launch(CollaborationActivity.forMessage(context, id, source.getLong("id")))) {
            await(scenario, model -> model.draft() != null && !Boolean.TRUE.equals(model.busy().getValue()));
            AtomicReference<JSONObject> before = new AtomicReference<>();
            scenario.onActivity(activity -> before.set(model(activity).draft()));
            edit(R.id.title, "Edited source task"); scenario.recreate();
            scenario.onActivity(activity -> {
                assertEquals(before.get().optString("requestId"), model(activity).draft().optString("requestId"));
                assertEquals(source.optLong("id"), model(activity).draft().optLong("sourceId"));
            });
            assertEquals(0, group(id).getJSONArray("tasks").length());
            onView(withId(android.R.id.button1)).perform(click());
            await(scenario, model -> model.draft() == null && !Boolean.TRUE.equals(model.busy().getValue()));
            JSONObject body = new JSONObject().put("messageId", source.getLong("id")).put("requestId", before.get().optString("requestId"))
                    .put("title", "Edited source task").put("description", before.get().optString("description"))
                    .put("dueDate", JSONObject.NULL).put("assigneeId", JSONObject.NULL);
            api.authenticated("POST", path(id) + "/tasks/from-message", body);
            JSONArray tasks = group(id).getJSONArray("tasks");
            assertEquals(1, tasks.length()); assertEquals(source.getLong("id"), tasks.getJSONObject(0).getLong("sourceMessageId"));
            onView(withText(R.string.collab_view_source)).perform(scrollTo(), click());
            await(scenario, model -> model.auxiliary() != null && model.events().getValue().isEmpty());
            onView(withId(android.R.id.button2)).perform(click());
            scenario.recreate();
            scenario.onActivity(activity -> { assertNull(model(activity).auxiliary()); assertTrue(model(activity).events().getValue().isEmpty()); });
        }
    }
}
