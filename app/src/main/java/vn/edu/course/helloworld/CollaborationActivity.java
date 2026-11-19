package vn.edu.course.helloworld;

import android.Manifest;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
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
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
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
        model.connect(getString(R.string.zolo_api_url), deviceId());
        ZoloApi zoloApi = ZoloApi.get(this);
        if (zoloApi.hasSession()) model.useSharedSession(zoloApi::authenticated);
        setRealtimeSocket(SharedSocketManager.get(this).socket());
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
        model.sourceToView.observe(this, source -> {
            if (source == null) return;
            model.sourceToView.setValue(null);
            new MaterialAlertDialogBuilder(this).setTitle("Tin nhắn gốc")
                    .setMessage(source.optString("content"))
                    .setPositiveButton("Mở hội thoại", (dialog, which) ->
                            startActivity(ChatActivity.newIntent(this, source.optLong("conversationId"),
                                    source.optString("channelName"),
                                    model.group == null ? 0 : model.group.optLong("id"))))
                    .setNegativeButton("Đóng", null).show();
        });
    }

    private String deviceId() {
        android.content.SharedPreferences settings = getSharedPreferences("zolo_collaboration", MODE_PRIVATE);
        String id = settings.getString("device_id", null);
        if (id != null) return id;
        id = UUID.randomUUID().toString();
        settings.edit().putString("device_id", id).apply();
        return id;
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
            if (model.usingSharedSession) renderSharedSessionExpired(content);
            else renderLogin(content);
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
                    realtimeSocket, realtimeMain, this::scheduleRealtimeReload);
        }
        long spaceId = model.signedIn && model.realtimeEnabled && model.group != null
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

    private void renderLogin(LinearLayout content) {
        heading(content, "Đăng nhập Cộng tác");
        if (model.challenge != null) {
            label(content, "Nhập mã đã gửi tới " + model.challenge.optString("maskedDestination"), 16);
            EditText code = field(content, "Mã OTP (6 số)", "", InputType.TYPE_CLASS_NUMBER);
            button(content, "Xác minh", () -> {
                String otp = value(code);
                if (otp.matches("[0-9]{6}")) withLocalNetworkAccess(() -> model.verifyOtp(otp));
                else code.setError("Nhập đủ 6 số");
            });
            return;
        }
        label(content, "Dùng tài khoản Zolo trên máy chủ để làm việc cùng nhóm.", 16);
        EditText account = field(content, "Email hoặc số điện thoại", "", InputType.TYPE_CLASS_TEXT);
        EditText password = field(content, "Mật khẩu", "",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        button(content, "Đăng nhập", () -> {
            if (value(account).isEmpty() || password.length() == 0) {
                notifyUser("Nhập tài khoản và mật khẩu");
                return;
            }
            String username = value(account);
            String secret = password.getText().toString();
            withLocalNetworkAccess(() -> model.login(username, secret));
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
        heading(content, model.unispaceEnabled ? "UniSpace của bạn" : "Nhóm của bạn");
        if (model.groupsError != null) {
            label(content, model.groupsError, 16);
            button(content, "Thử lại", model::loadGroups);
        } else {
            if (!model.unispaceEnabled) button(content, "Tạo nhóm", () -> groupName(null));
            if (model.groups.length() == 0 && !Boolean.TRUE.equals(model.busy.getValue())) {
                label(content, "Chưa có nhóm nào.", 16);
            }
        }
        for (int i = 0; i < model.groups.length(); i++) {
            JSONObject group = model.groups.optJSONObject(i);
            String name = group.optString("name");
            long id = group.optLong("id");
            if (group.optBoolean("enabled", true)) {
                button(content, name, () -> model.openGroup(id));
            } else if (group.optBoolean("canEnable")) {
                button(content, "Bật Cộng tác · " + name, () -> model.enableGroup(id));
            } else {
                label(content, name + " · Chưa bật Cộng tác", 16);
            }
        }
        if (!model.usingSharedSession) {
            button(content, "Đăng xuất Cộng tác", model::logout);
        } else {
            label(content, "Đang dùng chung phiên đăng nhập Zolo", 14);
        }
    }

    private void renderGroup(LinearLayout content, JSONObject group) {
        JSONArray members = group.optJSONArray("members");
        long userId = group.optLong("userId");
        String myRole = group.optString("role");
        boolean legacyManagement = group.optBoolean("legacyManagement", true);
        heading(content, "Thành viên");
        if (legacyManagement && group.optBoolean("canManage")) {
            button(content, "Đổi tên nhóm", () -> groupName(group));
            button(content, "Thêm bạn vào nhóm", model::pickFriend);
        }
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            String name = member.optString("displayName");
            String role = member.optString("role");
            long id = member.optLong("id");
            label(content, name + " · " + roleLabel(role) + (id == userId ? " · Bạn" : ""), 16);
            if (legacyManagement && id != userId && !"OWNER".equals(role)
                    && ("OWNER".equals(myRole) || ("ADMIN".equals(myRole) && "MEMBER".equals(role)))) {
                button(content, "Xóa " + name, () -> confirm("Xóa " + name + " khỏi nhóm?",
                        () -> model.mutateGroup("DELETE", "/members/" + id, null, false)));
            }
        }
        if (legacyManagement && userId != group.optLong("ownerId")) {
            button(content, "Rời nhóm", () -> confirm("Rời nhóm này?",
                    () -> model.mutateGroup("DELETE", "/members/" + userId, null, true)));
        }

        heading(content, "Bình chọn");
        boolean channelAvailable = group.optBoolean("channelAvailable", true);
        if (group.optBoolean("canCreatePoll", true)) button(content, "Tạo bình chọn", this::newPoll);
        if (!channelAvailable) label(content, "Kênh bình chọn đã lưu trữ hoặc không khả dụng.", 16);
        JSONArray polls = group.optJSONArray("polls");
        if (polls.length() == 0) label(content, "Chưa có bình chọn.", 16);
        for (int i = 0; i < polls.length(); i++) renderPoll(content, polls.optJSONObject(i));

        heading(content, "Công việc");
        if (group.optBoolean("canCreateTask", true)) button(content, "Tạo công việc", () -> editTask(null));
        JSONArray tasks = group.optJSONArray("tasks");
        if (tasks.length() == 0) label(content, "Chưa có công việc.", 16);
        for (int i = 0; i < tasks.length(); i++) renderTask(content, tasks.optJSONObject(i));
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
            if (open && model.group.optBoolean("channelAvailable", true)) {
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

    private void heading(LinearLayout parent, String text) {
        label(parent, text, 22);
    }

    private void label(LinearLayout parent, String text, int size) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setPadding(0, 12, 0, 8);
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
        parent.addView(button);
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
