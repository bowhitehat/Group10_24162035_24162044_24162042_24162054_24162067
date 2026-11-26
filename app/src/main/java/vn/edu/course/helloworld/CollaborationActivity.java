package vn.edu.course.helloworld;

import android.Manifest;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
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
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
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
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.socket.client.Socket;
import vn.edu.course.helloworld.databinding.ActivityCollaborationBinding;

public class CollaborationActivity extends AppCompatActivity {
    private static final String EXTRA_SPACE_ID = "zolo.collaboration.space_id";
    private static final String EXTRA_MESSAGE_ID = "zolo.collaboration.message_id";
    private static final String[] TASK_STATES = {"TODO", "IN_PROGRESS", "DONE", "CANCELED"};
    private static final String[] TASK_LABELS = {"Cần làm", "Đang làm", "Hoàn thành", "Đã hủy"};
    private static final ZoneId TASK_TIME_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter TASK_DATE_LABEL = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);
    private ActivityCollaborationBinding binding;
    private CollaborationViewModel model;
    private long shownGroupId;
    private AlertDialog sourceTaskDialog;
    private Runnable pendingLocalRequest;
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
    private final ActivityResultLauncher<String> localNetworkPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable request = pendingLocalRequest;
                pendingLocalRequest = null;
                if (granted && request != null) {
                    request.run();
                } else if (!granted) {
                    notifyUser("Hãy cho phép Zolo truy cập mạng cục bộ để kết nối backend.");
                }
            });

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

        ZoloApi zoloApi = ZoloApi.get(this);

        if (savedInstanceState == null) {
            long spaceId = getIntent().getLongExtra(EXTRA_SPACE_ID, 0);
            model.requestSpace(spaceId);
            model.requestMessage(spaceId, getIntent().getLongExtra(EXTRA_MESSAGE_ID, 0));
        }

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (model.group != null) model.backToGroups();
                else if (model.challenge != null) model.cancelOtp();
                else finish();
            }
        });
        binding.collaborationToolbar.setNavigationIcon(R.drawable.ic_arrow_back);
        binding.collaborationToolbar.setNavigationContentDescription("Quay lại");
        binding.collaborationToolbar.setNavigationOnClickListener(view -> getOnBackPressedDispatcher().onBackPressed());
        binding.collaborationToolbar.getMenu().add("Làm mới").setOnMenuItemClickListener(item -> {
            if (model.group != null) model.openGroup(model.group.optLong("id"));
            else if (model.signedIn) model.loadGroups();
            return true;
        });
        model.screen.observe(this, ignored -> render());
        model.busy.observe(this, busy ->
                binding.collaborationProgress.setVisibility(busy ? View.VISIBLE : View.GONE));
        model.message.observe(this, message -> {
            if (message == null) return;
            notifyUser(message);
            model.message.setValue(null);
        });
        model.friendsToAdd.observe(this, friends -> {
            if (friends == null) return;
            model.friendsToAdd.setValue(null);
            showFriendPicker(friends);
        });
        model.useSharedSession(zoloApi::authenticated);
        model.sourceToView.observe(this, source -> {
            if (source == null) return;
            model.sourceToView.setValue(null);
            new MaterialAlertDialogBuilder(this).setTitle("Tin nhắn gốc")
                    .setMessage(source.optString("content"))
                    .setPositiveButton("Mở hội thoại", (dialog, which) ->
                            startActivity(ChatActivity.forSourceMessage(this, source.optLong("conversationId"),
                                    source.optString("channelName"),
                                    model.group == null ? 0 : model.group.optLong("id"), source.optLong("id"))))
                    .setNegativeButton("Đóng", null).show();
        });
    }

    private void render() {
        if (model.taskSource == null && sourceTaskDialog != null) sourceTaskDialog.dismiss();
        LinearLayout content = binding.collaborationContent;
        content.removeAllViews();
        binding.collaborationToolbar.setTitle(model.group == null
                ? getString(R.string.nav_collaboration) : model.group.optString("name"));
        binding.collaborationToolbar.getMenu().getItem(0).setVisible(model.signedIn);
        long currentGroupId = model.group == null ? 0 : model.group.optLong("id");
        watchRealtimeGroup();
        if (shownGroupId != currentGroupId) binding.collaborationScroll.scrollTo(0, 0);
        shownGroupId = currentGroupId;
        if (!model.signedIn) {
            renderSharedSessionExpired(content);
        } else if (model.group == null) {
            renderGroups(content);
        } else {
            renderGroup(content, model.group);
        }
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
        }
        long spaceId = ZoloApi.get(this).hasSession() && model.signedIn && model.realtimeEnabled && model.group != null
                ? model.group.optLong("id") : 0;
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
        if (!ZoloApi.get(this).hasSession()) model.endSharedSession();
        else setRealtimeSocket(SharedSocketManager.get(this).socket());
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
        heading(content, "Phiên đăng nhập đã hết hạn");
        label(content, "Hãy đăng nhập lại Zolo để tiếp tục dùng Cộng tác.", 16);
        button(content, "Về màn đăng nhập", () -> {
            Intent intent = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            finish();
        });
    }

    private void withLocalNetworkAccess(Runnable request) {
        if (!UiUtils.requiresLocalNetworkPermission(this, getString(R.string.zolo_api_url))
                || checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED) {
            request.run();
            return;
        }
        pendingLocalRequest = request;
        localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
    }

    private void renderGroups(LinearLayout content) {
        String title = model.unispaceEnabled ? "UniSpace của bạn" : "Nhóm của bạn";
        sectionHeader(content, title, model.unispaceEnabled ? null : "Tạo nhóm",
                R.drawable.ic_add_person, model.unispaceEnabled ? null : () -> groupName(null));
        subtitle(content, model.unispaceEnabled
                ? "Chọn không gian để mở bình chọn và công việc chung."
                : "Chọn nhóm để quản lý thành viên và cộng tác cùng nhau.");
        if (model.groupsError != null) {
            LinearLayout errorCard = card(content);
            label(errorCard, model.groupsError, 15);
            button(errorCard, "Thử lại", model::loadGroups);
        } else {
            if (model.groups.length() == 0 && !Boolean.TRUE.equals(model.busy.getValue())) {
                emptyState(content, "Chưa có nhóm nào", "Tạo hoặc tham gia một nhóm để bắt đầu cộng tác.");
            }
        }
        for (int i = 0; i < model.groups.length(); i++) {
            JSONObject group = model.groups.optJSONObject(i);
            renderGroupChoice(content, group);
        }
        if (!model.usingSharedSession) {
            button(content, "Đăng xuất Cộng tác", model::logout);
        } else {
            statusPill(content, "Đang dùng chung phiên đăng nhập Zolo");
        }
    }

    private void renderGroup(LinearLayout content, JSONObject group) {
        JSONArray members = group.optJSONArray("members");
        if (members == null) members = new JSONArray();
        long userId = group.optLong("userId");
        String myRole = group.optString("role");
        boolean legacyManagement = group.optBoolean("legacyManagement", true);
        boolean canManage = legacyManagement && group.optBoolean("canManage");

        renderGroupHero(content, group, members.length(), myRole, canManage);
        sectionHeader(content, "Thành viên", canManage ? "Thêm thành viên" : null,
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
                    () -> confirm("Xóa " + name + " khỏi nhóm?",
                            () -> model.mutateGroup("DELETE", "/members/" + id, null, false)));
            if (i < members.length() - 1) divider(memberCard);
        }
        if (legacyManagement && userId != group.optLong("ownerId")) {
            destructiveButton(content, "Rời nhóm", () -> confirm("Rời nhóm này?",
                    () -> model.mutateGroup("DELETE", "/members/" + userId, null, true)));
        }

        boolean channelAvailable = group.optBoolean("channelAvailable", true);
        JSONArray polls = group.optJSONArray("polls");
        if (polls == null) polls = new JSONArray();
        sectionHeader(content, "Bình chọn", group.optBoolean("canCreatePoll", true) ? "Tạo bình chọn" : null,
                R.drawable.ic_poll, group.optBoolean("canCreatePoll", true) ? this::newPoll : null);
        LinearLayout pollCard = card(content);
        if (!channelAvailable) label(pollCard, "Kênh bình chọn đã lưu trữ hoặc không khả dụng.", 15);
        if (polls.length() == 0) compactEmptyState(pollCard, "Chưa có bình chọn", "Tạo câu hỏi để cả nhóm cùng quyết định.");
        for (int i = 0; i < polls.length(); i++) renderPoll(pollCard, polls.optJSONObject(i));

        JSONArray tasks = group.optJSONArray("tasks");
        if (tasks == null) tasks = new JSONArray();
        sectionHeader(content, "Công việc", group.optBoolean("canCreateTask", true) ? "Tạo công việc" : null,
                R.drawable.ic_task, group.optBoolean("canCreateTask", true) ? () -> editTask(null) : null);
        LinearLayout taskCard = card(content);
        if (tasks.length() == 0) compactEmptyState(taskCard, "Chưa có công việc", "Giao việc, đặt hạn và theo dõi tiến độ tại đây.");
        for (int i = 0; i < tasks.length(); i++) renderTask(taskCard, tasks.optJSONObject(i));
        if (model.taskSource != null && sourceTaskDialog == null) editTask(null, model.taskSource);
    }

    private void renderPoll(LinearLayout content, JSONObject poll) {
        String status = poll.optString("status");
        boolean open = "OPEN".equals(status);
        String path = "/polls/" + poll.optLong("id");
        String statusLabel = open ? "Đang mở" : ("CANCELED".equals(status) ? "Đã hủy" : "Đã đóng");
        label(content, poll.optString("question") + " · " + statusLabel, 18);
        JSONArray options = poll.optJSONArray("options");
        for (int i = 0; i < options.length(); i++) {
            JSONObject option = options.optJSONObject(i);
            String result = option.optString("label") + " · " + option.optInt("votes") + " phiếu";
            if (option.optBoolean("selected")) result += " · Bạn đã chọn";
            if (open && model.group.optBoolean("channelAvailable", true) && model.group.optBoolean("canWrite", true)) {
                button(content, result, () -> model.mutateGroup("PUT", path + "/vote",
                        json("optionId", option.optLong("id")), false));
            } else {
                label(content, result, 16);
            }
        }
        if (poll.optBoolean("canClose")) {
            button(content, "Đóng bình chọn", () -> confirm("Đóng bình chọn này?",
                    () -> model.mutateGroup("POST", path + "/close", null, false)));
        }
    }

    private void renderTask(LinearLayout content, JSONObject task) {
        String path = "/tasks/" + task.optLong("id");
        String state = task.optString("status");
        label(content, task.optString("title") + " · " + TASK_LABELS[statusIndex(state)], 18);
        String description = text(task, "description");
        if (!description.isEmpty()) label(content, description, 16);
        String assignee = text(task, "assigneeName");
        String due = text(task, "dueDate");
        label(content, (assignee.isEmpty() ? "Chưa giao" : "Phụ trách: " + assignee)
                + (due.isEmpty() ? "" : " · Hạn " + due), 16);
        if (task.optBoolean("canUpdateStatus")) {
            button(content, "Cập nhật trạng thái", () -> {
                String[] labels = task.optBoolean("canEdit") ? TASK_LABELS
                        : new String[]{TASK_LABELS[0], TASK_LABELS[1], TASK_LABELS[2]};
                new MaterialAlertDialogBuilder(this).setTitle("Trạng thái")
                        .setSingleChoiceItems(labels, statusIndex(state), (dialog, index) -> {
                            dialog.dismiss();
                            model.mutateGroup("PATCH", path + "/status", json("status", TASK_STATES[index]), false);
                        }).setNegativeButton("Hủy", null).show();
            });
        }
        if (task.optBoolean("canEdit")) button(content, "Sửa công việc", () -> editTask(task));
        long sourceId = task.optLong("sourceMessageId");
        if (sourceId > 0) button(content, "Xem tin nhắn gốc", () -> model.viewSourceMessage(sourceId));
    }

    private void groupName(JSONObject group) {
        LinearLayout form = panel();
        EditText name = field(form, "Tên nhóm", group == null ? "" : group.optString("name"),
                InputType.TYPE_CLASS_TEXT);
        form(group == null ? "Tạo nhóm" : "Đổi tên nhóm", form, () -> {
            if (!validText(name, 120)) return false;
            JSONObject data = json("name", value(name));
            if (group == null) model.createGroup(data);
            else model.mutateGroup("PATCH", "", data, false);
            return true;
        });
    }

    private void showFriendPicker(JSONArray friends) {
        if (model.group == null) return;
        JSONArray members = model.group.optJSONArray("members");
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
            notifyUser("Danh bạ không có bạn nào khác để thêm");
            return;
        }
        new MaterialAlertDialogBuilder(this).setTitle("Chọn bạn")
                .setItems(labels.toArray(new String[0]), (dialog, index) ->
                        model.mutateGroup("POST", "/members", json("userId", ids.get(index)), false))
                .setNegativeButton("Hủy", null).show();
    }

    private void newPoll() {
        LinearLayout form = panel();
        EditText question = field(form, "Câu hỏi", "", InputType.TYPE_CLASS_TEXT);
        EditText options = field(form, "Mỗi lựa chọn một dòng", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        options.setMinLines(3);
        pollTaskForm("Tạo bình chọn", form, "POST", "/polls", () -> {
            if (!validText(question, 500)) return null;
            JSONArray choices = new JSONArray();
            Set<String> uniqueChoices = new HashSet<>();
            for (String line : value(options).split("\\R")) {
                String choice = line.trim();
                if (choice.isEmpty()) continue;
                if (choice.length() > 300) {
                    options.setError("Mỗi lựa chọn tối đa 300 ký tự");
                    return null;
                }
                if (!uniqueChoices.add(choice.toLowerCase(Locale.ROOT))) {
                    options.setError("Các lựa chọn không được trùng nhau");
                    return null;
                }
                choices.put(choice);
            }
            if (choices.length() < 2 || choices.length() > 10) {
                options.setError("Nhập từ 2 đến 10 lựa chọn");
                return null;
            }
            return json("question", value(question), "options", choices);
        });
    }

    private void editTask(JSONObject task) {
        editTask(task, null);
    }

    private void editTask(JSONObject task, JSONObject source) {
        LinearLayout form = panel();
        String sourceText = text(source, "content").trim();
        if (source != null) label(form, "Tin nhắn gốc · " + source.optString("channelName"), 16);
        String titleText = source == null ? text(task, "title") : truncate(sourceText.replaceAll("\\s+", " "), 200);
        String descriptionText = source == null ? text(task, "description") : truncate(sourceText, 4000);
        EditText title = field(form, "Tên công việc", titleText, InputType.TYPE_CLASS_TEXT);
        EditText description = field(form, "Mô tả (tùy chọn)", descriptionText,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        String savedDueDate = text(task, "dueDate");
        LocalDate[] dueDate = {savedDueDate.isEmpty() ? null : LocalDate.parse(savedDueDate)};
        MaterialButton chooseDueDate = button(form, dueDateLabel(dueDate[0]));
        MaterialButton clearDueDate = button(form, "Bỏ hạn");
        clearDueDate.setOnClickListener(view -> {
            dueDate[0] = null;
            chooseDueDate.setText(dueDateLabel(null));
            view.setVisibility(View.GONE);
        });
        clearDueDate.setVisibility(dueDate[0] == null ? View.GONE : View.VISIBLE);
        chooseDueDate.setOnClickListener(view -> showDueDatePicker(dueDate[0], date -> {
            dueDate[0] = date;
            chooseDueDate.setText(dueDateLabel(date));
            clearDueDate.setVisibility(View.VISIBLE);
        }));
        JSONArray members = model.group.optJSONArray("members");
        String[] labels = new String[members.length() + 1];
        labels[0] = "Chưa giao";
        for (int i = 0; i < members.length(); i++) labels[i + 1] = members.optJSONObject(i).optString("displayName");
        int[] selected = {task == null ? 0 : memberIndex(members, task.optLong("assigneeId")) + 1};
        MaterialButton assignee = button(form, labels[selected[0]]);
        assignee.setOnClickListener(view -> new MaterialAlertDialogBuilder(this).setTitle("Người phụ trách")
                .setSingleChoiceItems(labels, selected[0], (dialog, index) -> {
                    selected[0] = index;
                    assignee.setText(labels[index]);
                    dialog.dismiss();
                }).setNegativeButton("Hủy", null).show());
        String method = task == null ? "POST" : "PUT";
        String path = source != null ? "/tasks/from-message" : task == null ? "/tasks" : "/tasks/" + task.optLong("id");
        AlertDialog dialog = pollTaskForm(task == null ? "Tạo công việc" : "Sửa công việc", form, method, path, () -> {
            if (!validText(title, 200)) return null;
            String enteredDescription = value(description);
            if (enteredDescription.length() > 4000) {
                description.setError("Mô tả tối đa 4000 ký tự");
                return null;
            }
            String date = dueDate[0] == null ? null : dueDate[0].toString();
            if (date != null && !date.equals(savedDueDate) && dueDate[0].isBefore(LocalDate.now(TASK_TIME_ZONE))) {
                notifyUser("Hạn công việc phải từ hôm nay trở đi");
                return null;
            }
            Long assigneeId = selected[0] == 0 ? null : members.optJSONObject(selected[0] - 1).optLong("id");
            if (source != null) return json("title", value(title), "description", emptyToNull(enteredDescription),
                    "dueDate", date, "assigneeId", assigneeId, "messageId", source.optLong("id"),
                    "requestId", model.taskRequestId);
            return json("title", value(title), "description", emptyToNull(enteredDescription),
                    "dueDate", date, "assigneeId", assigneeId);
        });
        if (source != null) {
            sourceTaskDialog = dialog;
            dialog.setOnDismissListener(ignored -> {
                sourceTaskDialog = null;
                if (!isChangingConfigurations()) model.clearTaskSource();
            });
        }
    }

    private static String truncate(String text, int limit) {
        if (text.length() <= limit) return text;
        int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
        return text.substring(0, end);
    }

    @Override
    protected void onDestroy() {
        realtimeSocket = null;
        if (sourceTaskDialog != null) {
            sourceTaskDialog.setOnDismissListener(null);
            sourceTaskDialog.dismiss();
            sourceTaskDialog = null;
        }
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

    private static String roleLabel(String role) {
        if ("OWNER".equals(role)) return "Chủ nhóm";
        if ("ADMIN".equals(role)) return "Quản trị viên";
        return "Thành viên";
    }

    private void form(String title, LinearLayout content, FormSubmit submit) {
        AlertDialog dialog = openForm(title, content);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!Boolean.TRUE.equals(model.busy.getValue()) && submit.submit()) dialog.dismiss();
        });
    }

    private AlertDialog pollTaskForm(String title, LinearLayout content, String method, String path,
                              Supplier<JSONObject> payload) {
        AlertDialog dialog = openForm(title, content);
        View save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        View cancel = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        save.setOnClickListener(view -> {
            if (Boolean.TRUE.equals(model.busy.getValue())) return;
            JSONObject body = payload.get();
            if (body == null) return;
            save.setEnabled(false);
            cancel.setEnabled(false);
            dialog.setCancelable(false);
            model.submitGroupForm(method, path, body, dialog::dismiss, error -> {
                if (isDestroyed()) return;
                if (model.signedIn) {
                    save.setEnabled(true);
                    cancel.setEnabled(true);
                    dialog.setCancelable(true);
                } else {
                    dialog.dismiss();
                }
                notifyUser(error);
            });
        });
        return dialog;
    }

    private AlertDialog openForm(String title, LinearLayout content) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(content);
        return new MaterialAlertDialogBuilder(this).setTitle(title).setView(scroll)
                .setNegativeButton("Hủy", null).setPositiveButton("Lưu", null).show();
    }

    private void confirm(String title, Runnable action) {
        new MaterialAlertDialogBuilder(this).setTitle(title).setNegativeButton("Hủy", null)
                .setPositiveButton("Xác nhận", (dialog, index) -> action.run()).show();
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
        long id = group.optLong("id");
        String name = group.optString("name", "Nhóm chưa đặt tên");
        boolean enabled = group.optBoolean("enabled", true);
        boolean canEnable = group.optBoolean("canEnable");
        LinearLayout row = card(parent);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView avatar = avatar(name, false);
        row.addView(avatar);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoParams.setMarginStart(dp(14));
        info.setLayoutParams(infoParams);
        TextView title = text(name, 16, R.color.zolo_text, true);
        info.addView(title);
        String description = enabled ? "Mở không gian cộng tác"
                : canEnable ? "Chạm để bật Cộng tác" : "Cộng tác chưa được bật";
        TextView subtitle = text(description, 13, R.color.zolo_text_secondary, false);
        subtitle.setPadding(0, dp(4), 0, 0);
        info.addView(subtitle);
        row.addView(info);

        TextView chevron = text("›", 30, enabled || canEnable ? R.color.zolo_primary : R.color.zolo_disabled, false);
        chevron.setGravity(Gravity.CENTER);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(36), dp(48)));

        MaterialCardView wrapper = (MaterialCardView) row.getParent();
        wrapper.setClickable(enabled || canEnable);
        wrapper.setFocusable(enabled || canEnable);
        if (enabled) wrapper.setOnClickListener(view -> model.openGroup(id));
        else if (canEnable) wrapper.setOnClickListener(view -> model.enableGroup(id));
    }

    private void renderGroupHero(LinearLayout parent, JSONObject group, int memberCount,
                                 String role, boolean canManage) {
        LinearLayout hero = card(parent);
        hero.setPadding(dp(18), dp(18), dp(18), dp(16));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        String name = group.optString("name", "Nhóm");
        top.addView(avatar(name, true));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoParams.setMarginStart(dp(16));
        info.setLayoutParams(infoParams);
        info.addView(text(name, 21, R.color.zolo_text, true));
        TextView meta = text(memberCount + " thành viên · " + roleLabel(role),
                13, R.color.zolo_text_secondary, false);
        meta.setPadding(0, dp(5), 0, 0);
        info.addView(meta);
        top.addView(info);

        if (canManage) {
            MaterialButton rename = compactButton("Đổi tên nhóm", R.drawable.ic_edit, () -> groupName(group));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
            params.topMargin = dp(16);
            hero.addView(rename, params);
        }
    }

    private void renderMemberRow(LinearLayout parent, String name, String role, boolean isMe,
                                 boolean canRemove, Runnable remove) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));
        parent.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(68)));

        row.addView(avatar(name, false));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoParams.setMarginStart(dp(14));
        info.setLayoutParams(infoParams);
        info.addView(text(name + (isMe ? " (Bạn)" : ""), 15, R.color.zolo_text, true));
        TextView roleView = text(role, 13, R.color.zolo_text_secondary, false);
        roleView.setPadding(0, dp(3), 0, 0);
        info.addView(roleView);
        row.addView(info);

        if (canRemove) {
            MaterialButton removeButton = compactButton("Xóa", R.drawable.ic_delete, remove);
            removeButton.setTextColor(ContextCompat.getColor(this, R.color.zolo_coral));
            removeButton.setIconTint(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_coral)));
            removeButton.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_surface)));
            row.addView(removeButton, new LinearLayout.LayoutParams(dp(110), dp(44)));
        }
    }

    private void sectionHeader(LinearLayout parent, String title, String actionText,
                               int icon, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(14);
        params.bottomMargin = dp(8);
        parent.addView(row, params);

        TextView titleView = text(title, 20, R.color.zolo_text, true);
        row.addView(titleView, new LinearLayout.LayoutParams(0, dp(48), 1f));
        titleView.setGravity(Gravity.CENTER_VERTICAL);
        if (actionText != null && action != null) {
            row.addView(compactButton(actionText, icon, action),
                    new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        }
    }

    private LinearLayout card(LinearLayout parent) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.zolo_surface));
        card.setStrokeColor(ContextCompat.getColor(this, R.color.zolo_outline));
        card.setStrokeWidth(dp(1));
        card.setRadius(dp(18));
        card.setCardElevation(0);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(12);
        parent.addView(card, cardParams);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.addView(content, new MaterialCardView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return content;
    }

    private TextView avatar(String name, boolean large) {
        TextView avatar = new TextView(this);
        int size = dp(large ? 64 : 48);
        avatar.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        avatar.setBackgroundResource(large ? R.drawable.bg_circle_primary : R.drawable.bg_circle_soft);
        avatar.setGravity(Gravity.CENTER);
        avatar.setText(initials(name));
        avatar.setTextColor(ContextCompat.getColor(this, large ? R.color.white : R.color.zolo_primary));
        avatar.setTextSize(large ? 21 : 16);
        avatar.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return avatar;
    }

    private MaterialButton compactButton(String text, int icon, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(text);
        button.setTextSize(13);
        button.setMaxLines(1);
        button.setAllCaps(false);
        button.setCornerRadius(dp(14));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setTextColor(ContextCompat.getColor(this, R.color.zolo_primary));
        button.setBackgroundTintList(ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.zolo_primary_soft)));
        if (icon != 0) {
            button.setIconResource(icon);
            button.setIconSize(dp(18));
            button.setIconPadding(dp(7));
            button.setIconTint(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_primary)));
        }
        button.setOnClickListener(view -> {
            if (!Boolean.TRUE.equals(model.busy.getValue())) action.run();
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
        TextView titleView = text(title, 15, R.color.zolo_text, true);
        titleView.setGravity(Gravity.CENTER);
        parent.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView detailView = text(detail, 13, R.color.zolo_text_secondary, false);
        detailView.setGravity(Gravity.CENTER);
        detailView.setPadding(0, dp(5), 0, dp(4));
        parent.addView(detailView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void statusPill(LinearLayout parent, String value) {
        TextView pill = text(value, 13, R.color.zolo_primary, true);
        pill.setBackgroundResource(R.drawable.bg_pill_soft);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(14), dp(9), dp(14), dp(9));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = dp(4);
        params.bottomMargin = dp(18);
        parent.addView(pill, params);
    }

    private void destructiveButton(LinearLayout parent, String value, Runnable action) {
        MaterialButton button = compactButton(value, R.drawable.ic_delete, action);
        button.setTextColor(ContextCompat.getColor(this, R.color.zolo_coral));
        button.setIconTint(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_coral)));
        button.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_surface)));
        button.setStrokeWidth(dp(1));
        button.setStrokeColor(ColorStateList.valueOf(ContextCompat.getColor(this, R.color.zolo_coral)));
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
        params.setMarginStart(dp(62));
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
        view.setPadding(0, dp(8), 0, dp(6));
        parent.addView(view);
    }

    private MaterialButton button(LinearLayout parent, String text, Runnable action) {
        MaterialButton button = button(parent, text);
        button.setOnClickListener(view -> {
            if (!Boolean.TRUE.equals(model.busy.getValue())) action.run();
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
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
        params.topMargin = dp(5);
        params.bottomMargin = dp(5);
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

    private static boolean validText(EditText field, int maximum) {
        int length = value(field).length();
        if (length > 0 && length <= maximum) return true;
        field.setError("Nhập từ 1 đến " + maximum + " ký tự");
        return false;
    }

    private void showDueDatePicker(LocalDate current, Consumer<LocalDate> onSelect) {
        LocalDate today = LocalDate.now(TASK_TIME_ZONE);
        LocalDate initial = current == null || current.isBefore(today) ? today : current;
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, day) ->
                onSelect.accept(LocalDate.of(year, month + 1, day)),
                initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
        Calendar minimum = Calendar.getInstance();
        minimum.clear();
        minimum.set(today.getYear(), today.getMonthValue() - 1, today.getDayOfMonth());
        picker.getDatePicker().setMinDate(minimum.getTimeInMillis());
        picker.setTitle("Chọn ngày đến hạn");
        picker.show();
    }

    private static String dueDateLabel(LocalDate date) {
        return date == null ? "Chọn ngày đến hạn" : "Hạn " + date.format(TASK_DATE_LABEL);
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
