package vn.edu.course.helloworld;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns UI state. SavedState contains drafts/navigation/events, never sessions, sockets or server lists. */
public final class CollaborationViewModel extends ViewModel {
    enum Confirmation { CLOSE_POLL, LEAVE_GROUP, REMOVE_MEMBER }
    enum LoadState { IDLE, LOADING, READY, ERROR }
    private final ExecutorService executor;
    private final Executor main;
    private final SavedStateHandle saved;
    private final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
    private final MutableLiveData<Integer> screen = new MutableLiveData<>(0);
    private final MutableLiveData<LoadState> loadState = new MutableLiveData<>(LoadState.IDLE);
    private final MutableLiveData<List<CollaborationUiEvent>> events = new MutableLiveData<>(Collections.emptyList());
    private CollaborationRepository repository;
    private volatile boolean cleared;
    private volatile int sessionRevision;
    private long pendingRealtimeSpaceId;
    private boolean signedIn, unispaceEnabled, realtimeEnabled;
    private CollaborationUiText groupsError;
    private JSONArray groups = new JSONArray();
    private JSONObject group;
    private JSONObject auxiliaryData;
    private boolean auxiliaryRequested;

    public CollaborationViewModel(SavedStateHandle saved) {
        this(saved, Executors.newSingleThreadExecutor(), new Handler(Looper.getMainLooper())::post);
    }
    CollaborationViewModel(ExecutorService executor, Executor main) { this(new SavedStateHandle(), executor, main); }
    CollaborationViewModel(SavedStateHandle saved, ExecutorService executor, Executor main) {
        this.saved = saved; this.executor = executor; this.main = main;
        if (Boolean.TRUE.equals(saved.get("collab.saving"))) {
            saved.set("collab.interrupted", true); saved.set("collab.saving", false);
        }
        List<CollaborationUiEvent> restored = new ArrayList<>();
        JSONArray list = array(saved.get("collab.events"));
        for (int i = 0; i < list.length(); i++) restored.add(CollaborationUiEvent.from(list.optJSONObject(i)));
        events.setValue(Collections.unmodifiableList(restored));
    }
    LiveData<Boolean> busy() { return busy; }
    LiveData<Integer> screen() { return screen; }
    LiveData<LoadState> loadState() { return loadState; }
    LiveData<List<CollaborationUiEvent>> events() { return events; }
    boolean signedIn() { return signedIn; }
    boolean usingSharedSession() { return true; }
    boolean unispaceEnabled() { return unispaceEnabled; }
    boolean realtimeEnabled() { return realtimeEnabled; }
    CollaborationUiText groupsError() { return groupsError; }
    JSONObject group() { return group == null ? null : object(group.toString()); }
    JSONArray groups() { return array(groups.toString()); }
    JSONObject taskSource() { return nullableObject(saved.get("collab.source")); }
    String taskRequestId() { return saved.get("collab.request_id"); }
    JSONObject draft() { return nullableObject(saved.get("collab.draft")); }
    JSONObject datePicker() { return nullableObject(saved.get("collab.date_picker")); }
    JSONObject confirmation() { return nullableObject(saved.get("collab.confirmation")); }
    JSONObject auxiliary() { return saved.get("collab.auxiliary") == null || auxiliaryData == null ? null : object(auxiliaryData.toString()); }
    boolean interruptedSave() { return Boolean.TRUE.equals(saved.get("collab.interrupted")); }

