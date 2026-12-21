package vn.edu.course.helloworld;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.util.Base64;
import android.widget.EditText;
import androidx.appcompat.app.AlertDialog;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import static org.junit.Assert.*;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;

/** Real Activity recreation + real dialogs against an isolated loopback REST double. */
@RunWith(AndroidJUnit4.class)
public class CollaborationDialogRotationTest {
    private Context context;
    private CollaborationDialogFixture fixture;
    private ActivityScenario<CollaborationActivity> screen;
    private LocalDate first, second;
    @Before public void prepare() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertTrue("Requires isolated review APK", context.getPackageName().endsWith(".tv4review"));
        assertEquals("http://127.0.0.1:38888/api/v1", UiUtils.apiUrl(context));
        CollaborationTestEnvironment.mode(context, "en", false);
        fixture = new CollaborationDialogFixture();
        session("rotation-session");
        first = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(10); second = first.plusDays(5);
    }
    private void session(String session) throws Exception {
        ZoloApi api = ZoloApi.get(context); api.clearSession();
        String payload = new JSONObject().put("sub", 7).put("sid", session).toString();
        new SecureSessionStore(context).save("test." + Base64.encodeToString(payload.getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP) + ".fixture", "unused-fixture-refresh");
        assertTrue(api.switchAccount("7"));
    }
    @After public void cleanup() throws Exception {
        if (screen != null) screen.close();
        if (context != null) ZoloApi.get(context).clearSession();
        if (fixture != null) fixture.close();
    }
    private CollaborationViewModel model(CollaborationActivity activity) { return new ViewModelProvider(activity).get(CollaborationViewModel.class); }
    private void launch() throws Exception { launch(CollaborationActivity.forSpace(context, 42)); }
    private void launch(Intent intent) throws Exception { screen = ActivityScenario.launch(intent); ready(m -> m.group() != null && !Boolean.TRUE.equals(m.busy().getValue())); }
    private void ready(Predicate<CollaborationViewModel> test) throws Exception {
        for (int i = 0; i < 150; i++) {
            AtomicBoolean done = new AtomicBoolean(); screen.onActivity(a -> done.set(test.test(model(a))));
            if (done.get()) return; Thread.sleep(100);
        }
        AtomicReference<String> state = new AtomicReference<>();
        screen.onActivity(a -> {
            AlertDialog form = dialog(a, "draftDialog");
            EditText title = form == null ? null : form.findViewById(R.id.title);
            android.widget.TextView error = form == null ? null : form.findViewById(R.id.error);
            state.set("busy=" + model(a).busy().getValue() + "; draft=" + model(a).draft()
                    + "; visibleTitle=" + (title == null ? null : title.getText())
                    + "; error=" + (error == null ? null : error.getText()) + "; writes=" + fixture.writes);
        });
        fail("Fixture state did not settle: " + state.get());
    }
    @SuppressWarnings("unchecked") private <T> T dialog(CollaborationActivity activity, String name) {
        try { java.lang.reflect.Field field = CollaborationActivity.class.getDeclaredField(name); field.setAccessible(true); return (T) field.get(activity); }
        catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
    private void edit(int id, String value) { onView(allOf(withId(id), isAssignableFrom(EditText.class))).perform(replaceText(value), androidx.test.espresso.action.ViewActions.closeSoftKeyboard()); }
    private void beginTask() {
        onView(withText(R.string.collab_create_task)).perform(scrollTo(), click());
        edit(R.id.title, "Keep title"); edit(R.id.description, "Keep description");
        onView(withId(R.id.assignee)).perform(scrollTo(), click()); onView(withText("Member Eight")).perform(click());
    }
    private void openPicker(LocalDate date) {
        AtomicReference<android.view.View> decor = new AtomicReference<>();
        screen.onActivity(a -> { AlertDialog form = dialog(a, "draftDialog"); assertTrue(form.isShowing()); decor.set(form.getWindow().getDecorView()); });
        onView(withId(R.id.dueDate)).inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(org.hamcrest.Matchers.is(decor.get())))
                .perform(scrollTo(), click());
        screen.onActivity(a -> { DatePickerDialog picker = dialog(a, "dueDateDialog"); assertTrue(picker.isShowing()); picker.getDatePicker().updateDate(date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth()); });
    }
    private void pickerButton(int button) { screen.onActivity(a -> { DatePickerDialog picker = dialog(a, "dueDateDialog"); picker.getButton(button).performClick(); }); }
    private void saveForm() throws Exception {
        androidx.test.espresso.Espresso.closeSoftKeyboard();
        AtomicReference<android.view.View> decor = new AtomicReference<>();
        android.graphics.Rect previous = null;
        int stable = 0;
        for (int i = 0; i < 60 && stable < 5; i++) {
            AtomicReference<android.graphics.Rect> bounds = new AtomicReference<>();
            AtomicBoolean focused = new AtomicBoolean();
            screen.onActivity(a -> {
                AlertDialog form = dialog(a, "draftDialog"); assertNotNull(form);
                android.view.View root = form.getWindow().getDecorView(); decor.set(root);
                android.view.View save = form.getButton(AlertDialog.BUTTON_POSITIVE);
                int[] location = new int[2]; save.getLocationOnScreen(location);
                bounds.set(new android.graphics.Rect(location[0], location[1], location[0] + save.getWidth(), location[1] + save.getHeight()));
                focused.set(root.hasWindowFocus() && save.isEnabled() && !root.isLayoutRequested());
            });
            stable = focused.get() && bounds.get().equals(previous) ? stable + 1 : 0;
            previous = bounds.get(); Thread.sleep(100);
        }
        assertEquals("Wait for the restored form/IME transition before touching Save", 5, stable);
        onView(withId(android.R.id.button1)).inRoot(androidx.test.espresso.matcher.RootMatchers.withDecorView(org.hamcrest.Matchers.is(decor.get()))).perform(click());
    }
    private void checkDraft(String date) {
        screen.onActivity(a -> {
            JSONObject draft = model(a).draft(); assertNotNull(draft);
            assertEquals("Keep title", draft.optString("title")); assertEquals("Keep description", draft.optString("description"));
            assertEquals(8, draft.optLong("assigneeId")); assertEquals(date, draft.optString("dueDate"));
            AlertDialog form = dialog(a, "draftDialog");
            assertEquals("Keep title", ((EditText)form.findViewById(R.id.title)).getText().toString());
            assertEquals("Keep description", ((EditText)form.findViewById(R.id.description)).getText().toString());
            android.widget.TextView dateButton = form.findViewById(R.id.dueDate);
            String expected = date.isEmpty() ? a.getString(R.string.collab_due_date)
                    : a.getString(R.string.collab_due_date_value, LocalDate.parse(date).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")));
            assertEquals(expected, dateButton.getText().toString());
        });
    }
    @Test public void unconfirmedPickerSurvivesThreeRecreationsCancelAndBack() throws Exception {
        launch(); beginTask(); openPicker(first); pickerButton(DatePickerDialog.BUTTON_POSITIVE); checkDraft(first.toString());
        openPicker(second);
        for (int i = 0; i < 3; i++) {
            AtomicReference<DatePickerDialog> old = new AtomicReference<>(); screen.onActivity(a -> old.set(dialog(a, "dueDateDialog")));
            screen.recreate();
            screen.onActivity(a -> {
                DatePickerDialog picker = dialog(a, "dueDateDialog"); assertNotNull(picker); assertTrue(picker.isShowing());
                assertNotSame(old.get(), picker); assertFalse("Old dialog must be detached", old.get().isShowing());
                assertEquals(second.getYear(), picker.getDatePicker().getYear()); assertEquals(second.getMonthValue() - 1, picker.getDatePicker().getMonth());
                assertEquals(second.getDayOfMonth(), picker.getDatePicker().getDayOfMonth());
            });
            // AmbiguousViewMatcherException would detect multiple DatePicker windows.
            onView(isAssignableFrom(android.widget.DatePicker.class)).check((view, error) -> { if (error != null) throw error; });
            checkDraft(first.toString());
        }
        pickerButton(DatePickerDialog.BUTTON_NEGATIVE); checkDraft(first.toString());
        openPicker(second); androidx.test.espresso.Espresso.pressBack(); checkDraft(first.toString());
        screen.recreate(); screen.onActivity(a -> assertNull(dialog(a, "dueDateDialog")));
        assertEquals(0, fixture.totalWrites());
    }
    @Test public void pickerOkCommitsOnlyChosenDateAndTaskSavesOnce() throws Exception {
        launch(); beginTask(); openPicker(second); screen.recreate(); checkDraft("");
        pickerButton(DatePickerDialog.BUTTON_POSITIVE); checkDraft(second.toString());
        screen.recreate(); checkDraft(second.toString());
        assertEquals(0, fixture.totalWrites());
        saveForm(); ready(m -> m.draft() == null && !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("POST", "/collaboration/groups/42/tasks"));
        screen.onActivity(a -> assertEquals(second.toString(), model(a).group().optJSONArray("tasks").optJSONObject(0).optString("dueDate")));
    }
    private void confirmation(CollaborationViewModel.Confirmation action, long id) {
        screen.onActivity(a -> model(a).requestConfirmation(action, id));
    }
    private void assertPending(CollaborationViewModel.Confirmation action, long target) {
        screen.onActivity(a -> {
            AlertDialog dialog = dialog(a, "confirmationDialog"); assertNotNull(dialog); assertTrue(dialog.isShowing());
            assertEquals(action.name(), model(a).confirmation().optString("action")); assertEquals(target, model(a).confirmation().optLong("targetId"));
        });
    }
    private void acceptTwice() {
        screen.onActivity(a -> { AlertDialog confirm = dialog(a, "confirmationDialog"); android.widget.Button button = confirm.getButton(AlertDialog.BUTTON_POSITIVE); button.performClick(); button.performClick(); });
    }
    @Test public void closePollRestoresCancelsAndConfirmsExactlyOnce() throws Exception {
        launch(); onView(withId(R.id.closePoll)).perform(scrollTo(), click());
        screen.recreate(); assertPending(CollaborationViewModel.Confirmation.CLOSE_POLL, 11); assertEquals(0, fixture.totalWrites());
        screen.onActivity(a -> { AlertDialog dialog = dialog(a, "confirmationDialog"); dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); });
        screen.recreate(); screen.onActivity(a -> assertNull(model(a).confirmation())); assertEquals(0, fixture.totalWrites());
        confirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11); screen.recreate(); acceptTwice(); ready(m -> !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("POST", "/collaboration/groups/42/polls/11/close"));
    }
    @Test public void removeMemberRestoresNameAndBackCancelsWithoutMutating() throws Exception {
        launch(); confirmation(CollaborationViewModel.Confirmation.REMOVE_MEMBER, 8); screen.recreate();
        assertPending(CollaborationViewModel.Confirmation.REMOVE_MEMBER, 8);
        screen.onActivity(a -> {
            AlertDialog confirm = dialog(a, "confirmationDialog");
            android.widget.TextView title = confirm.findViewById(androidx.appcompat.R.id.alertTitle);
            assertEquals(a.getString(R.string.collab_remove_member_confirm, "Member Eight"), title.getText().toString());
        });
        androidx.test.espresso.Espresso.pressBack(); screen.recreate(); screen.onActivity(a -> assertNull(model(a).confirmation())); assertEquals(0, fixture.totalWrites());
        confirmation(CollaborationViewModel.Confirmation.REMOVE_MEMBER, 8); screen.recreate(); acceptTwice(); ready(m -> !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("DELETE", "/collaboration/groups/42/members/8"));
    }
    @Test public void leaveGroupRestoresCancelsAndLeavesOnlyAfterConfirm() throws Exception {
        fixture.owner = 8; launch(); confirmation(CollaborationViewModel.Confirmation.LEAVE_GROUP, 7); screen.recreate();
        assertPending(CollaborationViewModel.Confirmation.LEAVE_GROUP, 7); assertEquals(0, fixture.totalWrites());
        screen.onActivity(a -> { AlertDialog dialog = dialog(a, "confirmationDialog"); dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); });
        confirmation(CollaborationViewModel.Confirmation.LEAVE_GROUP, 7); screen.recreate(); acceptTwice(); ready(m -> m.group() == null && !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("DELETE", "/collaboration/groups/42/members/7"));
    }
    @Test public void navigationAndNewLoginDiscardPendingActionWithoutLosingUnrelatedDraft() throws Exception {
        launch(); beginTask(); confirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11); screen.recreate();
        assertPending(CollaborationViewModel.Confirmation.CLOSE_POLL, 11);
        screen.onActivity(a -> { AlertDialog dialog = dialog(a,"confirmationDialog"); dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); }); checkDraft("");
        screen.onActivity(a -> model(a).backToGroups()); screen.recreate();
        screen.onActivity(a -> assertNull(model(a).confirmation()));
        screen.onActivity(a -> model(a).openGroup(42)); ready(m -> m.group() != null && !Boolean.TRUE.equals(m.busy().getValue()));
        confirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11);
        session("second-login"); screen.recreate(); ready(m -> !Boolean.TRUE.equals(m.busy().getValue()));
        screen.onActivity(a -> { assertNull(model(a).confirmation()); assertNull(model(a).draft()); }); assertEquals(0, fixture.totalWrites());
    }
    @Test public void pollDraftVoteAndChangeVoteRemainFunctional() throws Exception {
        launch(); onView(withText(R.string.collab_create_poll)).perform(scrollTo(), click());
        edit(R.id.question, "New poll"); edit(R.id.options, "One\nTwo"); screen.recreate();
        onView(allOf(withId(R.id.question), isAssignableFrom(EditText.class))).check((v,e) -> { if(e!=null) throw e; assertEquals("New poll", ((EditText)v).getText().toString()); });
        saveForm(); ready(m -> m.draft() == null && !Boolean.TRUE.equals(m.busy().getValue()));
        onView(withText("Option 1")).perform(scrollTo(), click()); ready(m -> !Boolean.TRUE.equals(m.busy().getValue()));
        onView(withText("Option 2")).perform(scrollTo(), click()); ready(m -> !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("POST", "/collaboration/groups/42/polls")); assertEquals(2, fixture.count("PUT", "/collaboration/groups/42/polls/11/vote"));
    }
    @Test public void smartActionDraftRetainsSourceAndRequestIdThenSavesAndEdits() throws Exception {
        launch(CollaborationActivity.forMessage(context,42,9)); ready(m -> m.draft() != null && !Boolean.TRUE.equals(m.busy().getValue()));
        AtomicReference<String> request = new AtomicReference<>(); screen.onActivity(a -> request.set(model(a).draft().optString("requestId")));
        edit(R.id.title,"Edited source task"); screen.recreate();
        screen.onActivity(a -> { assertEquals(9, model(a).draft().optLong("sourceId")); assertEquals(request.get(), model(a).draft().optString("requestId")); });
        saveForm(); ready(m -> m.draft() == null && !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("POST", "/collaboration/groups/42/tasks/from-message"));
        onView(withText(R.string.collab_edit_task)).perform(scrollTo(), click()); edit(R.id.title,"Edited again"); screen.recreate();
        saveForm(); ready(m -> m.draft() == null && !Boolean.TRUE.equals(m.busy().getValue()));
        assertEquals(1, fixture.count("PUT", "/collaboration/groups/42/tasks/22"));
    }
}
