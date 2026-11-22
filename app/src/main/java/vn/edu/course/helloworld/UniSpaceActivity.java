package vn.edu.course.helloworld;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.function.Consumer;

import vn.edu.course.helloworld.databinding.ActivityUniSpaceBinding;

public class UniSpaceActivity extends AppCompatActivity {
    private final UniSpaceApi api = UniSpaceApi.INSTANCE;
    private ActivityUniSpaceBinding binding;
    private long spaceId;
    private boolean busy;
    private boolean viewingAudit;
    private Runnable afterLocalNetworkPermission;
    private Consumer<String> localNetworkFailure;
    private final ActivityResultLauncher<String> localNetworkPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable resumeRequest = afterLocalNetworkPermission;
                afterLocalNetworkPermission = null;
                Consumer<String> onDenied = localNetworkFailure;
                localNetworkFailure = null;
                if (granted) {
                    if (resumeRequest != null) resumeRequest.run();
                } else {
                    showError("Cho phép Zolo truy cập Thiết bị ở gần để kết nối backend local. "
                            + "Bạn có thể bật quyền trong Cài đặt ứng dụng.", onDenied);
                }
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityUniSpaceBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api.configure(this);
        if (savedInstanceState != null) {
            spaceId = savedInstanceState.getLong("spaceId");
            viewingAudit = savedInstanceState.getBoolean("viewingAudit");
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (viewingAudit) {
                    loadSpace(spaceId);
                } else if (spaceId == 0) {
                    finish();
                } else {
                    loadList();
                }
            }
        });
        binding.spaceBack.setOnClickListener(view -> getOnBackPressedDispatcher().onBackPressed());
        binding.spaceRefresh.setOnClickListener(view -> reload());
        reload();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong("spaceId", spaceId);
        outState.putBoolean("viewingAudit", viewingAudit);
    }

    private void reload() {
        if (!api.isSignedIn()) {
            renderLogin();
        } else if (spaceId == 0) {
            loadList();
        } else if (viewingAudit) {
            loadAudit(spaceId, 0);
        } else {
            loadSpace(spaceId);
        }
    }

    private void renderLogin() {
        viewingAudit = false;
        spaceId = 0;
        resetContent("UniSpace");
        label("Phiên Zolo đã hết hạn", true);
        label("Hãy đăng nhập lại Zolo để mở các UniSpace của bạn.", false);
        button(binding.spaceContent, "Về màn đăng nhập", () -> {
            startActivity(new android.content.Intent(this, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        });
    }

    private void loadList() {
        run(() -> api.spaces("GET", "", null), result -> {
            spaceId = 0;
            viewingAudit = false;
            resetContent("UniSpace");
            label("Xin chào, " + api.displayName(), true);
            button(binding.spaceContent, "+ Tạo UniSpace", () -> nameDialog(
                    "Tạo UniSpace", "", "", 120, 500, "POST", "", this::loadList));
            JSONArray spaces = (JSONArray) result;
            if (spaces.length() == 0) {
                label("Bạn chưa tham gia UniSpace nào.", false);
            }
            for (int i = 0; i < spaces.length(); i++) {
                JSONObject space = spaces.optJSONObject(i);
                long id = space.optLong("id");
                card(space.optString("name"), space.optString("description", ""), () -> loadSpace(id));
            }
            label("Đang dùng chung phiên đăng nhập Zolo", false);
        });
    }

    private void loadSpace(long id) {
        run(() -> api.spaces("GET", "/" + id, null), result -> {
            spaceId = id;
            viewingAudit = false;
            renderSpace((JSONObject) result);
        });
    }

    private void renderSpace(JSONObject space) {
        resetContent(space.optString("name"));
        String description = space.optString("description", "");
        if (!description.isEmpty()) label(description, false);

        JSONObject access = space.optJSONObject("access");
        JSONObject role = access.optJSONObject("role");
        JSONObject permissions = role == null ? new JSONObject() : role.optJSONObject("permissions");
        boolean owner = access.optBoolean("isOwner");
        boolean manageChannels = owner || permissions.optBoolean("manageChannels");
        boolean manageMembers = owner || permissions.optBoolean("manageMembers");
        label("Vai trò của bạn · " + (owner ? "Owner" : roleName(role)), false);
        String base = "/" + spaceId;
        Runnable refresh = () -> loadSpace(spaceId);

        if (manageChannels || manageMembers) {
            button(binding.spaceContent, "Nhật ký quản trị", () -> loadAudit(spaceId, 0));
        }
        label("Kênh", true);
        button(binding.spaceContent, "Mở Cộng tác", () ->
                startActivity(CollaborationActivity.forSpace(this, spaceId)));
        JSONArray channels = space.optJSONArray("channels");
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            card("# " + channel.optString("name"), channel.optString("description", ""),
                    () -> openChannel(channel, base, manageChannels, refresh));
        }
        if (manageChannels) {
            button(binding.spaceContent, "+ Tạo kênh", () -> nameDialog(
                    "Tạo kênh", "", "", 100, 300, "POST", base + "/channels", refresh));
            JSONArray archived = space.optJSONArray("archivedChannels");
            int count = archived == null ? 0 : archived.length();
            button(binding.spaceContent, "Kênh đã lưu trữ (" + count + ")",
                    () -> archivedChannels(archived, base, refresh));
        }

        label("Thành viên", true);
        JSONArray members = space.optJSONArray("members");
        JSONArray roles = space.optJSONArray("roles");
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            JSONObject memberRole = member.optJSONObject("role");
            long id = member.optLong("userId");
            boolean isOther = id != api.userId() && id != space.optLong("ownerId");
            boolean canRemove = isOther && (owner || (manageMembers
                    && (memberRole == null || memberRole.optBoolean("isDefault"))));
            card(member.optString("displayName"),
                    "@" + member.optString("username") + " · " + roleName(memberRole),
                    canRemove ? () -> memberActions(member, roles, base, owner, refresh) : null);
        }
        if (manageMembers) {
            button(binding.spaceContent, "+ Thêm thành viên", () -> addMember(base, refresh));
        }

        label("Vai trò", true);
        for (int i = 0; i < roles.length(); i++) {
            JSONObject item = roles.optJSONObject(i);
            JSONObject flags = item.optJSONObject("permissions");
            String details = flags.optBoolean("manageChannels") ? "Quản lý kênh" : "";
            if (flags.optBoolean("manageMembers")) {
                details = details.isEmpty() ? "Quản lý thành viên" : details + " · Quản lý thành viên";
            }
            String summary = details.isEmpty() ? "Xem UniSpace và các kênh" : details;
            summary += "\n" + item.optInt("memberCount") + " thành viên";
            boolean editable = owner && !item.optBoolean("isSystem", true);
            card(item.optString("name"), summary,
                    editable ? () -> roleActions(item, roles, base, refresh) : null);
        }
        if (owner) {
            button(binding.spaceContent, "+ Tạo vai trò", () -> editRole(null, base, refresh));
            button(binding.spaceContent, "Chuyển quyền Owner", () -> transferOwner(members, base, refresh));
            button(binding.spaceContent, "Sửa thông tin UniSpace", () -> nameDialog(
                    "Sửa UniSpace", space.optString("name"), description, 120, 500, "PATCH", base, refresh));
            button(binding.spaceContent, "Lưu trữ UniSpace", () -> confirm(
                    "Lưu trữ UniSpace?", "Thành viên sẽ mất quyền truy cập UniSpace và các kênh.",
                    () -> mutate("DELETE", base, null, this::loadList)));
        } else {
            button(binding.spaceContent, "Rời UniSpace", () -> confirm(
                    "Rời UniSpace?", "Bạn cần được thêm lại để xem các kênh.",
                    () -> mutate("DELETE", base + "/members/me", null, this::loadList)));
        }
    }

    private void transferOwner(JSONArray members, String base, Runnable refresh) {
        java.util.List<JSONObject> candidates = new java.util.ArrayList<>();
        java.util.List<String> names = new java.util.ArrayList<>();
        for (int i = 0; i < members.length(); i++) {
            JSONObject member = members.optJSONObject(i);
            if (member.optLong("userId") != api.userId()) {
                candidates.add(member);
                names.add(member.optString("displayName") + " (@" + member.optString("username") + ")");
            }
        }
        if (candidates.isEmpty()) {
            new MaterialAlertDialogBuilder(this).setTitle("Chuyển quyền Owner")
                    .setMessage("Thêm ít nhất một thành viên để chọn người tiếp quản.")
                    .setPositiveButton("Đóng", null).show();
            return;
        }
        new MaterialAlertDialogBuilder(this).setTitle("Chọn người tiếp quản")
                .setItems(names.toArray(new String[0]), (dialog, index) -> {
                    JSONObject successor = candidates.get(index);
                    LinearLayout fields = form();
                    TextView explanation = new TextView(this);
                    explanation.setText("Chuyển quyền Owner cho " + names.get(index)
                            + "?\nBạn sẽ trở thành Admin và có thể rời UniSpace. "
                            + "Người tiếp quản sẽ quản lý vai trò và cài đặt của nhóm.");
                    fields.addView(explanation);
                    mutationDialog("Xác nhận chuyển Owner", "Chuyển quyền", fields,
                            "POST", base + "/owner",
                            () -> new JSONObject().put("newOwnerId", successor.optLong("userId")), refresh);
                }).setNegativeButton("Hủy", null).show();
    }

    private void loadAudit(long id, long before) {
        String path = "/" + id + "/audit?limit=20" + (before > 0 ? "&before=" + before : "");
        run(() -> api.spaces("GET", path, null), result -> {
            viewingAudit = true;
            spaceId = id;
            resetContent("Nhật ký quản trị");
            JSONObject page = (JSONObject) result;
            JSONArray items = page.optJSONArray("items");
            button(binding.spaceContent, "Về UniSpace", () -> loadSpace(id));
            if (items == null || items.length() == 0) {
                label("Chưa có hoạt động quản trị.", false);
            } else {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject entry = items.optJSONObject(i);
                    card(entry.optString("summary"),
                            entry.optString("actorName") + " (@" + entry.optString("actorUsername") + ")"
                                    + "\n" + auditTime(entry.optString("createdAt")), null);
                }
            }
            long next = page.optLong("nextBefore");
            if (next > 0) {
                button(binding.spaceContent, "Xem hoạt động cũ hơn", () -> loadAudit(id, next));
            }
            if (before > 0) {
                button(binding.spaceContent, "Về hoạt động mới nhất", () -> loadAudit(id, 0));
            }
        });
    }

    private String auditTime(String value) {
        try {
            java.text.SimpleDateFormat utc = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US);
            utc.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            java.util.Date date = utc.parse(value);
            return java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM).format(date);
        } catch (java.text.ParseException invalid) {
            return value;
        }
    }

    private String roleName(@Nullable JSONObject role) {
        return role == null ? "Member" : role.optString("name", "Member");
    }

    private void openChannel(JSONObject channel, String base, boolean manage, Runnable refresh) {
        String name = channel.optString("name");
        long conversationId = channel.optLong("conversationId");
        String idLabel = conversationId > 0 ? "ID hội thoại: " + conversationId : "Kênh chưa có hội thoại";
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle("# " + name)
                .setMessage(idLabel)
                .setNegativeButton("Đóng", null);
        if (conversationId > 0) {
            dialog.setPositiveButton("Mở trò chuyện", (view, which) ->
                    startActivity(ChatActivity.newIntent(
                            this, conversationId, "# " + name, spaceId)));
        }
        if (manage) {
            dialog.setNeutralButton("Quản lý", (view, which) -> {
                String path = base + "/channels/" + channel.optLong("id");
                String[] actions = conversationId > 0
                        ? new String[]{"Sửa kênh", "Lưu trữ kênh"} : new String[]{"Sửa kênh"};
                new MaterialAlertDialogBuilder(this).setTitle("# " + name)
                        .setItems(actions, (options, index) -> {
                            if (index == 0) {
                                nameDialog("Sửa kênh", name, channel.optString("description", ""),
                                        100, 300, "PATCH", path, refresh);
                            } else {
                                confirm("Lưu trữ kênh?", "Thành viên sẽ mất quyền truy cập hội thoại.",
                                        () -> mutate("DELETE", path, null, refresh));
                            }
                        }).show();
            });
        }
        dialog.show();
    }

    private void archivedChannels(@Nullable JSONArray channels, String base, Runnable refresh) {
        if (channels == null || channels.length() == 0) {
            new MaterialAlertDialogBuilder(this).setTitle("Kênh đã lưu trữ")
                    .setMessage("Chưa có kênh đã lưu trữ.").setPositiveButton("Đóng", null).show();
            return;
        }
        String[] names = new String[channels.length()];
        for (int i = 0; i < channels.length(); i++) {
            names[i] = "# " + channels.optJSONObject(i).optString("name");
        }
        new MaterialAlertDialogBuilder(this).setTitle("Kênh đã lưu trữ")
                .setItems(names, (dialog, index) -> {
                    JSONObject channel = channels.optJSONObject(index);
                    LinearLayout fields = form();
                    TextView explanation = new TextView(this);
                    explanation.setText("Thành viên hiện tại của UniSpace sẽ được mở lại kênh "
                            + "với lịch sử trò chuyện và bình chọn đã có.");
                    fields.addView(explanation);
                    mutationDialog("Khôi phục " + names[index] + "?", "Khôi phục", fields,
                            "POST", base + "/channels/" + channel.optLong("id") + "/restore",
                            JSONObject::new, refresh);
                }).setNegativeButton("Đóng", null).show();
    }

    private void memberActions(JSONObject member, JSONArray roles, String base, boolean owner, Runnable refresh) {
        String path = base + "/members/" + member.optLong("userId");
        String[] items = owner ? new String[]{"Đổi vai trò", "Xóa khỏi UniSpace"}
                : new String[]{"Xóa khỏi UniSpace"};
        new MaterialAlertDialogBuilder(this).setTitle(member.optString("displayName"))
                .setItems(items, (dialog, index) -> {
                    if (owner && index == 0) {
                        chooseRole(roles, path, refresh);
                    } else {
                        confirm("Xóa thành viên?", "Tài khoản sẽ mất quyền truy cập các kênh.",
                                () -> mutate("DELETE", path, null, refresh));
                    }
                }).show();
    }

    private void chooseRole(JSONArray roles, String path, Runnable refresh) {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (int i = 0; i < roles.length(); i++) {
            JSONObject role = roles.optJSONObject(i);
            if (role.optInt("position") < 100) {
                names.add(role.optString("name"));
                ids.add(role.optLong("id"));
            }
        }
        new MaterialAlertDialogBuilder(this).setTitle("Chọn vai trò")
                .setItems(names.toArray(new String[0]), (dialog, index) -> run(
                        () -> api.spaces("PATCH", path, new JSONObject().put("roleId", ids.get(index))),
                        ignored -> refresh.run())).show();
    }

    private void addMember(String base, Runnable refresh) {
        LinearLayout fields = form();
        EditText username = field(fields, "Username Zolo", "", 40, InputType.TYPE_CLASS_TEXT);
        submitDialog("Thêm thành viên", fields, () -> {
            String value = UiUtils.text(username.getText());
            if (value.length() < 3) {
                username.setError("Nhập username có ít nhất 3 ký tự");
                return false;
            }
            run(() -> api.spaces("POST", base + "/members", new JSONObject().put("username", value)),
                    ignored -> refresh.run());
            return true;
        });
    }

    private void roleActions(JSONObject role, JSONArray roles, String base, Runnable refresh) {
        new MaterialAlertDialogBuilder(this).setTitle(role.optString("name"))
                .setItems(new String[]{"Sửa vai trò", "Xóa vai trò"}, (dialog, index) -> {
                    if (index == 0) {
                        editRole(role, base, refresh);
                    } else {
                        deleteRole(role, roles, base, refresh);
                    }
                }).show();
    }

    private void editRole(@Nullable JSONObject role, String base, Runnable refresh) {
        boolean creating = role == null;
        LinearLayout fields = form();
        EditText name = field(fields, "Tên vai trò", creating ? "" : role.optString("name"),
                60, InputType.TYPE_CLASS_TEXT);
        CheckBox channels = checkBox(fields, "Quản lý kênh");
        CheckBox members = checkBox(fields, "Quản lý thành viên");
        JSONObject permissions = creating ? new JSONObject() : role.optJSONObject("permissions");
        channels.setChecked(permissions != null && permissions.optBoolean("manageChannels"));
        members.setChecked(permissions != null && permissions.optBoolean("manageMembers"));
        String path = base + "/roles" + (creating ? "" : "/" + role.optLong("id"));
        mutationDialog(creating ? "Tạo vai trò" : "Sửa vai trò", "Lưu", fields,
                creating ? "POST" : "PATCH", path, () -> {
                    String value = requireName(name);
                    if (value.isEmpty()) return null;
                    return new JSONObject().put("name", value)
                            .put("permissions", new JSONObject()
                                    .put("manageChannels", channels.isChecked())
                                    .put("manageMembers", members.isChecked()));
                }, refresh);
    }

    private void deleteRole(JSONObject role, JSONArray roles, String base, Runnable refresh) {
        LinearLayout fields = form();
        TextView description = new TextView(this);
        description.setText(role.optInt("memberCount") + " thành viên đang dùng vai trò "
                + role.optString("name") + ". Chọn vai trò thay thế trước khi xóa.");
        fields.addView(description);

        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<Long> ids = new java.util.ArrayList<>();
        int defaultIndex = 0;
        for (int i = 0; i < roles.length(); i++) {
            JSONObject candidate = roles.optJSONObject(i);
            if (candidate.optLong("id") != role.optLong("id") && candidate.optInt("position") < 100) {
                if (candidate.optBoolean("isDefault")) defaultIndex = ids.size();
                names.add(candidate.optString("name"));
                ids.add(candidate.optLong("id"));
            }
        }
        if (ids.isEmpty()) {
            showError("UniSpace cần có vai trò thay thế trước khi xóa vai trò này.");
            return;
        }
        TextView label = new TextView(this);
        label.setText("Vai trò thay thế");
        fields.addView(label);
        Spinner replacement = new Spinner(this);
        replacement.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        replacement.setSelection(defaultIndex);
        fields.addView(replacement);
        mutationDialog("Xóa vai trò " + role.optString("name"), "Xóa", fields,
                "DELETE", base + "/roles/" + role.optLong("id"),
                () -> new JSONObject().put("replacementRoleId", ids.get(replacement.getSelectedItemPosition())),
                refresh);
    }

    private void mutationDialog(String title, String action, LinearLayout fields,
                                String method, String path, MutationPayload payload, Runnable refresh) {
        if (busy) return;
        TextView error = new TextView(this);
        error.setTextColor(getColor(R.color.zolo_primary_dark));
        error.setVisibility(View.GONE);
        fields.addView(error);
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(title).setView(fields).setNegativeButton("Hủy", null)
                .setPositiveButton(action, null).show();
        android.widget.Button save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
        android.widget.Button cancel = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE);
        save.setOnClickListener(view -> {
            if (busy || afterLocalNetworkPermission != null) return;
            JSONObject body;
            try {
                body = payload.read();
            } catch (JSONException invalid) {
                error.setText("Dữ liệu chưa hợp lệ.");
                error.setVisibility(View.VISIBLE);
                return;
            }
            if (body == null) return;
            error.setVisibility(View.GONE);
            save.setEnabled(false);
            cancel.setEnabled(false);
            dialog.setCancelable(false);
            hideKeyboard();
            run(() -> api.spaces(method, path, body), ignored -> {
                dialog.dismiss();
                refresh.run();
            }, message -> {
                if (!api.isSignedIn() || spaceId == 0) {
                    dialog.dismiss();
                    showError(message);
                    return;
                }
                save.setEnabled(true);
                cancel.setEnabled(true);
                dialog.setCancelable(true);
                error.setText(message);
                error.setVisibility(View.VISIBLE);
            });
        });
    }

    private void nameDialog(String title, String oldName, String oldDescription, int maxName,
                            int maxDescription, String method, String path, Runnable done) {
        LinearLayout fields = form();
        EditText name = field(fields, "Tên", oldName, maxName, InputType.TYPE_CLASS_TEXT);
        EditText description = field(fields, "Mô tả (tùy chọn)", oldDescription, maxDescription,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        submitDialog(title, fields, () -> {
            String value = requireName(name);
            if (value.isEmpty()) return false;
            String summary = UiUtils.text(description.getText());
            run(() -> api.spaces(method, path, new JSONObject().put("name", value).put("description", summary)),
                    ignored -> done.run());
            return true;
        });
    }

    private String requireName(EditText input) {
        String value = UiUtils.text(input.getText());
        if (value.isEmpty()) input.setError("Tên không được để trống");
        return value;
    }

    private void mutate(String method, String path, JSONObject body, Runnable done) {
        run(() -> api.spaces(method, path, body), ignored -> done.run());
    }

    private void confirm(String title, String message, Runnable action) {
        new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xác nhận", (dialog, which) -> action.run()).show();
    }

    private void submitDialog(String title, LinearLayout fields, FormSubmit submit) {
        if (busy) return;
        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(title).setView(fields).setNegativeButton("Hủy", null)
                .setPositiveButton("Lưu", null).show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    if (submit.save()) dialog.dismiss();
                });
    }

    private void resetContent(String title) {
        binding.spaceTitle.setText(title);
        binding.spaceContent.removeAllViews();
        binding.spaceStatus.setVisibility(View.GONE);
        binding.spaceScroll.scrollTo(0, 0);
    }

    private void label(String value, boolean heading) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextColor(getColor(heading ? R.color.zolo_text : R.color.zolo_text_secondary));
        label.setTextSize(heading ? 19 : 14);
        if (heading) label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setPadding(0, dp(heading ? 16 : 4), 0, dp(8));
        binding.spaceContent.addView(label);
    }

    private void card(String title, String subtitle, @Nullable Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackgroundResource(R.drawable.bg_card);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        binding.spaceContent.addView(row, params);
        TextView main = new TextView(this);
        main.setText(title);
        main.setTextSize(16);
        main.setTextColor(getColor(R.color.zolo_text));
        main.setTypeface(null, android.graphics.Typeface.BOLD);
        row.addView(main);
        if (!subtitle.isEmpty()) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextColor(getColor(R.color.zolo_text_secondary));
            row.addView(sub);
        }
        if (action != null) {
            row.setFocusable(true);
            row.setOnClickListener(view -> {
                if (!busy) action.run();
            });
        }
    }

    private void button(LinearLayout parent, String title, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(view -> {
            if (!busy) action.run();
        });
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
    }

    private LinearLayout form() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), 0);
        return form;
    }

    private EditText field(LinearLayout parent, String hint, String value, int limit, int type) {
        EditText field = new EditText(this);
        field.setInputType(type);
        field.setSaveEnabled(false);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        field.setHint(hint);
        field.setText(value);
        parent.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }

    private CheckBox checkBox(LinearLayout parent, String text) {
        CheckBox box = new CheckBox(this);
        box.setText(text);
        parent.addView(box);
        return box;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard() {
        InputMethodManager keyboard = getSystemService(InputMethodManager.class);
        keyboard.hideSoftInputFromWindow(binding.getRoot().getWindowToken(), 0);
    }

    private void showError(String message) {
        binding.spaceStatus.setText(message);
        binding.spaceStatus.setVisibility(View.VISIBLE);
    }

    private void showError(String message, @Nullable Consumer<String> onFailure) {
        if (onFailure == null) {
            showError(message);
        } else {
            onFailure.accept(message);
        }
    }

    private void run(Request request, Result onSuccess) {
        run(request, onSuccess, null);
    }

    private void run(Request request, Result onSuccess, @Nullable Consumer<String> onFailure) {
        if (busy || afterLocalNetworkPermission != null) return;
        if (UiUtils.requiresLocalNetworkPermission(this, getString(R.string.zolo_api_url))
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        != PackageManager.PERMISSION_GRANTED) {
            afterLocalNetworkPermission = () -> run(request, onSuccess, onFailure);
            localNetworkFailure = onFailure;
            localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
            return;
        }
        busy = true;
        boolean wasSignedIn = api.isSignedIn();
        binding.spaceRefresh.setEnabled(false);
        binding.spaceProgress.setVisibility(View.VISIBLE);
        binding.spaceStatus.setVisibility(View.GONE);
        UniSpaceApi.IO.execute(() -> {
            try {
                Object data = request.send();
                finishRequest(() -> onSuccess.accept(data));
            } catch (UniSpaceApi.ApiException error) {
                finishRequest(() -> {
                    if (wasSignedIn && !api.isSignedIn()) renderLogin();
                    if ("SPACE_NOT_FOUND".equals(error.code) && spaceId != 0) {
                        spaceId = 0;
                        showError(error.getMessage(), onFailure);
                        Toast.makeText(this, error.getMessage(), Toast.LENGTH_SHORT).show();
                        loadList();
                        return;
                    }
                    showError(error.getMessage(), onFailure);
                });
            } catch (IOException error) {
                finishRequest(() -> {
                    if (wasSignedIn && !api.isSignedIn()) renderLogin();
                    showError("Không kết nối được backend. Kiểm tra server cổng 3000 rồi thử lại.", onFailure);
                });
            } catch (JSONException error) {
                finishRequest(() -> showError("Dữ liệu phản hồi từ backend chưa hợp lệ.", onFailure));
            }
        });
    }

    private void finishRequest(Runnable update) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            busy = false;
            binding.spaceRefresh.setEnabled(true);
            binding.spaceProgress.setVisibility(View.GONE);
            update.run();
        });
    }

    private interface Request {
        Object send() throws IOException, JSONException;
    }

    private interface Result {
        void accept(Object data);
    }

    private interface MutationPayload {
        @Nullable JSONObject read() throws JSONException;
    }

    private interface FormSubmit {
        boolean save();
    }
}
