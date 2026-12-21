package vn.edu.course.helloworld;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.SavedStateHandle;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class CollaborationViewModelTest {
    private CollaborationViewModel model;
    private SavedStateHandle saved;
    private FakeTransport transport;

    @Before public void setUp() throws Exception {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override public void executeOnDiskIO(Runnable run) { run.run(); }
            @Override public void postToMainThread(Runnable run) { run.run(); }
            @Override public boolean isMainThread() { return true; }
        });
        transport = new FakeTransport();
        replace(new SavedStateHandle());
        model.requestSpace(42); model.useSharedSession("7", transport);
        transport.requests.clear();
    }
    @After public void tearDown() { model.onCleared(); ArchTaskExecutor.getInstance().setDelegate(null); }
    private void replace(SavedStateHandle state) {
        if (model != null) model.onCleared();
        saved = state;
        model = new CollaborationViewModel(state, new InlineExecutor(), Runnable::run);
    }
    private Map<String,Object> snapshot() {
        Map<String,Object> map = new HashMap<>();
        for (String key : saved.keys()) map.put(key, saved.get(key));
        return map;
    }
    private CollaborationUiEvent lastEvent() {
        List<CollaborationUiEvent> events = model.events().getValue();
        return events.get(events.size() - 1);
    }
    @Test public void submitAndReloadUseRepositoryWithoutActivityCallbacks() throws Exception {
        JSONObject body = new JSONObject().put("title", "Báo cáo").put("messageId", 9).put("requestId", "request-123");
        model.submitGroupForm("POST", "/tasks/from-message", body);
        assertEquals(List.of("POST /collaboration/groups/42/tasks/from-message", "GET /collaboration/groups/42"), transport.requests);
        assertSame(body, transport.lastBody);
        assertEquals("UniSpace", model.group().getString("name"));
        assertEquals(R.string.collab_task_saved, lastEvent().text.resource);
    }
    @Test public void sharedSessionLoadsCapabilitiesWithoutSeparateLogin() {
        replace(new SavedStateHandle());
        model.useSharedSession("7", transport);
        assertTrue(model.signedIn()); assertTrue(model.usingSharedSession());
        assertTrue(model.unispaceEnabled()); assertTrue(model.realtimeEnabled());
        assertEquals(List.of("GET /collaboration/groups/capabilities", "GET /collaboration/groups"), transport.requests);
    }
    @Test public void unauthorizedSaveClearsStateAndPreservesErrorCode() throws Exception {
        transport.failure = new CollaborationApi.ApiException(401, "INVALID_REFRESH_TOKEN", "Backend private detail", null);
        model.submitGroupForm("POST", "/tasks", new JSONObject());
        assertFalse(model.signedIn()); assertNull(model.group()); assertNull(model.draft());
        assertEquals(R.string.collab_session_expired, lastEvent().text.resource);
        assertEquals("INVALID_REFRESH_TOKEN", lastEvent().text.code);
    }
    @Test public void realtimeRefreshCollapsesChangesDuringMutation() throws Exception {
        transport.duringMutation = () -> { model.refreshRealtimeGroup(42); model.refreshRealtimeGroup(42); model.refreshRealtimeGroup(99); };
        model.mutateGroup("PUT", "/tasks/1/status", new JSONObject(), false);
        assertEquals(List.of("PUT /collaboration/groups/42/tasks/1/status", "GET /collaboration/groups/42", "GET /collaboration/groups/42"), transport.requests);
    }
    @Test public void revokedRestAccessDropsSpaceAndReloadsMembership() {
        transport.groupFailure = new CollaborationApi.ApiException(404, "GROUP_NOT_FOUND", "Backend detail", null);
        transport.listed = false;
        model.refreshRealtimeGroup(42);
        assertNull(model.group());
        assertEquals(R.string.collab_not_found, lastEvent().text.resource);
    }
    @Test public void sharedRefreshFailureUsesLocalizedSessionError() {
        replace(new SavedStateHandle());
        model.useSharedSession("7", (method,path,body) -> { throw new ZoloApi.ApiException(401, "INVALID_REFRESH_TOKEN", "Backend detail"); });
        assertFalse(model.signedIn()); assertNull(model.group());
        assertEquals("INVALID_REFRESH_TOKEN", lastEvent().text.code);
        assertEquals(R.string.collab_session_expired, lastEvent().text.resource);
    }
    @Test public void requestedSourceCreatesDraftOnceThroughSharedTransport() {
        replace(new SavedStateHandle());
        model.requestSpace(42); model.requestMessage(42, 9); model.useSharedSession("7", transport);
        assertEquals(9, model.taskSource().optLong("id"));
        assertEquals(9, model.draft().optLong("sourceId"));
        assertNotNull(model.taskRequestId());
        String requestId = model.taskRequestId();
        model.openGroup(42);
        assertEquals(requestId, model.taskRequestId());
        model.endSharedSession(); assertNull(model.draft()); assertNull(model.taskSource());
    }
    @Test public void pollDraftRestoresAfterNewViewModelWithoutAutomaticWrite() {
        model.startPollDraft(); model.updateDraft("question", "Keep my question");
        model.updateDraft("options", "First\nSecond\nThird");
        replace(new SavedStateHandle(snapshot()));
        transport.requests.clear(); model.useSharedSession("7", transport);
        assertEquals("Keep my question", model.draft().optString("question"));
        assertEquals("First\nSecond\nThird", model.draft().optString("options"));
        assertTrue(transport.requests.stream().noneMatch(path -> path.startsWith("POST")));
        assertEquals(42, model.group().optLong("id"));
    }
    @Test public void smartTaskDraftRetainsSourceAssigneeDateAndRequestIdAcrossProcessRestore() throws Exception {
        replace(new SavedStateHandle()); model.requestSpace(42); model.requestMessage(42, 9); model.useSharedSession("7", transport);
        model.updateDraft("title", "Edited draft"); model.updateDraft("description", "My description");
        model.updateDraft("assigneeId", 8L); model.updateDraft("dueDate", "2030-12-31");
        String requestId = model.taskRequestId();
        replace(new SavedStateHandle(snapshot())); transport.requests.clear(); model.useSharedSession("7", transport);
        JSONObject draft = model.draft();
        assertEquals("Edited draft", draft.optString("title")); assertEquals("My description", draft.optString("description"));
        assertEquals(8, draft.optLong("assigneeId")); assertEquals("2030-12-31", draft.optString("dueDate"));
        assertEquals(requestId, draft.optString("requestId")); assertEquals(requestId, model.taskRequestId());
        assertEquals(9, draft.optLong("sourceId"));
        assertTrue(transport.requests.stream().noneMatch(path -> path.startsWith("POST")));
    }
    @Test public void pendingEventSurvivesRestoreButAcknowledgedEventDoesNotReplay() throws Exception {
        transport.failure = new CollaborationApi.ApiException(403, "NOT_A_MEMBER", "Backend detail", null);
        model.submitGroupForm("POST", "/tasks", new JSONObject());
        long id = lastEvent().id;
        replace(new SavedStateHandle(snapshot()));
        assertEquals(id, lastEvent().id); assertEquals("NOT_A_MEMBER", lastEvent().text.code);
        model.acknowledgeEvent(id); assertTrue(model.events().getValue().isEmpty());
        replace(new SavedStateHandle(snapshot())); assertTrue(model.events().getValue().isEmpty());
    }
    @Test public void returnedJsonCannotMutateBusinessState() throws Exception {
        model.group().put("name", "Changed outside");
        model.groups().put(new JSONObject().put("id", 99));
        assertEquals("UniSpace", model.group().optString("name")); assertEquals(1, model.groups().length());
    }
    @Test public void switchingAccountDiscardsPrivateDraftAndEvents() {
        model.startPollDraft(); model.updateDraft("question", "Private draft");
        model.useSharedSession("8", transport);
        assertNull(model.draft()); assertTrue(model.events().getValue().isEmpty());
    }
    @Test public void interruptedNormalSaveDoesNotAutomaticallySubmitOnRestore() {
        model.startPollDraft(); model.updateDraft("question", "Draft");
        Map<String,Object> restored = snapshot(); restored.put("collab.saving", true);
        replace(new SavedStateHandle(restored)); transport.requests.clear(); model.useSharedSession("7", transport);
        assertTrue(model.interruptedSave()); assertFalse(Boolean.TRUE.equals(model.busy().getValue()));
        model.submitGroupForm("POST", "/polls", new JSONObject());
        assertTrue(transport.requests.stream().noneMatch(path -> path.startsWith("POST")));
        assertEquals("Draft", model.draft().optString("question"));
    }
    @Test public void successfulWriteThenFailedReloadDoesNotKeepResubmittableDraft() throws Exception {
        model.startTaskDraft(null, null); transport.groupFailure = new CollaborationApi.ApiException(503, "TEMPORARY_ERROR", "Backend detail", null);
        model.submitGroupForm("POST", "/tasks", new JSONObject().put("title", "Saved"));
        assertNull(model.draft()); assertEquals(1, transport.requests.stream().filter(path -> path.startsWith("POST")).count());
        assertEquals(R.string.collab_server_error, lastEvent().text.resource);
    }

    @Test public void sourceRequestRemainsRestorableWhileItsReadIsInFlight() {
        replace(new SavedStateHandle());
        java.util.concurrent.atomic.AtomicReference<Map<String,Object>> inFlight = new java.util.concurrent.atomic.AtomicReference<>();
        transport.onSourceRead = () -> inFlight.set(snapshot());
        model.requestSpace(42); model.requestMessage(42, 9); model.useSharedSession("7", transport);
        transport.onSourceRead = null;
        replace(new SavedStateHandle(inFlight.get()));
        model.useSharedSession("7", transport);
        assertEquals(9, model.draft().optLong("sourceId"));
        assertNotNull(model.taskRequestId());
    }
    @Test public void queuedNetworkWorkIsDiscardedAfterSessionEnds() {
        model.onCleared();
        List<Runnable> pending = new ArrayList<>();
        model = new CollaborationViewModel(new SavedStateHandle(), new InlineExecutor() {
            @Override public void execute(Runnable runnable) { pending.add(runnable); }
        }, Runnable::run);
        transport.requests.clear();
        model.useSharedSession("7", transport);
        assertTrue(Boolean.TRUE.equals(model.busy().getValue()));
        model.endSharedSession();
        pending.get(0).run();
        assertTrue(transport.requests.isEmpty());
        assertFalse(model.signedIn());
    }

    @Test public void restoredSourceEventReloadsAuthorizedDataAndClosedPreviewDoesNotReplay() {
        model.viewSourceMessage(9);
        replace(new SavedStateHandle(snapshot()));
        assertFalse(lastEvent().payload.contains("Source text"));
        transport.sourceContent = "Updated source";
        model.useSharedSession("7", transport);
        CollaborationUiEvent source = lastEvent();
        model.openAuxiliary(source); model.acknowledgeEvent(source.id);
        assertTrue(model.auxiliary().optString("payload").contains("Updated source"));
        model.closeAuxiliary();
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport);
        assertNull(model.auxiliary()); assertTrue(model.events().getValue().isEmpty());
    }
    @Test public void friendPickerReloadsServerListInsteadOfSavingItInState() {
        model.pickFriend();
        CollaborationUiEvent event = lastEvent();
        model.openAuxiliary(event); model.acknowledgeEvent(event.id);
        assertFalse(snapshot().toString().contains("Private friend"));
        transport.friendName = "Updated friend";
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport);
        assertTrue(model.auxiliary().optString("payload").contains("Updated friend"));
    }

    @Test public void interruptedSmartActionRequiresExplicitRetryAndKeepsItsRequestId() throws Exception {
        replace(new SavedStateHandle()); model.requestSpace(42); model.requestMessage(42, 9); model.useSharedSession("7", transport);
        String requestId = model.taskRequestId();
        Map<String,Object> restored = snapshot(); restored.put("collab.saving", true);
        replace(new SavedStateHandle(restored)); transport.requests.clear(); model.useSharedSession("7", transport);
        assertTrue(model.interruptedSave());
        assertTrue(transport.requests.stream().noneMatch(path -> path.startsWith("POST")));
        model.submitGroupForm("POST", "/tasks/from-message", new JSONObject().put("messageId", 9).put("requestId", model.draft().optString("requestId")));
        assertEquals(requestId, transport.lastBody.optString("requestId"));
        assertEquals(1, transport.requests.stream().filter(path -> path.startsWith("POST")).count());
        assertNull(model.draft());
    }
    @Test public void closingSourcePreviewWhileReloadingDoesNotReopenItOnLateReply() {
        model.viewSourceMessage(9);
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport);
        transport.onSourceRead = model::closeAuxiliary;
        CollaborationUiEvent event = lastEvent();
        model.openAuxiliary(event); model.acknowledgeEvent(event.id);
        assertNull(model.auxiliary());
        transport.onSourceRead = null;
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport);
        assertNull(model.auxiliary());
    }

    @Test public void pickerRestoresUncommittedDateAndCancelDoesNotChangeDraft() throws Exception {
        model.startTaskDraft(null, null); model.updateDraft("dueDate", "2090-01-02");
        model.openDatePicker("2090-01-02"); model.selectPickerDate("2091-03-04");
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport);
        assertEquals("2091-03-04", model.datePicker().optString("date"));
        assertEquals("2090-01-02", model.draft().optString("dueDate"));
        model.cancelDatePicker(); assertEquals("2090-01-02", model.draft().optString("dueDate"));
        model.openDatePicker("2091-03-04"); assertTrue(model.acceptPickerDate());
        assertEquals("2091-03-04", model.draft().optString("dueDate")); assertNull(model.datePicker());
    }
    @Test public void pickerRejectsPastDateAndIsDroppedWithDraftAndSession() {
        model.startTaskDraft(null, null); model.openDatePicker("1900-01-01");
        assertFalse(model.acceptPickerDate()); assertEquals("", model.draft().optString("dueDate"));
        model.cancelDraft(); assertNull(model.datePicker());
        model.startTaskDraft(null, null); model.openDatePicker("2090-01-01");
        model.useSharedSession("different-session", transport); assertNull(model.datePicker()); assertNull(model.draft());
    }
    @Test public void closeConfirmationSurvivesProcessRestoreWithoutWritesAndConsumesOnce() {
        model.requestConfirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11);
        assertNotNull(model.confirmation());
        replace(new SavedStateHandle(snapshot())); transport.requests.clear(); model.useSharedSession("7", transport);
        assertNotNull(model.confirmation()); assertTrue(transport.requests.stream().allMatch(p -> p.startsWith("GET")));
        model.acceptConfirmation(); model.acceptConfirmation();
        assertEquals(1, transport.requests.stream().filter(p -> p.equals("POST /collaboration/groups/42/polls/11/close")).count());
        assertNull(model.confirmation());
    }
    @Test public void confirmationCancelNavigationSessionAndRevokedPermissionNeverMutate() {
        model.requestConfirmation(CollaborationViewModel.Confirmation.REMOVE_MEMBER, 8); model.cancelConfirmation(); model.acceptConfirmation();
        assertTrue(transport.requests.isEmpty());
        model.requestConfirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11); model.requestSpace(99); assertNull(model.confirmation());
        model.requestSpace(42); model.requestConfirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11);
        transport.pollCanClose = false; model.openGroup(42); model.acceptConfirmation();
        assertTrue(transport.requests.stream().allMatch(p -> p.startsWith("GET")));
        transport.pollCanClose = true; model.requestConfirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, 11);
        model.useSharedSession("new-session", transport); assertNull(model.confirmation());
    }
    @Test public void memberAndLeaveConfirmationsRetainTheirTarget() {
        model.requestConfirmation(CollaborationViewModel.Confirmation.REMOVE_MEMBER, 8);
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport); model.acceptConfirmation();
        assertEquals(1, transport.requests.stream().filter(p -> p.equals("DELETE /collaboration/groups/42/members/8")).count());
        transport.ownerId = 8; model.openGroup(42);
        model.requestConfirmation(CollaborationViewModel.Confirmation.LEAVE_GROUP, 7);
        replace(new SavedStateHandle(snapshot())); model.useSharedSession("7", transport); model.acceptConfirmation(); model.acceptConfirmation();
        assertEquals(1, transport.requests.stream().filter(p -> p.equals("DELETE /collaboration/groups/42/members/7")).count());
    }

    private static final class FakeTransport implements CollaborationApi.AuthenticatedTransport {
        final List<String> requests = new ArrayList<>();
        JSONObject lastBody;
        CollaborationApi.ApiException failure, groupFailure;
        Runnable duringMutation, onSourceRead;
        boolean listed = true, pollCanClose = true;
        long ownerId = 7;
        String sourceContent = "Source text", friendName = "Private friend";
        @Override public Object send(String method, String path, JSONObject body) throws java.io.IOException, org.json.JSONException {
            requests.add(method + " " + path);
            if (failure != null) throw failure;
            if (path.endsWith("/capabilities")) return new JSONObject().put("unispaceEnabled", true).put("realtimeEnabled", true);
            if (path.equals("/collaboration/groups")) return listed ? new JSONArray().put(new JSONObject().put("id", 42).put("enabled", true)) : new JSONArray();
            if (path.equals("/friends")) return new JSONArray().put(new JSONObject().put("id", 9).put("displayName", friendName));
            if (path.endsWith("/source-messages/9")) {
                if (onSourceRead != null) onSourceRead.run();
                return new JSONObject().put("id", 9).put("content", sourceContent).put("conversationId", 50).put("channelName", "General");
            }
            if (method.equals("GET") && groupFailure != null) throw groupFailure;
            if (!method.equals("GET")) { lastBody = body; if (duringMutation != null) duringMutation.run(); return new JSONObject(); }
            return new JSONObject().put("id", 42).put("name", "UniSpace").put("canCreateTask", true)
                    .put("userId", 7).put("ownerId", ownerId).put("role", "OWNER")
                    .put("polls", new JSONArray().put(new JSONObject().put("id", 11).put("status", "OPEN").put("canClose", pollCanClose)))
                    .put("members", new JSONArray().put(new JSONObject().put("id", 7).put("role", "OWNER"))
                            .put(new JSONObject().put("id", 8).put("role", "MEMBER").put("displayName", "Member Eight")));
        }
    }
    private static class InlineExecutor extends AbstractExecutorService {
        boolean shutdown;
        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() { shutdown(); return List.of(); }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return shutdown; }
        @Override public void execute(Runnable run) { run.run(); }
    }
}
