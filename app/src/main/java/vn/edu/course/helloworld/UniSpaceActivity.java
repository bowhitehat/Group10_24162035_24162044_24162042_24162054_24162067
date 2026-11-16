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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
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

import vn.edu.course.helloworld.databinding.ActivityUniSpaceBinding;

public class UniSpaceActivity extends AppCompatActivity {
    private final UniSpaceApi api = UniSpaceApi.INSTANCE;
    private ActivityUniSpaceBinding binding;
    private long spaceId;
    private boolean busy;
    private Runnable afterLocalNetworkPermission;
    private final ActivityResultLauncher<String> localNetworkPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable resumeRequest = afterLocalNetworkPermission;
                afterLocalNetworkPermission = null;
                if (granted) {
                    if (resumeRequest != null) resumeRequest.run();
                } else {
                    showError("Cho phép Zolo truy cập Thiết bị ở gần để kết nối backend local. "
                            + "Bạn có thể bật quyền trong Cài đặt ứng dụng.");
                }
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityUniSpaceBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api.configure(getString(R.string.zolo_api_url));
        if (savedInstanceState != null) {
            spaceId = savedInstanceState.getLong("spaceId");
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (spaceId == 0) {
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
    }

    private void reload() {
        if (!api.isSignedIn()) {
            renderLogin();
        } else if (spaceId == 0) {
            loadList();
        } else {
            loadSpace(spaceId);
        }
    }

    private void renderLogin() {
        spaceId = 0;
        resetContent("UniSpace");
        label("Đăng nhập bằng tài khoản Zolo", true);
        label("Dùng tài khoản trên backend TV1 để mở các UniSpace của bạn.", false);
        EditText account = field(binding.spaceContent, "Email hoặc số điện thoại", "", 254,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password = field(binding.spaceContent, "Mật khẩu", "", 72,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        button(binding.spaceContent, "Đăng nhập UniSpace", () -> {
            String value = UiUtils.text(account.getText());
            String secret = password.getText().toString();
            if (value.length() < 5 || secret.isEmpty()) {
                showError("Nhập email hoặc số điện thoại và mật khẩu.");
                return;
            }
            hideKeyboard();
            run(() -> api.login(new JSONObject()
                    .put("account", value).put("password", secret).put("device", device())), result -> {
                password.setText("");
                JSONObject login = (JSONObject) result;
                if (login.optBoolean("requiresOtp")) {
                    renderOtp(login);
                } else {
                    loadList();
                }
            });
        });
    }

    private JSONObject device() throws JSONException {
        String androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID);
        return new JSONObject().put("deviceUid", "zolo-android-" + androidId)
                .put("deviceName", android.os.Build.MODEL).put("platform", "ANDROID");
    }

    private void renderOtp(JSONObject login) {
        resetContent("Xác minh OTP");
        label("Nhập mã được gửi tới " + login.optString("maskedDestination", "tài khoản của bạn"), true);
        String demoCode = login.optString("devOtp");
        if (!demoCode.isEmpty()) {
            label("Mã OTP backend local: " + demoCode, false);
        }
        EditText code = field(binding.spaceContent, "Mã OTP 6 số", "", 6, InputType.TYPE_CLASS_NUMBER);
        button(binding.spaceContent, "Xác minh", () -> {
            String value = UiUtils.text(code.getText());
            if (!value.matches("[0-9]{6}")) {
                code.setError("Nhập đủ 6 chữ số");
                return;
            }
            hideKeyboard();
            run(() -> {
                api.verifyOtp(new JSONObject().put("challengeToken", login.getString("challengeToken"))
                        .put("code", value).put("device", device()));
                return null;
            }, ignored -> loadList());
        });
        button(binding.spaceContent, "Nhập lại tài khoản", () -> {
            if (!busy) renderLogin();
        });
    }

    private void loadList() {
        run(() -> api.spaces("GET", "", null), result -> {
            spaceId = 0;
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
            button(binding.spaceContent, "Đổi tài khoản UniSpace", this::logout);
        });
    }

    private void logout() {
        run(() -> {
            api.logout();
            return null;
        }, ignored -> renderLogin());
    }

    private void loadSpace(long id) {
        run(() -> api.spaces("GET", "/" + id, null), result -> {
            spaceId = id;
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

        label("Kênh", true);
        JSONArray channels = space.optJSONArray("channels");
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            card("# " + channel.optString("name"), channel.optString("description", ""),
                    () -> openChannel(channel, base, manageChannels, refresh));
        }
        if (manageChannels) {
            button(binding.spaceContent, "+ Tạo kênh", () -> nameDialog(
                    "Tạo kênh", "", "", 100, 300, "POST", base + "/channels", refresh));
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
            card(item.optString("name"), details.isEmpty() ? "Xem UniSpace và các kênh" : details, null);
        }
        if (owner) {
            button(binding.spaceContent, "+ Tạo vai trò", () -> addRole(base, refresh));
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
            dialog.setPositiveButton("Sao chép ID", (view, which) -> {
                ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                clipboard.setPrimaryClip(ClipData.newPlainText("conversationId", String.valueOf(conversationId)));
            });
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

    private void addRole(String base, Runnable refresh) {
        LinearLayout fields = form();
        EditText name = field(fields, "Tên vai trò", "", 60, InputType.TYPE_CLASS_TEXT);
        CheckBox channels = checkBox(fields, "Quản lý kênh");
        CheckBox members = checkBox(fields, "Quản lý thành viên");
        submitDialog("Tạo vai trò", fields, () -> {
            String value = requireName(name);
            if (value.isEmpty()) return false;
            boolean manageChannels = channels.isChecked();
            boolean manageMembers = members.isChecked();
            run(() -> api.spaces("POST", base + "/roles", new JSONObject().put("name", value)
                    .put("permissions", new JSONObject().put("manageChannels", manageChannels)
                            .put("manageMembers", manageMembers))), ignored -> refresh.run());
            return true;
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

    private void run(Request request, Result onSuccess) {
        if (busy || afterLocalNetworkPermission != null) return;
        if (UiUtils.requiresLocalNetworkPermission(this, getString(R.string.zolo_api_url))
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        != PackageManager.PERMISSION_GRANTED) {
            afterLocalNetworkPermission = () -> run(request, onSuccess);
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
                        Toast.makeText(this, error.getMessage(), Toast.LENGTH_SHORT).show();
                        loadList();
                        return;
                    }
                    showError(error.getMessage());
                });
            } catch (IOException error) {
                finishRequest(() -> {
                    if (wasSignedIn && !api.isSignedIn()) renderLogin();
                    showError("Không kết nối được backend. Kiểm tra server cổng 3000 rồi thử lại.");
                });
            } catch (JSONException error) {
                finishRequest(() -> showError("Dữ liệu phản hồi từ backend chưa hợp lệ."));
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

    private interface FormSubmit {
        boolean save();
    }
}
