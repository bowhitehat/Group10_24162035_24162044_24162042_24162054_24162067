package vn.edu.course.helloworld;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.text.NumberFormat;
import androidx.appcompat.content.res.AppCompatResources;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.socket.client.Socket;
import vn.edu.course.helloworld.databinding.*;
import android.text.TextWatcher;
import android.text.Editable;

public class CollaborationActivity extends AppCompatActivity {
    private static final String EXTRA_SPACE_ID = "zolo.collaboration.space_id";
    private static final String EXTRA_MESSAGE_ID = "zolo.collaboration.message_id";
    private static final String[] TASK_STATES = {"TODO", "IN_PROGRESS", "DONE", "CANCELED"};
    private String[] taskLabels() { return new String[]{getString(R.string.collab_task_todo), getString(R.string.collab_task_in_progress), getString(R.string.collab_task_done), getString(R.string.collab_task_canceled)}; }
    private static final ZoneId TASK_TIME_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TASK_DATE_LABEL = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);
    private ActivityCollaborationBinding binding;
    private String selectedPollKey, selectedTaskKey;
    private CollaborationViewModel model;
    private long shownGroupId;
    private AlertDialog draftDialog;
    private AlertDialog auxiliaryDialog;
    private AlertDialog confirmationDialog;
    private DatePickerDialog dueDateDialog;
    private boolean handlingEvents;
    // Presentation only: business data and mutation outcomes still come from the existing ViewModel.
    private long pendingVotePollId, failedVotePollId;
    private final Map<MaterialButton, Boolean> actionAvailability = new LinkedHashMap<>();
    private final Map<Long, ItemCollabPollBinding> pollViews = new LinkedHashMap<>();
    private final Handler realtimeMain = new Handler(Looper.getMainLooper());
    private boolean realtimeStarted;
    private Socket realtimeSocket;
    private CollaborationRealtime realtime;
    private long queuedRealtimeSpace;
    private final Runnable reloadRealtime = () -> {
        long spaceId = queuedRealtimeSpace;
        queuedRealtimeSpace = 0;
        model.refreshRealtimeGroup(spaceId);
    };
    public static Intent forSpace(Context context, long spaceId) {
        return new Intent(context, CollaborationActivity.class).putExtra(EXTRA_SPACE_ID, spaceId);
    }

    public static Intent forMessage(Context context, long spaceId, long messageId) {
        return forSpace(context, spaceId).putExtra(EXTRA_MESSAGE_ID, messageId);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityCollaborationBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        model = new ViewModelProvider(this).get(CollaborationViewModel.class);

        if (savedInstanceState != null) {
            pendingVotePollId = savedInstanceState.getLong("ui.pending_vote");
            failedVotePollId = savedInstanceState.getLong("ui.failed_vote");
            shownGroupId = savedInstanceState.getLong("ui.shown_group");
            selectedPollKey = savedInstanceState.getString("ui.selected_poll");
            selectedTaskKey = savedInstanceState.getString("ui.selected_task");
        }
        if (pendingVotePollId != 0 && !Boolean.TRUE.equals(model.busy().getValue())) {
            failedVotePollId = pendingVotePollId; pendingVotePollId = 0;
        }
        ZoloApi zoloApi = ZoloApi.get(this);

        if (savedInstanceState == null) {
            long spaceId = getIntent().getLongExtra(EXTRA_SPACE_ID, 0);
            model.requestSpace(spaceId);
            model.requestMessage(spaceId, getIntent().getLongExtra(EXTRA_MESSAGE_ID, 0));
        }

        if (zoloApi.hasSession()) model.useSharedSession(HistoryPinState.sessionKey(zoloApi.getAccessToken()), zoloApi::authenticated);
        else model.endSharedSession();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (model.group() != null) model.backToGroups();
                else finish();
            }
        });
        binding.collaborationToolbar.setNavigationIcon(R.drawable.ic_arrow_back);
        binding.collaborationToolbar.setNavigationContentDescription(getString(R.string.collab_back));
        binding.collaborationToolbar.setNavigationOnClickListener(view -> getOnBackPressedDispatcher().onBackPressed());
        binding.collaborationToolbar.getMenu().add(getString(R.string.collab_refresh)).setOnMenuItemClickListener(item -> {
            if (model.group() != null) model.openGroup(model.group().optLong("id"));
            else if (model.signedIn()) model.loadGroups();
            return true;
        });
        model.screen().observe(this, ignored -> render());
        model.busy().observe(this, busy -> {
            binding.collaborationProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
            updateDraftButtons(); updateActionAvailability(); updateVoteFeedback();
        });
        model.loadState().observe(this, state -> {
            if (pendingVotePollId != 0 && state == CollaborationViewModel.LoadState.ERROR) {
                failedVotePollId = pendingVotePollId; pendingVotePollId = 0;
            } else if (pendingVotePollId != 0 && state == CollaborationViewModel.LoadState.READY) {
                pendingVotePollId = 0; failedVotePollId = 0;
            }
            updateVoteFeedback();
        });
        model.events().observe(this, events -> {
            if (handlingEvents) return;
            handlingEvents = true;
            try {
                for (CollaborationUiEvent event : new ArrayList<>(events)) {
                    if (CollaborationUiEvent.MESSAGE.equals(event.type)) notifyUser(event.text.resolve(this));
                    else model.openAuxiliary(event);
                    model.acknowledgeEvent(event.id);
                }
            } finally { handlingEvents = false; }
        });
    }

    private void render() {
        if (model.draft() == null && draftDialog != null) {
            draftDialog.setOnDismissListener(null); draftDialog.dismiss(); draftDialog = null;
        }
        if (model.auxiliary() == null && auxiliaryDialog != null) {
            auxiliaryDialog.setOnDismissListener(null); auxiliaryDialog.dismiss(); auxiliaryDialog = null;
        }
        LinearLayout content = binding.collaborationContent;
        content.removeAllViews(); actionAvailability.clear(); pollViews.clear();
        binding.collaborationToolbar.setTitle(model.group() == null
                ? getString(R.string.nav_collaboration) : model.group().optString("name"));
        binding.collaborationToolbar.getMenu().getItem(0).setVisible(model.signedIn());
        long currentGroupId = model.group() == null ? 0 : model.group().optLong("id");
        watchRealtimeGroup();
        if (shownGroupId != currentGroupId) {
            binding.collaborationScroll.scrollTo(0, 0);
            if (shownGroupId != 0) { pendingVotePollId = 0; failedVotePollId = 0; }
        }
        shownGroupId = currentGroupId;
        if (!model.signedIn()) {
            renderSharedSessionExpired(content);
        } else if (model.group() == null) {
            renderGroups(content);
        } else {
            renderGroup(content, model.group());
        }
        restoreConfirmation();
        if (model.datePicker() == null) dismissDatePicker();
    }

    void setRealtimeSocket(Socket socket) {
        if (realtimeSocket == socket) return;
        detachRealtime();
        realtimeSocket = socket;
        watchRealtimeGroup();
    }

    private void watchRealtimeGroup() {
        if (!realtimeStarted || realtimeSocket == null) return;
        if (realtime == null) {
            realtime = new CollaborationRealtime(
                    realtimeSocket, realtimeMain, () -> SharedSocketManager.get(this).isConnected(),
                    this::scheduleRealtimeReload);
            realtime.setConnectionListener(state -> {
                binding.collaborationRealtimeStatus.setVisibility(state == CollaborationRealtime.ConnectionState.STOPPED ? View.GONE : View.VISIBLE);
                int label = state == CollaborationRealtime.ConnectionState.CONNECTED ? R.string.collab_realtime_connected
                        : state == CollaborationRealtime.ConnectionState.DISCONNECTED ? R.string.collab_realtime_disconnected
                        : state == CollaborationRealtime.ConnectionState.REST_ONLY ? R.string.collab_realtime_rest : R.string.collab_realtime_connecting;
                binding.collaborationRealtimeStatus.setText(label);
            });
        }
        long spaceId = ZoloApi.get(this).hasSession() && model.signedIn() && model.realtimeEnabled() && model.group() != null
                ? model.group().optLong("id") : 0;
        if (queuedRealtimeSpace != 0 && queuedRealtimeSpace != spaceId) cancelRealtimeReload();
        realtime.watchSpace(spaceId);
    }

    private void scheduleRealtimeReload(long spaceId) {
        if (queuedRealtimeSpace == spaceId) return;
        cancelRealtimeReload();
        queuedRealtimeSpace = spaceId;
        realtimeMain.postDelayed(reloadRealtime, 150);
    }

    private void cancelRealtimeReload() {
        realtimeMain.removeCallbacks(reloadRealtime);
        queuedRealtimeSpace = 0;
        model.cancelRealtimeRefresh();
    }

    private void detachRealtime() {
        if (realtime != null) {
            realtime.watchSpace(0);
            realtime = null;
        }
        if (model != null) cancelRealtimeReload();
    }

    @Override
    protected void onStart() {
        super.onStart();
        ZoloApi api = ZoloApi.get(this);
        if (!api.hasSession()) model.endSharedSession();
        else {
            model.useSharedSession(HistoryPinState.sessionKey(api.getAccessToken()), api::authenticated);
            setRealtimeSocket(SharedSocketManager.get(this).socket());
        }
        realtimeStarted = true;
        watchRealtimeGroup();
    }

    @Override
    protected void onStop() {
        realtimeStarted = false;
        detachRealtime();
        super.onStop();
    }

    private void renderSharedSessionExpired(LinearLayout content) {
        heading(content, getString(R.string.collab_session_expired));
        label(content, getString(R.string.collab_session_help), 16);
        button(content, getString(R.string.collab_sign_in), () -> {
            Intent intent = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            finish();
        });
    }

    private void renderGroups(LinearLayout content) {
        String title = model.unispaceEnabled() ? getString(R.string.collab_your_spaces) : getString(R.string.collab_your_groups);
        sectionHeader(content, title, model.unispaceEnabled() ? null : getString(R.string.collab_create_group),
                R.drawable.ic_add_person, model.unispaceEnabled() ? null : () -> groupName(null));
        subtitle(content, model.unispaceEnabled()
                ? getString(R.string.collab_spaces_help)
                : getString(R.string.collab_groups_help));
        if (model.groupsError() != null) {
            LinearLayout errorCard = card(content);
            label(errorCard, model.groupsError().resolve(this), 15);
            button(errorCard, getString(R.string.collab_retry), model::loadGroups);
        } else {
            if (model.groups().length() == 0 && !Boolean.TRUE.equals(model.busy().getValue())) {
                emptyState(content, getString(R.string.collab_empty_groups), getString(R.string.collab_empty_groups_help));
            }
        }
        JSONArray groups = model.groups();
        for (int i = 0; i < groups.length(); i++) {
            JSONObject group = groups.optJSONObject(i);
            renderGroupChoice(content, group);
        }
        statusPill(content, getString(R.string.collab_shared_session));
    }

    private void renderGroup(LinearLayout content, JSONObject group) {
        JSONArray members = group.optJSONArray("members");
        if (members == null) members = new JSONArray();
        long userId = group.optLong("userId");
        String myRole = group.optString("role");
        boolean legacyManagement = group.optBoolean("legacyManagement", true);
        boolean canManage = legacyManagement && group.optBoolean("canManage");

        renderGroupHero(content, group, members.length(), myRole, canManage);
        sectionHeader(content, getString(R.string.collab_members), canManage ? getString(R.string.collab_add_member) : null,
                R.drawable.ic_add_person, canManage ? model::pickFriend : null);
        LinearLayout memberCard = card(content);
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            String name = member.optString("displayName");
            String role = member.optString("role");
            long id = member.optLong("id");
            boolean canRemove = legacyManagement && id != userId && !"OWNER".equals(role)
                    && ("OWNER".equals(myRole) || ("ADMIN".equals(myRole) && "MEMBER".equals(role)));
            renderMemberRow(memberCard, name, roleLabel(role), id == userId, canRemove,
                    () -> model.requestConfirmation(CollaborationViewModel.Confirmation.REMOVE_MEMBER, id));
            if (i < members.length() - 1) divider(memberCard);
        }
        if (legacyManagement && userId != group.optLong("ownerId")) {
            destructiveButton(content, getString(R.string.collab_leave_group), () -> model.requestConfirmation(CollaborationViewModel.Confirmation.LEAVE_GROUP, userId));
        }

        boolean channelAvailable = group.optBoolean("channelAvailable", true);
        JSONArray polls = group.optJSONArray("polls");
        if (polls == null) polls = new JSONArray();
        sectionHeader(content, getString(R.string.collab_polls), group.optBoolean("canCreatePoll", true) ? getString(R.string.collab_create_poll) : null,
                R.drawable.ic_poll, group.optBoolean("canCreatePoll", true) ? this::newPoll : null);
        if (!channelAvailable) label(card(content), getString(R.string.collab_poll_channel_unavailable), 15);
        if (polls.length() == 0) compactEmptyState(card(content), getString(R.string.collab_empty_polls), getString(R.string.collab_empty_polls_help));
        AdaptiveDetailLayout pollDetails = new AdaptiveDetailLayout(this, selectedPollKey, key -> selectedPollKey=key);
        pollDetails.setId(R.id.adaptive_poll_board);
        content.addView(pollDetails);
        for (int i = 0; i < polls.length(); i++) {
            JSONObject poll=polls.optJSONObject(i);
            LinearLayout holder=new LinearLayout(this); renderPoll(holder,poll);
            View card=holder.getChildAt(0); holder.removeView(card);
            pollDetails.addItem(group.optLong("id")+":poll:"+poll.optLong("id"),poll.optString("question"),card);
        }

        JSONArray tasks = group.optJSONArray("tasks");
        if (tasks == null) tasks = new JSONArray();
        sectionHeader(content, getString(R.string.collab_tasks), group.optBoolean("canCreateTask", true) ? getString(R.string.collab_create_task) : null,
                R.drawable.ic_task, group.optBoolean("canCreateTask", true) ? () -> editTask(null) : null);
        if (tasks.length() == 0) compactEmptyState(card(content), getString(R.string.collab_empty_tasks), getString(R.string.collab_empty_tasks_help));
        AdaptiveDetailLayout taskDetails = new AdaptiveDetailLayout(this, selectedTaskKey, key -> selectedTaskKey=key);
        taskDetails.setId(R.id.adaptive_task_board);
        content.addView(taskDetails);
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject task=tasks.optJSONObject(i);
            LinearLayout holder=new LinearLayout(this); renderTask(holder,task);
            View card=holder.getChildAt(0); holder.removeView(card);
            taskDetails.addItem(group.optLong("id")+":task:"+task.optLong("id"),task.optString("title"),card);
        }
        restoreDraft();
        restoreAuxiliary();
    }

    private void renderPoll(LinearLayout parent, JSONObject poll) {
        ItemCollabPollBinding item = ItemCollabPollBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot());
        long pollId = poll.optLong("id"); pollViews.put(pollId, item);
        boolean open = "OPEN".equals(poll.optString("status"));
        if (!open && failedVotePollId == pollId) failedVotePollId = 0;
        String path = "/polls/" + pollId;
        item.question.setText(poll.optString("question"));
        item.status.setText(open ? R.string.collab_poll_open : "CANCELED".equals(poll.optString("status")) ? R.string.collab_poll_canceled : R.string.collab_poll_closed);
        badge(item.status, open ? R.color.collab_success_ink : R.color.zolo_text_secondary,
                open ? R.color.collab_success_surface : R.color.collab_neutral_surface);
        JSONArray options = poll.optJSONArray("options");
        long totalVotes = 0;
        for (int i = 0; options != null && i < options.length(); i++) totalVotes += Math.max(0, options.optJSONObject(i).optInt("votes"));
        NumberFormat percent = NumberFormat.getPercentInstance(getResources().getConfiguration().getLocales().get(0));
        if (options != null) for (int i = 0; i < options.length(); i++) {
            JSONObject option = options.optJSONObject(i);
            ItemCollabOptionBinding choice = ItemCollabOptionBinding.inflate(getLayoutInflater(), item.options, false);
            item.options.addView(choice.getRoot());
            int votes = Math.max(0, option.optInt("votes"));
            boolean selected = option.optBoolean("selected");
            double ratio = totalVotes == 0 ? 0 : (double) votes / totalVotes;
            String accessible = getResources().getQuantityString(selected ? R.plurals.collab_option_selected_votes : R.plurals.collab_option_votes,
                    votes, option.optString("label"), votes);
            choice.option.setText(option.optString("label"));
            choice.option.setContentDescription(accessible);
            choice.option.setChecked(selected);
            choice.option.setIconResource(selected ? R.drawable.collab_ic_check : R.drawable.collab_ic_circle);
            choice.votes.setText(getResources().getQuantityString(R.plurals.collab_ui_votes, votes, votes));
            choice.percentage.setText(percent.format(ratio));
            choice.share.setProgressCompat((int) Math.round(ratio * 100), false);
            trackAction(choice.option, open && model.group().optBoolean("channelAvailable", true) && model.group().optBoolean("canWrite", true));
            choice.option.setOnClickListener(view -> {
                if (Boolean.TRUE.equals(model.busy().getValue())) return;
                pendingVotePollId = pollId; failedVotePollId = 0;
                model.mutateGroup("PUT", path + "/vote", json("optionId", option.optLong("id")), false);
            });
        }
        boolean canClose = poll.optBoolean("canClose");
        item.closePoll.setVisibility(canClose ? View.VISIBLE : View.GONE);
        item.closeDivider.setVisibility(canClose ? View.VISIBLE : View.GONE);
        trackAction(item.closePoll, canClose && open);
        item.closePoll.setOnClickListener(view -> model.requestConfirmation(CollaborationViewModel.Confirmation.CLOSE_POLL, pollId));
        updateVoteFeedback();
    }

    private void badge(TextView view, int ink, int surface) {
        view.setTextColor(ContextCompat.getColor(this, ink));
        view.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, surface)));
    }
    private void trackAction(MaterialButton button, boolean allowed) {
        actionAvailability.put(button, allowed);
        button.setEnabled(allowed && !Boolean.TRUE.equals(model.busy().getValue()));
    }
    private void updateActionAvailability() {
        boolean idle = !Boolean.TRUE.equals(model.busy().getValue());
        for (Map.Entry<MaterialButton, Boolean> action : actionAvailability.entrySet()) action.getKey().setEnabled(idle && action.getValue());
    }
    private void updateVoteFeedback() {
        for (Map.Entry<Long, ItemCollabPollBinding> entry : pollViews.entrySet()) {
            ItemCollabPollBinding item = entry.getValue();
            boolean sending = entry.getKey() == pendingVotePollId && Boolean.TRUE.equals(model.busy().getValue());
            boolean failed = entry.getKey() == failedVotePollId;
            item.voteProgress.setVisibility(sending ? View.VISIBLE : View.GONE);
            item.feedback.setVisibility(sending || failed ? View.VISIBLE : View.GONE);
            item.feedback.setText(sending ? R.string.collab_ui_vote_sending : R.string.collab_ui_vote_retry);
            item.feedback.setTextColor(ContextCompat.getColor(this, failed ? R.color.us_danger : R.color.zolo_text_secondary));
        }
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putLong("ui.pending_vote", pendingVotePollId); out.putLong("ui.failed_vote", failedVotePollId);
        out.putLong("ui.shown_group", shownGroupId);
        out.putString("ui.selected_poll", selectedPollKey); out.putString("ui.selected_task", selectedTaskKey);
        if (dueDateDialog != null && dueDateDialog.isShowing()) {
            android.widget.DatePicker picker = dueDateDialog.getDatePicker();
            model.selectPickerDate(LocalDate.of(picker.getYear(), picker.getMonth() + 1, picker.getDayOfMonth()).toString());
        }
        super.onSaveInstanceState(out);
    }

    private void renderTask(LinearLayout parent, JSONObject task) {
        ItemCollabTaskBinding item = ItemCollabTaskBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot());
        String path = "/tasks/" + task.optLong("id");
        String state = task.optString("status");
        item.title.setText(task.optString("title"));
        item.status.setText(taskLabels()[statusIndex(state)]);
        boolean done = "DONE".equals(state), progressing = "IN_PROGRESS".equals(state);
        badge(item.status, done ? R.color.collab_success_ink : progressing ? R.color.collab_progress_ink : R.color.zolo_text_secondary,
                done ? R.color.collab_success_surface : progressing ? R.color.collab_progress_surface : R.color.collab_neutral_surface);
        String description = text(task, "description");
        item.description.setText(description); item.description.setVisibility(description.isEmpty() ? View.GONE : View.VISIBLE);
        String assignee = text(task, "assigneeName");
        item.assignee.setText(assignee.isEmpty() ? getString(R.string.collab_unassigned) : getString(R.string.collab_assignee_name, assignee));
        String due = text(task, "dueDate");
        item.dueDate.setText(due.isEmpty() ? "" : getString(R.string.collab_due_date_value, LocalDate.parse(due).format(TASK_DATE_LABEL)));
        item.dueDate.setVisibility(due.isEmpty() ? View.GONE : View.VISIBLE);
        boolean overdue = !due.isEmpty() && LocalDate.parse(due).isBefore(LocalDate.now(TASK_TIME_ZONE)) && !"DONE".equals(state) && !"CANCELED".equals(state);
        item.overdue.setVisibility(overdue ? View.VISIBLE : View.GONE);
        badge(item.overdue, R.color.us_danger, R.color.zolo_danger_surface);
        item.updateStatus.setVisibility(task.optBoolean("canUpdateStatus") ? View.VISIBLE : View.GONE);
        trackAction(item.updateStatus, task.optBoolean("canUpdateStatus"));
        item.updateStatus.setOnClickListener(view -> {
            String[] labels = task.optBoolean("canEdit") ? taskLabels() : new String[]{taskLabels()[0], taskLabels()[1], taskLabels()[2]};
            new MaterialAlertDialogBuilder(this).setTitle(R.string.collab_status)
                    .setSingleChoiceItems(labels, statusIndex(state), (dialog, index) -> { dialog.dismiss(); model.mutateGroup("PATCH", path + "/status", json("status", TASK_STATES[index]), false); })
                    .setNegativeButton(R.string.collab_cancel, null).show();
        });
        item.editTask.setVisibility(task.optBoolean("canEdit") ? View.VISIBLE : View.GONE);
        trackAction(item.editTask, task.optBoolean("canEdit"));
        item.editTask.setOnClickListener(view -> editTask(task));
        long sourceId = task.optLong("sourceMessageId");
        item.viewSource.setVisibility(sourceId > 0 ? View.VISIBLE : View.GONE);
        trackAction(item.viewSource, sourceId > 0);
        item.viewSource.setOnClickListener(view -> model.viewSourceMessage(sourceId));
    }

    private void groupName(JSONObject group) {
        LinearLayout form = panel();
        EditText name = field(form, getString(R.string.collab_group_name), group == null ? "" : group.optString("name"),
                InputType.TYPE_CLASS_TEXT);
        form(group == null ? getString(R.string.collab_create_group) : getString(R.string.collab_rename_group), form, () -> {
            if (!validText(name, 120)) return false;
            JSONObject data = json("name", value(name));
            if (group == null) model.createGroup(data);
            else model.mutateGroup("PATCH", "", data, false);
            return true;
        });
    }

    private void showFriendPicker(JSONArray friends) {
        if (model.group() == null) return;
        JSONArray members = model.group().optJSONArray("members");
        List<String> labels = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < friends.length(); i++) {
            JSONObject friend = friends.optJSONObject(i);
            long id = friend.optLong("id");
            if (memberIndex(members, id) >= 0) continue;
            labels.add(friend.optString("displayName"));
            ids.add(id);
        }
        if (ids.isEmpty()) {
            model.closeAuxiliary();
            notifyUser(getString(R.string.collab_no_friends_to_add));
            return;
        }
        auxiliaryDialog = new MaterialAlertDialogBuilder(this).setTitle(getString(R.string.collab_pick_friend))
                .setItems(labels.toArray(new String[0]), (dialog, index) ->
                        model.mutateGroup("POST", "/members", json("userId", ids.get(index)), false))
                .setNegativeButton(getString(R.string.collab_cancel), null).show();
        auxiliaryDialog.setOnDismissListener(dialog -> {
            auxiliaryDialog = null;
            if (!isChangingConfigurations()) model.closeAuxiliary();
        });
    }

    private void newPoll() { model.startPollDraft(); restoreDraft(); }
    private void editTask(JSONObject task) { model.startTaskDraft(task, null); restoreDraft(); }

    private void restoreDraft() {
        JSONObject draft = model.draft();
        if (draft == null || model.group() == null || draft.optLong("spaceId") != model.group().optLong("id")) return;
        if (draftDialog == null) {
            if ("poll".equals(draft.optString("kind"))) showPollDraft(draft);
            else showTaskDraft(draft);
        }
        restoreDueDatePicker();
    }
    private void watchDraft(EditText field, String key) {
        // Keep the form's Save/Cancel controls available in landscape instead of opening
        // a fullscreen IME extraction editor over the entire dialog.
        field.setImeOptions(field.getImeOptions() | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { model.updateDraft(key, text.toString()); }
            @Override public void afterTextChanged(Editable text) { }
        });
    }
    private void showPollDraft(JSONObject draft) {
        DialogCollabPollBinding form = DialogCollabPollBinding.inflate(getLayoutInflater());
        form.question.setText(draft.optString("question")); form.options.setText(draft.optString("options"));
        watchDraft(form.question, "question"); watchDraft(form.options, "options");
        showDraftForm(getString(R.string.collab_create_poll), form.getRoot(), form.error, () -> {
            if (!validText(form.question, 500)) return null;
            JSONArray choices = new JSONArray(); Set<String> unique = new HashSet<>();
            for (String line : value(form.options).split("\\R")) {
                String choice = line.trim(); if (choice.isEmpty()) continue;
                if (choice.length() > 300) { form.options.setError(getString(R.string.collab_option_too_long)); return null; }
                if (!unique.add(choice.toLowerCase(Locale.ROOT))) { form.options.setError(getString(R.string.collab_duplicate_options)); return null; }
                choices.put(choice);
            }
            if (choices.length() < 2 || choices.length() > 10) { form.options.setError(getString(R.string.collab_option_count)); return null; }
            return json("question", value(form.question), "options", choices);
        });
    }
    private void showTaskDraft(JSONObject draft) {
        DialogCollabTaskBinding form = DialogCollabTaskBinding.inflate(getLayoutInflater());
        form.title.setText(draft.optString("title")); form.description.setText(draft.optString("description"));
        watchDraft(form.title, "title"); watchDraft(form.description, "description");
        form.source.setText(getString(R.string.collab_source_channel, draft.optString("sourceChannel")));
        form.source.setVisibility(draft.optLong("sourceId") > 0 ? View.VISIBLE : View.GONE);
        updateDraftDate(form);
        form.clearDueDate.setOnClickListener(view -> { model.updateDraft("dueDate", ""); updateDraftDate(form); });
        form.dueDate.setOnClickListener(view -> {
            String date = text(model.draft(), "dueDate");
            LocalDate today = LocalDate.now(TASK_TIME_ZONE);
            LocalDate initial = date.isEmpty() ? today : LocalDate.parse(date);
            model.openDatePicker(initial.isBefore(today) ? today.toString() : initial.toString());
            restoreDueDatePicker();
        });
        JSONArray members = model.group().optJSONArray("members");
        if (members == null) members = new JSONArray();
        final JSONArray availableMembers = members;
        String[] labels = new String[members.length() + 1]; labels[0] = getString(R.string.collab_unassigned);
        for (int i = 0; i < members.length(); i++) labels[i + 1] = members.optJSONObject(i).optString("displayName");
        int current = memberIndex(members, draft.optLong("assigneeId")) + 1;
        if (current == 0) model.updateDraft("assigneeId", null);
        form.assignee.setText(labels[current]);
        form.assignee.setOnClickListener(view -> new MaterialAlertDialogBuilder(this).setTitle(R.string.collab_assignee)
                .setSingleChoiceItems(labels, memberIndex(availableMembers, model.draft().optLong("assigneeId")) + 1, (dialog, index) -> {
                    model.updateDraft("assigneeId", index == 0 ? null : availableMembers.optJSONObject(index - 1).optLong("id"));
                    form.assignee.setText(labels[index]); dialog.dismiss();
                }).setNegativeButton(R.string.collab_cancel, null).show());
        showDraftForm(getString("PUT".equals(draft.optString("method")) ? R.string.collab_edit_task : R.string.collab_create_task), form.getRoot(), form.error, () -> {
            if (!validText(form.title, 200)) return null;
            if (value(form.description).length() > 4000) { form.description.setError(getString(R.string.collab_description_too_long)); return null; }
            JSONObject currentDraft = model.draft();
            String date = text(currentDraft, "dueDate");
            if (!date.isEmpty() && !date.equals(text(currentDraft, "originalDueDate")) && LocalDate.parse(date).isBefore(LocalDate.now(TASK_TIME_ZONE))) {
                notifyUser(getString(R.string.collab_past_due_date)); return null;
            }
            JSONObject body = json("title", value(form.title), "description", emptyToNull(value(form.description)), "dueDate", emptyToNull(date), "assigneeId", currentDraft.opt("assigneeId"));
            if (currentDraft.optLong("sourceId") > 0) {
                try { body.put("messageId", currentDraft.optLong("sourceId")).put("requestId", currentDraft.optString("requestId")); }
                catch (JSONException impossible) { throw new IllegalStateException(impossible); }
            }
            return body;
        });
    }
    private void updateDraftDate(DialogCollabTaskBinding form) {
        String date = text(model.draft(), "dueDate");
        form.dueDate.setText(dueDateLabel(date.isEmpty() ? null : LocalDate.parse(date)));
        form.clearDueDate.setVisibility(date.isEmpty() ? View.GONE : View.VISIBLE);
    }
    private void showDraftForm(String title, LinearLayout content, TextView error, Supplier<JSONObject> payload) {
        draftDialog = openForm(title, content);
        AlertDialog activeDraft = draftDialog;
        if (model.interruptedSave()) { error.setText(model.draft().optLong("sourceId") > 0 ? R.string.collab_interrupted_source_save : R.string.collab_interrupted_save); error.setVisibility(View.VISIBLE); }
        draftDialog.setOnDismissListener(dialog -> {
            if (draftDialog == activeDraft) draftDialog = null;
        });
        draftDialog.setOnCancelListener(dialog -> {
            if (draftDialog == activeDraft && !isChangingConfigurations() && !isDestroyed()) model.cancelDraft();
        });
        draftDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            if (draftDialog == activeDraft) model.cancelDraft();
        });
        draftDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (Boolean.TRUE.equals(model.busy().getValue())) return;
            JSONObject body = payload.get(); if (body == null) return;
            JSONObject current = model.draft();
            model.submitGroupForm(current.optString("method"), current.optString("path"), body);
        });
        updateDraftButtons();
    }
    private void updateDraftButtons() {
        if (draftDialog == null) return;
        boolean busy = Boolean.TRUE.equals(model.busy().getValue());
        for (int id : new int[]{R.id.question, R.id.options, R.id.title, R.id.description,
                R.id.assignee, R.id.dueDate, R.id.clearDueDate}) {
            View field = draftDialog.findViewById(id);
            if (field instanceof EditText || field instanceof MaterialButton) field.setEnabled(!busy);
        }
        JSONObject draft = model.draft();
        draftDialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!busy && (!model.interruptedSave() || (draft != null && draft.optLong("sourceId") > 0)));
        draftDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!busy);
        draftDialog.setCancelable(!busy);
    }
    private void restoreAuxiliary() {
        JSONObject auxiliary = model.auxiliary();
        if (auxiliary == null || auxiliaryDialog != null || model.group() == null) return;
        try {
            if (CollaborationUiEvent.FRIENDS.equals(auxiliary.optString("type"))) {
                showFriendPicker(new JSONArray(auxiliary.optString("payload")));
                return;
            }
            JSONObject source = new JSONObject(auxiliary.optString("payload"));
            auxiliaryDialog = new MaterialAlertDialogBuilder(this).setTitle(R.string.collab_source_message)
                    .setMessage(source.optString("content"))
                    .setPositiveButton(R.string.collab_open_conversation, (dialog, which) -> {
                        model.closeAuxiliary();
                        startActivity(ChatActivity.forSourceMessage(this, source.optLong("conversationId"), source.optString("channelName"), source.optLong("spaceId", model.group().optLong("id")), source.optLong("id")));
                    }).setNegativeButton(R.string.collab_close, null).show();
            auxiliaryDialog.setOnDismissListener(dialog -> { auxiliaryDialog = null; if (!isChangingConfigurations()) model.closeAuxiliary(); });
        } catch (JSONException invalid) { model.closeAuxiliary(); notifyUser(getString(R.string.collab_data_error)); }
    }
    @Override protected void onDestroy() {
        realtimeSocket = null;
        if (isFinishing()) model.dismissTransientDialogs();
        dismissDatePicker();
        dismissConfirmation();
        if (draftDialog != null) { draftDialog.setOnDismissListener(null); draftDialog.dismiss(); draftDialog = null; }
        if (auxiliaryDialog != null) { auxiliaryDialog.setOnDismissListener(null); auxiliaryDialog.dismiss(); auxiliaryDialog = null; }
        super.onDestroy();
    }

    private static int memberIndex(JSONArray members, long id) {
        for (int i = 0; i < members.length(); i++) {
            if (members.optJSONObject(i).optLong("id") == id) return i;
        }
        return -1;
    }

    private static int statusIndex(String state) {
        for (int i = 0; i < TASK_STATES.length; i++) if (TASK_STATES[i].equals(state)) return i;
        return 0;
    }

    private String roleLabel(String role) {
        if ("OWNER".equals(role)) return getString(R.string.collab_role_owner);
        if ("ADMIN".equals(role)) return getString(R.string.collab_role_admin);
        return getString(R.string.collab_role_member);
    }

    private void form(String title, LinearLayout content, FormSubmit submit) {
        AlertDialog dialog = openForm(title, content);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!Boolean.TRUE.equals(model.busy().getValue()) && submit.submit()) dialog.dismiss();
        });
    }

    private AlertDialog openForm(String title, LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        AlertDialog dialog = new MaterialAlertDialogBuilder(this).setTitle(title).setView(scroll)
                .setNegativeButton(getString(R.string.collab_cancel), null).setPositiveButton(getString(R.string.collab_save), null).show();
        if (dialog.getWindow() != null) {
            androidx.core.view.WindowCompat.setDecorFitsSystemWindows(dialog.getWindow(), true);
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            android.view.Window window = dialog.getWindow();
            android.view.WindowManager.LayoutParams original = new android.view.WindowManager.LayoutParams();
            original.copyFrom(window.getAttributes());
            View decor = window.getDecorView();
            android.graphics.drawable.Drawable originalBackground = decor.getBackground();
            View save = window.findViewById(android.R.id.button1), cancel = window.findViewById(android.R.id.button2);
            View buttons = (View) save.getParent();
            android.graphics.Rect originalButtonPadding = buttons == null ? new android.graphics.Rect()
                    : new android.graphics.Rect(buttons.getPaddingLeft(), buttons.getPaddingTop(),
                    buttons.getPaddingRight(), buttons.getPaddingBottom());
            android.view.ViewGroup.MarginLayoutParams saveSize = (android.view.ViewGroup.MarginLayoutParams) save.getLayoutParams();
            android.view.ViewGroup.MarginLayoutParams cancelSize = (android.view.ViewGroup.MarginLayoutParams) cancel.getLayoutParams();
            int[] originalButtonSizes = {buttons == null ? 0 : buttons.getMinimumHeight(),
                    buttons == null ? android.view.ViewGroup.LayoutParams.WRAP_CONTENT : buttons.getLayoutParams().height,
                    saveSize.height, save.getMinimumHeight(), saveSize.topMargin, saveSize.bottomMargin,
                    cancelSize.height, cancel.getMinimumHeight(), cancelSize.topMargin, cancelSize.bottomMargin};
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(decor, (view, insets) -> {
                fitFormAboveKeyboard(window, original, originalBackground, originalButtonPadding, originalButtonSizes, insets);
                return androidx.core.view.ViewCompat.onApplyWindowInsets(view, insets);
            });
            androidx.core.view.ViewCompat.setWindowInsetsAnimationCallback(decor,
                    new androidx.core.view.WindowInsetsAnimationCompat.Callback(
                            androidx.core.view.WindowInsetsAnimationCompat.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                        @Override public androidx.core.view.WindowInsetsCompat onProgress(
                                androidx.core.view.WindowInsetsCompat insets,
                                List<androidx.core.view.WindowInsetsAnimationCompat> animations) {
                            fitFormAboveKeyboard(window, original, originalBackground, originalButtonPadding, originalButtonSizes, insets); return insets;
                        }
                    });
            androidx.core.view.ViewCompat.requestApplyInsets(decor);
        }
        return dialog;
    }

    private void fitFormAboveKeyboard(android.view.Window window, android.view.WindowManager.LayoutParams original,
                                     android.graphics.drawable.Drawable originalBackground,
                                     android.graphics.Rect originalButtonPadding,
                                     int[] originalButtonSizes,
                                     androidx.core.view.WindowInsetsCompat dialogInsets) {
        // The host Activity, not the physical display or resized floating dialog, owns the
        // available area. In split-screen its bounds can have a non-zero screen origin.
        View host = getWindow().getDecorView();
        androidx.core.view.WindowInsetsCompat hostInsets = androidx.core.view.ViewCompat.getRootWindowInsets(host);
        android.graphics.Rect available;
        androidx.core.view.WindowInsetsCompat boundsInsets = hostInsets;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.view.WindowMetrics metrics = getWindowManager().getCurrentWindowMetrics();
            available = new android.graphics.Rect(metrics.getBounds());
            boundsInsets = androidx.core.view.WindowInsetsCompat.toWindowInsetsCompat(metrics.getWindowInsets(), host);
        } else {
            // On API 26-29 the visible Activity frame already excludes bars and the IME.
            available = new android.graphics.Rect();
            host.getWindowVisibleDisplayFrame(available);
        }
        androidx.core.view.WindowInsetsCompat insets = hostInsets != null
                && hostInsets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()) ? hostInsets
                : boundsInsets != null && boundsInsets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
                ? boundsInsets : dialogInsets;
        boolean keyboard = insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime());
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && boundsInsets != null) {
            androidx.core.graphics.Insets bars = boundsInsets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
            int bottom = Math.max(bars.bottom, keyboard
                    ? insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom : 0);
            available.set(available.left + bars.left, available.top + bars.top,
                    available.right - bars.right, available.bottom - bottom);
        }
        android.view.WindowManager.LayoutParams attributes = window.getAttributes();
        int width = available.width() / getResources().getDisplayMetrics().density >= 600
                ? Math.min(available.width(), getResources().getDimensionPixelSize(R.dimen.adaptive_dialog_max_width))
                : original.width;
        int height = original.height, gravity = original.gravity, y = original.y;
        boolean compact = keyboard && available.height() < dp(240) * getResources().getConfiguration().fontScale;
        View titlePanel = window.findViewById(androidx.appcompat.R.id.topPanel);
        if (titlePanel != null && titlePanel.getVisibility() != (compact ? View.GONE : View.VISIBLE)) {
            titlePanel.setVisibility(compact ? View.GONE : View.VISIBLE);
            View buttons = (View) window.findViewById(android.R.id.button1).getParent();
            if (buttons != null) buttons.setPadding(originalButtonPadding.left,
                    compact ? 0 : originalButtonPadding.top, originalButtonPadding.right,
                    compact ? 0 : originalButtonPadding.bottom);
            if (buttons != null) {
                buttons.setMinimumHeight(compact ? dp(48) : originalButtonSizes[0]);
                android.view.ViewGroup.LayoutParams size = buttons.getLayoutParams();
                size.height = compact ? dp(48) : originalButtonSizes[1]; buttons.setLayoutParams(size);
            }
            int index = 2;
            for (int id : new int[]{android.R.id.button1, android.R.id.button2}) {
                View action = window.findViewById(id);
                android.view.ViewGroup.MarginLayoutParams size = (android.view.ViewGroup.MarginLayoutParams) action.getLayoutParams();
                size.height = compact ? dp(48) : originalButtonSizes[index];
                action.setMinimumHeight(compact ? dp(48) : originalButtonSizes[index + 1]);
                size.topMargin = compact ? 0 : originalButtonSizes[index + 2];
                size.bottomMargin = compact ? 0 : originalButtonSizes[index + 3]; index += 4;
                action.setLayoutParams(size);
            }
            // In a short landscape/split window, spend the vertical space on the editable
            // form and pinned 48dp actions. Restore the normal title/frame when IME closes.
            android.graphics.drawable.Drawable background = originalBackground;
            if (compact && originalBackground instanceof android.graphics.drawable.InsetDrawable) {
                android.graphics.Rect padding = new android.graphics.Rect();
                originalBackground.getPadding(padding);
                android.graphics.drawable.Drawable source = ((android.graphics.drawable.InsetDrawable) originalBackground).getDrawable();
                if (source != null) {
                    android.graphics.drawable.Drawable shape = source.getConstantState() == null ? source
                            : source.getConstantState().newDrawable(getResources()).mutate();
                    shape.setState(source.getState()); shape.setLevel(source.getLevel()); shape.setAlpha(source.getAlpha());
                    if (source instanceof com.google.android.material.shape.MaterialShapeDrawable
                            && shape instanceof com.google.android.material.shape.MaterialShapeDrawable) {
                        com.google.android.material.shape.MaterialShapeDrawable from = (com.google.android.material.shape.MaterialShapeDrawable) source;
                        com.google.android.material.shape.MaterialShapeDrawable to = (com.google.android.material.shape.MaterialShapeDrawable) shape;
                        to.setFillColor(from.getFillColor()); to.setElevation(from.getElevation());
                    }
                    background = new android.graphics.drawable.InsetDrawable(shape, padding.left, 0, padding.right, 0);
                }
            }
            window.setBackgroundDrawable(background);
        }
        int gap = compact ? dp(4) : dp(16);
        int maxHeight = Math.max(1, available.height() - 2 * gap);
        if (keyboard) {
            height = maxHeight;
            gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL; y = gap;
        }
        if (attributes.width != width || attributes.height != height || attributes.gravity != gravity || attributes.y != y) {
            attributes.width = width; attributes.height = height; attributes.gravity = gravity; attributes.y = y; window.setAttributes(attributes);
            if (compact) window.getDecorView().post(() -> {
                View focus = window.getCurrentFocus();
                if (focus instanceof EditText) {
                    EditText field = (EditText) focus;
                    android.text.Layout layout = field.getLayout();
                    if (layout != null) {
                        android.graphics.Rect caretLine = new android.graphics.Rect();
                        layout.getLineBounds(layout.getLineForOffset(Math.max(0, field.getSelectionStart())), caretLine);
                        caretLine.offset(field.getCompoundPaddingLeft(), field.getExtendedPaddingTop());
                        field.requestRectangleOnScreen(caretLine, true);
                    }
                }
            });
        }
    }

    private void dismissConfirmation() {
        if (confirmationDialog == null) return;
        confirmationDialog.setOnDismissListener(null);
        confirmationDialog.dismiss(); confirmationDialog = null;
    }

    private void restoreConfirmation() {
        JSONObject pending = model.confirmation();
        if (pending == null || !model.canConfirm(pending)) {
            if (model.group() != null && pending != null) model.cancelConfirmation();
            dismissConfirmation(); return;
        }
        if (confirmationDialog != null || isFinishing() || isDestroyed()) return;
        String action = pending.optString("action");
        String title = getString(CollaborationViewModel.Confirmation.CLOSE_POLL.name().equals(action)
                ? R.string.collab_close_poll_confirm : R.string.collab_leave_group_confirm);
        if (CollaborationViewModel.Confirmation.REMOVE_MEMBER.name().equals(action))
            title = getString(R.string.collab_remove_member_confirm, pending.optString("name"));
        confirmationDialog = new MaterialAlertDialogBuilder(this).setTitle(title)
                .setNegativeButton(R.string.collab_cancel, (dialog, which) -> model.cancelConfirmation())
                .setPositiveButton(R.string.collab_confirm, null).create();
        AlertDialog activeConfirmation = confirmationDialog;
        confirmationDialog.setOnDismissListener(dialog -> {
            if (confirmationDialog == activeConfirmation) confirmationDialog = null;
        });
        confirmationDialog.setOnCancelListener(dialog -> {
            if (confirmationDialog == activeConfirmation && !isChangingConfigurations() && !isDestroyed()) model.cancelConfirmation();
        });
        confirmationDialog.show();
        confirmationDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (confirmationDialog != activeConfirmation || model.confirmation() == null
                    || Boolean.TRUE.equals(model.busy().getValue())) return;
            confirmationDialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            // Detach the dismiss callback before a synchronous redraw can replace the dialog.
            dismissConfirmation(); model.acceptConfirmation();
        });
    }

    private LinearLayout panel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, 0, padding, 0);
        return panel;
    }

    private void renderGroupChoice(LinearLayout parent, JSONObject group) {
        if (group == null) return;
        ItemCollabGroupBinding item = ItemCollabGroupBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot());
        String name = group.optString("name", getString(R.string.collab_group_unnamed));
        item.title.setText(name); item.avatar.setText(initials(name));
        boolean enabled = group.optBoolean("enabled", true), canEnable = group.optBoolean("canEnable");
        item.detail.setText(enabled ? R.string.collab_open_space : canEnable ? R.string.collab_enable_space : R.string.collab_space_disabled);
        item.detail.setTextColor(ContextCompat.getColor(this, R.color.zolo_text_secondary));
        item.getRoot().setFocusable(enabled || canEnable); item.getRoot().setClickable(enabled || canEnable);
        if (enabled || canEnable) item.getRoot().setOnClickListener(view -> { if (Boolean.TRUE.equals(model.busy().getValue())) return;
            if (enabled) model.openGroup(group.optLong("id")); else model.enableGroup(group.optLong("id")); });
    }
    private void renderGroupHero(LinearLayout parent, JSONObject group, int count, String role, boolean canManage) {
        ItemCollabHeroBinding item = ItemCollabHeroBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot());
        String name = group.optString("name", getString(R.string.collab_group_unnamed));
        item.title.setText(name); item.avatar.setText(initials(name));
        item.detail.setText(getResources().getQuantityString(R.plurals.collab_group_meta, count, count, roleLabel(role)));
        item.detail.setTextColor(ContextCompat.getColor(this, R.color.zolo_text_secondary));
        item.rename.setVisibility(canManage ? View.VISIBLE : View.GONE);
        item.rename.setOnClickListener(view -> groupName(group));
    }
    private void renderMemberRow(LinearLayout parent, String name, String role, boolean isMe, boolean canRemove, Runnable remove) {
        ItemCollabMemberBinding item = ItemCollabMemberBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot()); item.avatar.setText(initials(name));
        item.name.setText(isMe ? getString(R.string.collab_member_you, name) : name);
        item.role.setText(role); item.role.setTextColor(ContextCompat.getColor(this, R.color.zolo_text_secondary));
        item.remove.setVisibility(canRemove ? View.VISIBLE : View.GONE);
        item.remove.setContentDescription(getString(R.string.collab_remove_member_description, name));
        item.remove.setOnClickListener(view -> remove.run());
    }

    private void sectionHeader(LinearLayout parent, String title, String actionText,
                               int icon, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        boolean stacked = getResources().getConfiguration().fontScale >= 1.3f;
        row.setOrientation(stacked ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(16);
        params.bottomMargin = dp(8);
        parent.addView(row, params);

        TextView titleView = text(title, 20, R.color.zolo_text, true);
        row.addView(titleView, stacked ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleView.setMinHeight(dp(48));
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        if (actionText != null && action != null) {
            MaterialButton button = compactButton(actionText, icon, action);
            if (icon == R.drawable.ic_poll || icon == R.drawable.ic_task) {
                button.setBackgroundTintList(AppCompatResources.getColorStateList(this, R.color.collab_primary_background));
                button.setTextColor(AppCompatResources.getColorStateList(this, R.color.collab_primary_text));
                button.setIconTint(AppCompatResources.getColorStateList(this, R.color.collab_primary_text));
                button.setRippleColorResource(R.color.collab_primary_ripple);
            }
            row.addView(button, new LinearLayout.LayoutParams(stacked ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private LinearLayout card(LinearLayout parent) {
        ItemCollabCardBinding item = ItemCollabCardBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot()); return item.body;
    }

    private MaterialButton compactButton(String text, int icon, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setTextSize(13);
        button.setMaxLines(3);
        button.setAllCaps(false);
        button.setCornerRadius(dp(14));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setTextColor(AppCompatResources.getColorStateList(this, R.color.collab_secondary_text));
        button.setBackgroundTintList(AppCompatResources.getColorStateList(this, R.color.collab_secondary_background));
        button.setRippleColorResource(R.color.collab_ripple);
        trackAction(button, true);
        if (icon != 0) {
            button.setIconResource(icon);
            button.setIconSize(dp(18));
            button.setIconPadding(dp(7));
            button.setIconTint(AppCompatResources.getColorStateList(this, R.color.collab_secondary_text));
        }
        button.setOnClickListener(view -> {
            if (!Boolean.TRUE.equals(model.busy().getValue())) action.run();
        });
        return button;
    }

    private void subtitle(LinearLayout parent, String value) {
        TextView view = text(value, 14, R.color.zolo_text_secondary, false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(14);
        parent.addView(view, params);
    }

    private void emptyState(LinearLayout parent, String title, String detail) {
        LinearLayout content = card(parent);
        content.setGravity(Gravity.CENTER);
        content.setPadding(dp(20), dp(26), dp(20), dp(26));
        compactEmptyState(content, title, detail);
    }

    private void compactEmptyState(LinearLayout parent, String title, String detail) {
        ItemCollabEmptyBinding item = ItemCollabEmptyBinding.inflate(getLayoutInflater(), parent, false);
        parent.addView(item.getRoot()); item.title.setText(title); item.detail.setText(detail);
        item.detail.setTextColor(ContextCompat.getColor(this, R.color.zolo_text_secondary));
    }

    private void statusPill(LinearLayout parent, String value) {
        TextView pill = text(value, 13, R.color.zolo_primary, true);
        pill.setBackgroundResource(R.drawable.bg_pill_soft);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = dp(4);
        params.bottomMargin = dp(16);
        parent.addView(pill, params);
    }

    private void destructiveButton(LinearLayout parent, String value, Runnable action) {
        MaterialButton button = compactButton(value, R.drawable.ic_delete, action);
        button.setTextColor(ContextCompat.getColor(this, R.color.us_danger));
        button.setIconTint(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.us_danger)));
        button.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_surface)));
        button.setStrokeWidth(dp(1));
        button.setStrokeColor(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.us_danger)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        params.bottomMargin = dp(8);
        parent.addView(button, params);
    }

    private void divider(LinearLayout parent) {
        View divider = new View(this);
        divider.setBackgroundColor(ContextCompat.getColor(this, R.color.zolo_outline));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        params.setMarginStart(dp(64));
        parent.addView(divider, params);
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(ContextCompat.getColor(this, color));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private String initials(String name) {
        if (name == null || name.trim().isEmpty()) return "N";
        String[] parts = name.trim().split("\\s+");
        String first = parts[0].substring(0, 1);
        String last = parts.length > 1 ? parts[parts.length - 1].substring(0, 1) : "";
        return (first + last).toUpperCase(Locale.ROOT);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void heading(LinearLayout parent, String text) {
        TextView view = text(text, 21, R.color.zolo_text, true);
        view.setPadding(0, dp(16), 0, dp(8));
        parent.addView(view);
    }

    private void label(LinearLayout parent, String text, int size) {
        TextView view = text(text, size, size >= 18 ? R.color.zolo_text : R.color.zolo_text_secondary,
                size >= 18);
        view.setPadding(0, dp(8), 0, dp(8));
        parent.addView(view);
    }

    private MaterialButton button(LinearLayout parent, String text, Runnable action) {
        MaterialButton button = button(parent, text);
        button.setOnClickListener(view -> {
            if (!Boolean.TRUE.equals(model.busy().getValue())) action.run();
        });
        return button;
    }

    private MaterialButton button(LinearLayout parent, String text) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setCornerRadius(dp(14));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        params.bottomMargin = dp(8);
        parent.addView(button, params);
        return button;
    }

    private EditText field(LinearLayout parent, String hint, String initial, int type) {
        EditText field = new EditText(this);
        field.setInputType(type);
        field.setHint(hint);
        field.setText(initial);
        parent.addView(field);
        return field;
    }

    private boolean validText(EditText field, int maximum) {
        int length = value(field).length();
        if (length > 0 && length <= maximum) return true;
        field.setError(getString(R.string.collab_valid_text, maximum));
        return false;
    }

    private void dismissDatePicker() {
        if (dueDateDialog == null) return;
        dueDateDialog.setOnDismissListener(null); dueDateDialog.setOnCancelListener(null);
        dueDateDialog.dismiss(); dueDateDialog = null;
    }

    private void restoreDueDatePicker() {
        JSONObject pending = model.datePicker();
        if (pending == null || dueDateDialog != null || draftDialog == null || isFinishing() || isDestroyed()) return;
        JSONObject draft = model.draft();
        if (draft == null || !pending.optString("draftId").equals(draft.optString("draftId"))
                || pending.optLong("spaceId") != draft.optLong("spaceId")) { model.cancelDatePicker(); return; }
        LocalDate today = LocalDate.now(TASK_TIME_ZONE);
        LocalDate selected = LocalDate.parse(pending.optString("date"));
        // An overnight recreation must still enforce the original no-past-date rule.
        LocalDate initial = selected.isBefore(today) ? today : selected;
        model.selectPickerDate(initial.toString());
        dueDateDialog = new DatePickerDialog(this, null,
                initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
        Calendar minimum = Calendar.getInstance(); minimum.clear();
        minimum.set(today.getYear(), today.getMonthValue() - 1, today.getDayOfMonth());
        dueDateDialog.getDatePicker().setMinDate(minimum.getTimeInMillis());
        dueDateDialog.getDatePicker().init(initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth(),
                (picker, year, month, day) -> model.selectPickerDate(LocalDate.of(year, month + 1, day).toString()));
        dueDateDialog.setTitle(R.string.collab_due_date);
        DatePickerDialog activePicker = dueDateDialog;
        dueDateDialog.setOnDismissListener(dialog -> { if (dueDateDialog == activePicker) dueDateDialog = null; });
        dueDateDialog.setOnCancelListener(dialog -> {
            if (dueDateDialog == activePicker && !isChangingConfigurations() && !isDestroyed()) model.cancelDatePicker();
        });
        dueDateDialog.show();
        dueDateDialog.getButton(DatePickerDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            if (dueDateDialog != activePicker) return;
            model.cancelDatePicker(); dismissDatePicker();
        });
        dueDateDialog.getButton(DatePickerDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (dueDateDialog != activePicker || Boolean.TRUE.equals(model.busy().getValue())) return;
            if (!model.acceptPickerDate()) { notifyUser(getString(R.string.collab_past_due_date)); return; }
            dismissDatePicker();
            if (draftDialog != null) {
                MaterialButton date = draftDialog.findViewById(R.id.dueDate);
                View clear = draftDialog.findViewById(R.id.clearDueDate);
                String value = text(model.draft(), "dueDate");
                if (date != null) date.setText(dueDateLabel(value.isEmpty() ? null : LocalDate.parse(value)));
                if (clear != null) clear.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
            }
        });
    }

    private String dueDateLabel(LocalDate date) {
        return date == null ? getString(R.string.collab_due_date) : getString(R.string.collab_due_date_value, date.format(TASK_DATE_LABEL));
    }

    private static String value(EditText field) {
        return field.getText().toString().trim();
    }

    private static String text(JSONObject value, String field) {
        return value == null || value.isNull(field) ? "" : value.optString(field);
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }

    private static JSONObject json(Object... pairs) {
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) {
                result.put((String) pairs[i], pairs[i + 1] == null ? JSONObject.NULL : pairs[i + 1]);
            }
            return result;
        } catch (JSONException error) {
            throw new IllegalArgumentException(error);
        }
    }

    private void notifyUser(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private interface FormSubmit {
        boolean submit();
    }
}