    void setAuthenticatedTransport(CollaborationApi.AuthenticatedTransport transport) {
        repository = new CollaborationRepository(transport);
    }
    void useSharedSession(CollaborationApi.AuthenticatedTransport transport) { useSharedSession("shared", transport); }
    void useSharedSession(String account, CollaborationApi.AuthenticatedTransport transport) {
        String previous = saved.get("collab.account");
        if (previous != null && !previous.equals(account)) resetSession();
        saved.set("collab.account", account);
        setAuthenticatedTransport(transport);
        if (signedIn) return;
        signedIn = true; loadGroups(); redraw();
    }
    void endSharedSession() { resetSession(); redraw(); }
    private void resetSession() {
        sessionRevision++;
        signedIn = false; unispaceEnabled = false; realtimeEnabled = false;
        busy.setValue(false); loadState.setValue(LoadState.IDLE);
        cancelRealtimeRefresh(); groupsError = null; groups = new JSONArray(); group = null;
        auxiliaryData = null; auxiliaryRequested = false;
        for (String key : new String[]{"collab.selected", "collab.message_space", "collab.message_id",
                "collab.source", "collab.request_id", "collab.draft", "collab.auxiliary", "collab.saving", "collab.interrupted",
                "collab.date_picker", "collab.confirmation"}) saved.remove(key);
        events.setValue(Collections.emptyList()); persistEvents();
    }
    void loadGroups() {
        if (isBusy()) return;
        groupsError = null;
        run(() -> {
            try {
                JSONObject capabilities = repository.capabilities();
                JSONArray result = repository.groups();
                return () -> {
                    unispaceEnabled = capabilities.optBoolean("unispaceEnabled");
                    realtimeEnabled = capabilities.optBoolean("realtimeEnabled");
                    groups = result; group = null; openRequestedSpace();
                };
            } catch (CollaborationApi.ApiException error) {
                if (error.status == 401) throw error;
                return () -> { groupsError = CollaborationUiText.failure(error); loadState.setValue(LoadState.ERROR); };
            } catch (java.io.IOException | JSONException error) {
                return () -> { groupsError = CollaborationUiText.failure(error); loadState.setValue(LoadState.ERROR); };
            }
        });
    }
    void requestSpace(long id) {
        if (id > 0) {
            if (id != number("collab.selected")) dismissTransientDialogs();
            saved.set("collab.selected", id);
        }
    }
    void requestMessage(long spaceId, long messageId) {
        if (spaceId > 0 && messageId > 0 && draft() == null) {
            saved.set("collab.message_space", spaceId); saved.set("collab.message_id", messageId);
        }
    }
    private long number(String key) { Number value = saved.get(key); return value == null ? 0 : value.longValue(); }
    private void openRequestedSpace() {
        long id = number("collab.selected");
        if (id == 0) return;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject item = groups.optJSONObject(i);
            if (item != null && item.optLong("id") == id) {
                if (item.optBoolean("enabled", true)) openGroup(id);
                return;
            }
        }
        saved.remove("collab.selected"); dismissTransientDialogs(); clearDraft(); closeAuxiliary();
        emitMessage(new CollaborationUiText(R.string.collab_space_unavailable));
    }
    void openGroup(long id) { requestSpace(id); run(() -> authorizedGroupScreen(id)); }
    void refreshRealtimeGroup(long id) {
        if (!signedIn || !realtimeEnabled || group == null || group.optLong("id") != id) return;
        pendingRealtimeSpaceId = id; drainRealtimeRefresh();
    }
    void cancelRealtimeRefresh() { pendingRealtimeSpaceId = 0; }
    private void drainRealtimeRefresh() {
        if (pendingRealtimeSpaceId == 0 || isBusy()) return;
        long id = pendingRealtimeSpaceId; cancelRealtimeRefresh();
        if (!signedIn || !realtimeEnabled || group == null || group.optLong("id") != id) return;
        run(() -> authorizedGroupScreen(id));
    }
    private Runnable authorizedGroupScreen(long id) throws Exception {
        try { return groupScreen(id); }
        catch (CollaborationApi.ApiException error) {
            if (error.status != 403 && error.status != 404) throw error;
            return () -> { group = null; saved.remove("collab.selected"); dismissTransientDialogs(); clearDraft(); closeAuxiliary();
                emitMessage(CollaborationUiText.failure(error)); loadGroups(); };
        }
    }
    void enableGroup(long id) { run(() -> { repository.mutate("POST", id, "/enable", null); return authorizedGroupScreen(id); }); }
    void createGroup(JSONObject body) {
        run(() -> { JSONObject result = repository.createGroup(body); return authorizedGroupScreen(result.getLong("id")); });
    }
    void mutateGroup(String method, String suffix, JSONObject body, boolean leaving) {
        if (group == null) return;
        long id = group.optLong("id");
        run(() -> {
            repository.mutate(method, id, suffix, body);
            if (!leaving) return authorizedGroupScreen(id);
            JSONArray result = repository.groups();
            return () -> { groups = result; group = null; saved.remove("collab.selected"); clearDraft(); closeAuxiliary(); };
        });
    }
    void pickFriend() {
        run(() -> { JSONArray friends = repository.friends(); return () -> emit(CollaborationUiEvent.FRIENDS, null, friends.toString()); });
    }
    void submitGroupForm(String method, String suffix, JSONObject body) {
        if (isBusy()) return;
        if (group == null) { emitMessage(new CollaborationUiText(R.string.collab_reopen_group)); return; }
        JSONObject form = draft();
        if (form != null && form.optLong("spaceId") != group.optLong("id")) {
            emitMessage(new CollaborationUiText(R.string.collab_reopen_group)); return;
        }
        if (interruptedSave() && (form == null || form.optLong("sourceId") == 0)) return;
        long id = group.optLong("id");
        saved.set("collab.saving", true);
        run(() -> {
            repository.mutate(method, id, suffix, body);
            // A successful mutation is acknowledged separately from its subsequent REST refresh.
            return () -> {
                saved.set("collab.saving", false); clearDraft();
                emitMessage(new CollaborationUiText(suffix.startsWith("/polls") ? R.string.collab_poll_saved : R.string.collab_task_saved));
                openGroup(id);
            };
        });
    }
    private Runnable groupScreen(long id) throws Exception {
        JSONObject result = repository.group(id);
        return () -> {
            group = result; requestSpace(id);
            if (saved.get("collab.auxiliary") != null) { auxiliaryData = null; auxiliaryRequested = false; }
            long messageId = number("collab.message_id");
            if (id == number("collab.message_space") && messageId > 0) {
                if (result.optBoolean("canCreateTask")) loadTaskSource(id, messageId);
                else {
                    saved.remove("collab.message_id");
                    emitMessage(new CollaborationUiText(R.string.collab_source_permission_error));
                }
            }
        };
    }
    private void loadTaskSource(long id, long messageId) {
        run(() -> {
            JSONObject source;
            try { source = repository.source(id, messageId); }
            catch (CollaborationApi.ApiException error) {
                if (error.status != 403 && error.status != 404) throw error;
                return () -> { saved.remove("collab.message_id"); emitMessage(CollaborationUiText.failure(error)); };
            }
            JSONObject reference = new JSONObject().put("id", messageId).put("spaceId", id);
            return () -> {
                saved.remove("collab.message_id");
                saved.set("collab.source", reference.toString());
                saved.set("collab.request_id", UUID.randomUUID().toString()); startTaskDraft(null, source);
            };
        });
    }
    void viewSourceMessage(long messageId) {
        if (group == null) return;
        long id = group.optLong("id");
        run(() -> {
            JSONObject source = repository.source(id, messageId);
            source.put("spaceId", id);
            return () -> emit(CollaborationUiEvent.SOURCE, null, source.toString());
        });
    }
    void clearTaskSource() { saved.remove("collab.source"); saved.remove("collab.request_id"); }
    void backToGroups() {
        if (isBusy()) return;
        dismissTransientDialogs();
        clearDraft(); closeAuxiliary(); saved.remove("collab.selected");
        group = null; redraw(); loadGroups();
    }
    void startPollDraft() { startDraft("poll", "POST", "/polls", new JSONObject()); }
    void startTaskDraft(JSONObject task, JSONObject source) {
        if (draft() != null) return;
        JSONObject data = task == null ? new JSONObject() : object(task.toString());
        try {
            data.put("title", source == null ? text(task, "title") : truncate(text(source, "content").replaceAll("\\s+", " ").trim(), 200));
            data.put("description", source == null ? text(task, "description") : truncate(text(source, "content").trim(), 4000));
            data.put("dueDate", text(task, "dueDate")).put("originalDueDate", text(task, "dueDate"));
            if (source != null) {
                data.put("sourceId", source.optLong("id")).put("sourceChannel", source.optString("channelName"));
                data.put("requestId", taskRequestId());
            }
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        startDraft("task", task == null ? "POST" : "PUT", source != null ? "/tasks/from-message"
                : task == null ? "/tasks" : "/tasks/" + task.optLong("id"), data);
    }
    private void startDraft(String kind, String method, String path, JSONObject data) {
        if (draft() != null || group == null) return;
        try { data.put("kind", kind).put("draftId", UUID.randomUUID().toString()).put("method", method)
                .put("path", path).put("spaceId", group.optLong("id")); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        saved.set("collab.draft", data.toString()); redraw();
    }
    void updateDraft(String field, Object value) {
        JSONObject data = draft(); if (data == null || isBusy()) return;
        try { data.put(field, value == null ? JSONObject.NULL : value); saved.set("collab.draft", data.toString()); }
        catch (JSONException impossible) { throw new IllegalArgumentException(impossible); }
    }
    void clearDraft() { cancelDatePicker(); saved.remove("collab.draft"); saved.remove("collab.interrupted"); clearTaskSource(); }
    void cancelDraft() { if (!isBusy()) { clearDraft(); redraw(); } }
    void openDatePicker(String initialDate) {
        JSONObject draft = draft();
        if (isBusy() || draft == null || !"task".equals(draft.optString("kind"))) return;
        try {
            saved.set("collab.date_picker", new JSONObject().put("draftId", draft.optString("draftId"))
                    .put("spaceId", draft.optLong("spaceId")).put("date", initialDate).toString());
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    void selectPickerDate(String date) {
        JSONObject picker = datePicker();
        if (!ownsDatePicker(picker)) return;
        try { picker.put("date", date); saved.set("collab.date_picker", picker.toString()); }
        catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    private boolean ownsDatePicker(JSONObject picker) {
        JSONObject draft = draft();
        return signedIn && picker != null && draft != null && group != null
                && picker.optString("draftId").equals(draft.optString("draftId"))
                && picker.optLong("spaceId") == group.optLong("id");
    }
    boolean acceptPickerDate() {
        JSONObject picker = datePicker();
        if (!ownsDatePicker(picker) || isBusy()) return false;
        String date = picker.optString("date");
        try {
            if (java.time.LocalDate.parse(date).isBefore(java.time.LocalDate.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")))) return false;
        } catch (java.time.DateTimeException invalid) { return false; }
        updateDraft("dueDate", date); cancelDatePicker(); return true;
    }
    void cancelDatePicker() { saved.remove("collab.date_picker"); }
    void dismissTransientDialogs() { cancelDatePicker(); cancelConfirmation(); }
    void requestConfirmation(Confirmation action, long targetId) {
        if (!signedIn || isBusy() || group == null || confirmation() != null) return;
        try {
            JSONObject pending = new JSONObject().put("action", action.name()).put("targetId", targetId)
                    .put("spaceId", group.optLong("id"));
            if (!canConfirm(pending)) return;
            if (action == Confirmation.REMOVE_MEMBER) {
                JSONObject member = find(group.optJSONArray("members"), targetId);
                pending.put("name", member.optString("displayName"));
            }
            saved.set("collab.confirmation", pending.toString()); redraw();
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    boolean canConfirm(JSONObject pending) {
        if (!signedIn || group == null || pending == null || pending.optLong("spaceId") != group.optLong("id")) return false;
        long target = pending.optLong("targetId"), user = group.optLong("userId");
        if (Confirmation.CLOSE_POLL.name().equals(pending.optString("action"))) {
            JSONObject poll = find(group.optJSONArray("polls"), target);
            return poll != null && poll.optBoolean("canClose") && "OPEN".equals(poll.optString("status"));
        }
        if (!group.optBoolean("legacyManagement", true)) return false;
        if (Confirmation.LEAVE_GROUP.name().equals(pending.optString("action")))
            return target == user && user > 0 && user != group.optLong("ownerId");
        if (Confirmation.REMOVE_MEMBER.name().equals(pending.optString("action"))) {
            JSONObject member = find(group.optJSONArray("members"), target);
            String role = group.optString("role");
            return member != null && target != user && !"OWNER".equals(member.optString("role"))
                    && ("OWNER".equals(role) || ("ADMIN".equals(role) && "MEMBER".equals(member.optString("role"))));
        }
        return false;
    }
    private static JSONObject find(JSONArray rows, long id) {
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row != null && row.optLong("id") == id) return row;
        }
        return null;
    }
    void cancelConfirmation() { saved.remove("collab.confirmation"); }
    void acceptConfirmation() {
        if (isBusy()) return;
        JSONObject pending = confirmation();
        cancelConfirmation(); // Consume before scheduling work, including synchronous test executors.
        if (!canConfirm(pending)) { redraw(); return; }
        long target = pending.optLong("targetId");
        boolean close = Confirmation.CLOSE_POLL.name().equals(pending.optString("action"));
        mutateGroup(close ? "POST" : "DELETE", close ? "/polls/" + target + "/close" : "/members/" + target,
                null, Confirmation.LEAVE_GROUP.name().equals(pending.optString("action")));
    }
    void openAuxiliary(CollaborationUiEvent event) {
        try {
            JSONObject descriptor = new JSONObject().put("type", event.type).put("spaceId", group == null ? number("collab.selected") : group.optLong("id"));
            boolean available = !event.payload.isEmpty();
            if (CollaborationUiEvent.SOURCE.equals(event.type)) {
                JSONObject source = new JSONObject(event.payload);
                descriptor.put("spaceId", source.optLong("spaceId")).put("messageId", source.optLong("id"));
                available = source.has("content");
            }
            saved.set("collab.auxiliary", descriptor.toString());
            auxiliaryData = available ? new JSONObject().put("type", event.type).put("payload", event.payload) : null;
            auxiliaryRequested = available;
        }
        catch (JSONException impossible) { throw new IllegalArgumentException(impossible); }
        redraw(); drainAuxiliary();
    }
    void closeAuxiliary() { saved.remove("collab.auxiliary"); auxiliaryData = null; auxiliaryRequested = false; }
    private void drainAuxiliary() {
        String identity = saved.get("collab.auxiliary");
        if (identity == null || auxiliaryRequested || group == null || isBusy() || !signedIn) return;
        JSONObject descriptor = object(identity);
        if (descriptor.optLong("spaceId") != group.optLong("id")) { closeAuxiliary(); return; }
        auxiliaryRequested = true;
        run(() -> {
            try {
                String type = descriptor.optString("type");
                String payload;
                if (CollaborationUiEvent.FRIENDS.equals(type)) payload = repository.friends().toString();
                else {
                    JSONObject source = repository.source(descriptor.optLong("spaceId"), descriptor.optLong("messageId"));
                    source.put("spaceId", descriptor.optLong("spaceId")); payload = source.toString();
                }
                JSONObject result = new JSONObject().put("type", type).put("payload", payload);
                return () -> { if (identity.equals(saved.get("collab.auxiliary"))) auxiliaryData = result; };
            } catch (CollaborationApi.ApiException error) {
                if (error.status != 403 && error.status != 404) throw error;
                return () -> { if (identity.equals(saved.get("collab.auxiliary"))) { closeAuxiliary(); emitMessage(CollaborationUiText.failure(error)); } };
            }
        });
    }
    void acknowledgeEvent(long id) {
        List<CollaborationUiEvent> remaining = new ArrayList<>(events.getValue());
        if (remaining.removeIf(event -> event.id == id)) { events.setValue(Collections.unmodifiableList(remaining)); persistEvents(); }
    }
    private void emitMessage(CollaborationUiText text) { emit(CollaborationUiEvent.MESSAGE, text, ""); }
    private void emit(String type, CollaborationUiText text, String payload) {
        long id = number("collab.event_id") + 1; saved.set("collab.event_id", id);
        List<CollaborationUiEvent> list = new ArrayList<>(events.getValue());
        list.add(new CollaborationUiEvent(id, type, text, payload));
        JSONArray json = new JSONArray(); for (CollaborationUiEvent event : list) json.put(event.json());
        saved.set("collab.events", json.toString()); events.setValue(Collections.unmodifiableList(list));
    }
    private void persistEvents() {
        JSONArray json = new JSONArray(); for (CollaborationUiEvent event : events.getValue()) json.put(event.json());
        saved.set("collab.events", json.toString());
    }
    private boolean isBusy() { return Boolean.TRUE.equals(busy.getValue()); }
    private void redraw() { screen.setValue(screen.getValue() + 1); }
    private void run(Work work) {
        if (isBusy() || repository == null || !signedIn) return;
        int revision = sessionRevision;
        busy.setValue(true); loadState.setValue(LoadState.LOADING);
        executor.execute(() -> {
            if (cleared || revision != sessionRevision) return;
            try { Runnable update = work.execute(); publish(revision, () -> { loadState.setValue(LoadState.READY); update.run(); redraw(); }); }
            catch (Exception error) {
                publish(revision, () -> {
                    saved.set("collab.saving", false);
                    if (error instanceof CollaborationApi.ApiException && ((CollaborationApi.ApiException) error).status == 401) resetSession();
                    loadState.setValue(LoadState.ERROR); emitMessage(CollaborationUiText.failure(error)); redraw();
                });
            }
        });
    }
    private void publish(int revision, Runnable update) {
        main.execute(() -> {
            if (cleared || revision != sessionRevision) return;
            busy.setValue(false); update.run(); drainAuxiliary(); drainRealtimeRefresh();
        });
    }
    @Override protected void onCleared() { cleared = true; executor.shutdownNow(); }
    private interface Work { Runnable execute() throws Exception; }
    private static JSONObject object(String value) { try { return new JSONObject(value == null ? "{}" : value); } catch (JSONException invalid) { return new JSONObject(); } }
    private static JSONObject nullableObject(String value) { return value == null ? null : object(value); }
    private static JSONArray array(String value) { try { return new JSONArray(value == null ? "[]" : value); } catch (JSONException invalid) { return new JSONArray(); } }
    private static String text(JSONObject value, String key) { return value == null || value.isNull(key) ? "" : value.optString(key); }
    private static String truncate(String value, int limit) {
        if (value.length() <= limit) return value;
        return value.substring(0, Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit);
    }
}
