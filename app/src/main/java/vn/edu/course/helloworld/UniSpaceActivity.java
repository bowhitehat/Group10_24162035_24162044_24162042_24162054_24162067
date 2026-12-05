package vn.edu.course.helloworld;

import android.Manifest;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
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
    private static final String EXTRA_SPACE_ID = "zolo.unispace.space_id";
    private final UniSpaceApi api = UniSpaceApi.INSTANCE;
    private ActivityUniSpaceBinding binding;
    private long spaceId;
    private long iconEditSpaceId;
    private String pendingIconUri;
    private final ActivityResultLauncher<String> spaceIconPicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) { pendingIconUri = uri.toString(); drainIconPick(); }
            });
    private final android.os.Handler realtimeHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private UniSpaceRealtime realtime;
    private final java.util.Set<androidx.appcompat.app.AlertDialog> spaceDialogs = new java.util.HashSet<>();
    private String renderedRailKey;
    private int realtimeScroll = -1;
    private String realtimeScreen;
    private String realtimeSearchHint;
    private int realtimeSelection;
    private long lastSearchEdit;
    private long lastTouchEvent;
    private boolean touchInProgress;
    private final Runnable touchSettled = () -> { if (realtime != null) realtime.poke(); };
    private final Runnable searchSettled = () -> { if (realtime != null) realtime.poke(); };
    private final android.view.ViewTreeObserver.OnGlobalLayoutListener realtimeLayout = () -> {
        if (realtime != null) realtime.poke();
    };

    private final class SpaceDialogBuilder extends MaterialAlertDialogBuilder {
        SpaceDialogBuilder() { super(UniSpaceActivity.this); }
        @Override public androidx.appcompat.app.AlertDialog create() {
            androidx.appcompat.app.AlertDialog dialog = super.create();
            spaceDialogs.add(dialog);
            dialog.setOnDismissListener(ignored -> {
                spaceDialogs.remove(dialog);
                if (realtime != null) realtime.poke();
            });
            return dialog;
        }
    }

    private long accessRevision;
    private long viewRevision;
    private boolean startingRealtimeRead;
    private boolean backgroundLoading;
    private static final class RequestState {
        final boolean background;
        final long access, view;
        final String screen;
        RequestState(boolean background, long access, long view, String screen) {
            this.background = background; this.access = access; this.view = view; this.screen = screen;
        }
    }
    private boolean busy;
    private boolean viewingAudit;
    private boolean viewingJoinRequests;
    private long joinReviewSpaceId;
    private long joinRequestsBefore;
    private boolean joinRequestsAll;
    private boolean viewingMemberInvitations;
    private long memberInvitationsBefore;
    private int selectedTab;
    private String spaceQuery = "";
    private String channelQuery = "";
    private String memberQuery = "";
    private long memberRoleId;
    private String currentDisplayName = "";
    private String pendingInvite;

    public static android.content.Intent newIntent(android.content.Context context, long spaceId) {
        return new android.content.Intent(context, UniSpaceActivity.class).putExtra(EXTRA_SPACE_ID, spaceId);
    }
    private final ActivityResultLauncher<com.journeyapps.barcodescanner.ScanOptions> inviteScanner =
            registerForActivityResult(new com.journeyapps.barcodescanner.ScanContract(), result -> {
                if (result.getContents() != null) {
                    String token = SpaceInviteLink.tokenFrom(result.getContents());
                    if (token == null) showError("Mã QR không phải lời mời UniSpace hợp lệ.");
                    else previewInvite(token);
                }
            });
    private JSONArray knownSpaces = new JSONArray();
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
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), binding.getRoot())
                .setAppearanceLightStatusBars(true);
        androidx.core.view.WindowCompat.getInsetsController(getWindow(), binding.getRoot())
                .setAppearanceLightNavigationBars(true);
        api.configure(this);
        long requestedSpaceId = getIntent().getLongExtra(EXTRA_SPACE_ID, 0);
        pendingInvite = SpaceInviteLink.tokenFrom(getIntent().getStringExtra("invite_token"));
        if (savedInstanceState != null) {
            spaceId = savedInstanceState.getLong("spaceId");
            iconEditSpaceId = savedInstanceState.getLong("iconEditSpaceId");
            pendingIconUri = savedInstanceState.getString("pendingIconUri");
            viewingAudit = savedInstanceState.getBoolean("viewingAudit");
            viewingJoinRequests = savedInstanceState.getBoolean("viewingJoinRequests");
            joinReviewSpaceId = savedInstanceState.getLong("joinReviewSpaceId");
            joinRequestsBefore = savedInstanceState.getLong("joinRequestsBefore");
            joinRequestsAll = savedInstanceState.getBoolean("joinRequestsAll");
            viewingMemberInvitations = savedInstanceState.getBoolean("viewingMemberInvitations");
            memberInvitationsBefore = savedInstanceState.getLong("memberInvitationsBefore");
            selectedTab = savedInstanceState.getInt("selectedTab");
            spaceQuery = savedInstanceState.getString("spaceQuery", "");
            channelQuery = savedInstanceState.getString("channelQuery", "");
            memberQuery = savedInstanceState.getString("memberQuery", "");
            memberRoleId = savedInstanceState.getLong("memberRoleId");
            pendingInvite = savedInstanceState.getString("pendingInvite", pendingInvite);
        }
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (viewingJoinRequests) {
                    if (joinReviewSpaceId == 0) loadList();
                    else loadSpace(joinReviewSpaceId);
                } else if (viewingMemberInvitations) {
                    loadList();
                } else if (viewingAudit) {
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
        binding.getRoot().getViewTreeObserver().addOnGlobalLayoutListener(realtimeLayout);
        if (requestedSpaceId > 0 && savedInstanceState == null) loadSpace(requestedSpaceId);
        else reload();
    }

    @Override protected void onStart() {
        super.onStart();
        if (!api.isSignedIn()) return;
        SharedSocketManager manager = SharedSocketManager.get(this);
        io.socket.client.Socket socket = manager.connect();
        if (socket == null) return;
        long owner = api.userId();
        realtime = new UniSpaceRealtime(socket, realtimeHandler,
                () -> api.isSignedIn() && api.userId() == owner && !isFinishing() && !isDestroyed(),
                this::canApplyRealtime,
                id -> true, // The current view also contains the account-wide Space rail.
                this::reloadRealtime, this::realtimeAccessChanged);
        realtime.start();
    }

    @Override protected void onStop() {
        if (realtime != null) { realtime.stop(); realtime = null; }
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (realtime != null) { realtime.stop(); realtime = null; }
        binding.getRoot().getViewTreeObserver().removeOnGlobalLayoutListener(realtimeLayout);
        dismissSpaceDialogs();
        realtimeHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) touchInProgress = true;
        if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) touchInProgress = false;
        lastTouchEvent = android.os.SystemClock.uptimeMillis();
        realtimeHandler.removeCallbacks(touchSettled);
        // Do not replace views between touch down/up or while a scroll gesture is settling.
        realtimeHandler.postDelayed(touchSettled, 450);
        return super.dispatchTouchEvent(event);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && realtime != null) realtime.poke();
    }

    private void dismissSpaceDialogs() {
        for (androidx.appcompat.app.AlertDialog dialog : new java.util.ArrayList<>(spaceDialogs)) dialog.dismiss();
        spaceDialogs.clear();
    }

    private boolean canApplyRealtime() {
        androidx.core.view.WindowInsetsCompat insets = androidx.core.view.ViewCompat.getRootWindowInsets(binding.getRoot());
        boolean typing = getCurrentFocus() instanceof EditText
                && ((insets != null && insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()))
                || android.os.SystemClock.uptimeMillis() - lastSearchEdit < 900);
        return !busy && !backgroundLoading && afterLocalNetworkPermission == null && spaceDialogs.isEmpty()
                && binding.getRoot().hasWindowFocus() && !typing
                && !touchInProgress && android.os.SystemClock.uptimeMillis() - lastTouchEvent >= 400;
    }

    private String realtimeScreenKey() {
        return spaceId + ":" + selectedTab + ":" + viewingAudit + ":" + viewingMemberInvitations
                + ":" + viewingJoinRequests + ":" + joinReviewSpaceId;
    }

    private void captureRealtimePosition() {
        realtimeScroll = binding.spaceScroll.getScrollY();
        realtimeScreen = realtimeScreenKey();
        View focused = getCurrentFocus();
        realtimeSearchHint = focused instanceof EditText ? String.valueOf(((EditText) focused).getHint()) : null;
        realtimeSelection = focused instanceof EditText ? ((EditText) focused).getSelectionStart() : -1;
    }

    private void reloadRealtime() {
        startingRealtimeRead = true;
        try { reload(); } finally { startingRealtimeRead = false; }
    }

    private void restoreRealtimePosition() {
        if (realtimeScroll < 0) return;
        int scroll = realtimeScroll;
        String screen = realtimeScreen, hint = realtimeSearchHint;
        int selection = realtimeSelection;
        realtimeScroll = -1;
        if (!screen.equals(realtimeScreenKey())) return;
        binding.spaceScroll.post(() -> {
            if (isFinishing() || isDestroyed() || !screen.equals(realtimeScreenKey())) return;
            if (hint != null && spaceDialogs.isEmpty() && binding.getRoot().hasWindowFocus()) restoreSearchFocus(binding.spaceContent, hint, selection);
            binding.spaceScroll.scrollTo(0, scroll);
        });
    }

    private boolean restoreSearchFocus(android.view.ViewGroup parent, String hint, int selection) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child instanceof EditText && hint.equals(String.valueOf(((EditText) child).getHint()))) {
                EditText input = (EditText) child;
                input.requestFocus();
                input.setSelection(Math.min(Math.max(0, selection), input.length()));
                return true;
            }
            if (child instanceof android.view.ViewGroup && restoreSearchFocus((android.view.ViewGroup) child, hint, selection)) return true;
        }
        return false;
    }

    private void realtimeAccessChanged(long id) {
        if (spaceId != id) return;
        accessRevision++;
        dismissSpaceDialogs();
        realtimeScroll = -1;
        // Clear protected content immediately, even if an obsolete REST request is still finishing.
        spaceId = 0; viewingAudit = false; viewingJoinRequests = false; viewingMemberInvitations = false;
        pendingInvite = null;
        for (int i = knownSpaces.length() - 1; i >= 0; i--)
            if (knownSpaces.optJSONObject(i).optLong("id") == id) knownSpaces.remove(i);
        resetContent("UniSpace");
        renderRail();
        profile("Tài khoản Zolo");
        Toast.makeText(this, "Quyền truy cập UniSpace đã thay đổi.", Toast.LENGTH_SHORT).show();
        if (realtime != null) realtime.signal();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putLong("spaceId", spaceId);
        outState.putLong("iconEditSpaceId", iconEditSpaceId);
        outState.putString("pendingIconUri", pendingIconUri);
        outState.putBoolean("viewingAudit", viewingAudit);
        outState.putBoolean("viewingJoinRequests", viewingJoinRequests);
        outState.putLong("joinReviewSpaceId", joinReviewSpaceId);
        outState.putLong("joinRequestsBefore", joinRequestsBefore);
        outState.putBoolean("joinRequestsAll", joinRequestsAll);
        outState.putBoolean("viewingMemberInvitations", viewingMemberInvitations);
        outState.putLong("memberInvitationsBefore", memberInvitationsBefore);
        outState.putInt("selectedTab", selectedTab);
        outState.putString("spaceQuery", spaceQuery);
        outState.putString("channelQuery", channelQuery);
        outState.putString("memberQuery", memberQuery);
        outState.putLong("memberRoleId", memberRoleId);
        outState.putString("pendingInvite", pendingInvite);
    }

    private void reload() {
        if (!api.isSignedIn()) {
            renderLogin();
        } else if (pendingInvite != null) {
            previewInvite(pendingInvite);
        } else if (viewingJoinRequests) {
            loadJoinRequests(joinReviewSpaceId, joinRequestsBefore, joinRequestsAll);
        } else if (viewingMemberInvitations) {
            loadMemberInvitationInbox(memberInvitationsBefore);
        } else if (spaceId == 0) {
            loadList();
        } else if (viewingAudit) {
            loadAudit(spaceId, 0);
        } else {
            loadSpace(spaceId);
        }
    }

    private void renderLogin() {
        if (pendingInvite != null) getSharedPreferences("zolo_deep_links", MODE_PRIVATE).edit()
                .putString("pending_space_invite", pendingInvite).apply();
        viewingAudit = false;
        viewingMemberInvitations = false;
            viewingJoinRequests = false;
        spaceId = 0;
        resetContent("UniSpace");
        renderRail();
        profile("Phiên đăng nhập đã hết hạn");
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
        run(() -> new JSONObject().put("spaces", api.spaces("GET", "", null))
                .put("invitations", api.spaces("GET", "/member-invitations", null))
                .put("displayName", ZoloApi.get(this).me().displayName), result -> {
            JSONObject data = (JSONObject) result;
            currentDisplayName = data.optString("displayName", api.displayName());
            spaceId = 0;
            selectedTab = 0;
            viewingAudit = false;
            viewingMemberInvitations = false;
            viewingJoinRequests = false;
            knownSpaces = data.optJSONArray("spaces");
            resetContent("UniSpace");
            binding.spaceSubtitle.setText("Không gian của bạn");
            renderRail();
            profile("Tài khoản Zolo");
            hero("KHÔNG GIAN CỦA BẠN", "Nơi cuộc trò chuyện bắt đầu.",
                    "Kết nối với nhóm, trao đổi ý tưởng và cùng nhau hoàn thành công việc.");
            button(binding.spaceContent, "+ Tạo UniSpace", this::loadTemplatePicker);
            button(binding.spaceContent, "Tham gia bằng lời mời", this::enterInvite);
            button(binding.spaceContent, "Đơn xin tham gia của tôi", () -> loadJoinRequests(0, 0, true));
            JSONObject incoming = data.optJSONObject("invitations");
            JSONArray incomingItems = incoming.optJSONArray("items");
            String incomingCount = String.valueOf(incomingItems.length()) + (incoming.isNull("nextBefore") ? "" : "+");
            button(binding.spaceContent, "Lời mời nhận được (" + incomingCount + ")",
                    () -> loadMemberInvitationInbox(0));
            TextView count = resultCount();
            LinearLayout results = resultList();
            Runnable update = () -> {
                JSONArray matches = UniSpaceSearch.spaces(knownSpaces, spaceQuery);
                count.setText(resultTitle("UniSpace đã tham gia", matches.length(), knownSpaces.length()));
                results.removeAllViews();
                if (matches.length() == 0) empty(results,
                        knownSpaces.length() == 0 ? "Chưa có không gian nào" : "Không tìm thấy UniSpace",
                        knownSpaces.length() == 0 ? "Tạo UniSpace đầu tiên và mời mọi người cùng tham gia."
                                : "Thử tên hoặc mô tả khác, hoặc xóa tìm kiếm.");
                for (int i = 0; i < matches.length(); i++) {
                    JSONObject space = matches.optJSONObject(i);
                    long id = space.optLong("id");
                    card(results, space.optString("name"), space.optString("description", "").isEmpty()
                            ? "Mở không gian của nhóm" : space.optString("description"), () -> loadSpace(id));
                }
            };
            searchField("Tìm UniSpace", spaceQuery, value -> { spaceQuery = value; update.run(); }, count);
            update.run();
        });
    }

    private static final String TEMPLATE_SCOPE = "Sao chép danh mục, kênh đang hoạt động, màu, thứ bậc và quyền theo vai trò. "
            + "Thành viên, tin nhắn, Poll/Task, ảnh nhóm và quyền riêng theo từng người không được sao chép. "
            + "Mẫu đã lưu chỉ bạn sử dụng và giữ nguyên cấu hình tại thời điểm lưu.";

    private String templateCounts(JSONObject item) {
        return item.optInt("categoryCount") + " danh mục · " + item.optInt("channelCount")
                + " kênh · " + item.optInt("roleCount") + " vai trò";
    }

    private void loadTemplatePicker() {
        run(() -> api.spaces("GET", "/templates", null), result -> {
            JSONArray items = (JSONArray) result;
            String[] choices = new String[items.length() + 1];
            choices[0] = "Không dùng mẫu · Tạo không gian trống";
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                choices[i + 1] = (item.optBoolean("builtIn") ? "" : "Đã lưu · ")
                        + item.optString("name") + "\n" + templateCounts(item);
            }
            new SpaceDialogBuilder().setTitle("Chọn mẫu UniSpace")
                    .setItems(choices, (dialog, which) -> {
                        if (which == 0) nameDialog("Tạo UniSpace", "", "", 120, 500, "POST", "", this::loadList);
                        else previewTemplate(items.optJSONObject(which - 1).optString("id"));
                    }).setNegativeButton("Hủy", null).show();
        });
    }

    private void previewTemplate(String key) {
        run(() -> api.spaces("GET", "/templates/" + key, null), result -> {
            JSONObject item = (JSONObject) result;
            LinearLayout fields = form();
            fields.addView(text(item.optString("name"), 20, R.color.us_text, true));
            fields.addView(text(templateCounts(item), 13, R.color.us_accent_text, true));
            EditText name = field(fields, "Tên UniSpace mới", "", 120, InputType.TYPE_CLASS_TEXT);
            EditText description = field(fields, "Mô tả UniSpace mới", item.optString("description"), 500,
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            fields.addView(text(TEMPLATE_SCOPE, 12, R.color.us_muted, false));
            JSONObject config = item.optJSONObject("configuration");
            JSONArray categories = config.optJSONArray("categories");
            JSONArray channels = config.optJSONArray("channels");
            JSONArray roles = config.optJSONArray("roles");
            templateChannels(fields, "Chưa phân loại", null, channels, roles);
            for (int i = 0; i < categories.length(); i++) {
                JSONObject category = categories.optJSONObject(i);
                templateChannels(fields, category.optString("name"), category.optString("key"), channels, roles);
            }
            fields.addView(text("Vai trò từ cao xuống thấp", 16, R.color.us_text, true));
            // System roles keep fixed ranks; custom role order is preserved by the template.
            for (String system : new String[]{"owner", "admin", "custom", "member"}) {
                for (int i = 0; i < roles.length(); i++) {
                    JSONObject role = roles.optJSONObject(i);
                    String roleKey = role.optString("key");
                    boolean isSystem = roleKey.equals("owner") || roleKey.equals("admin") || roleKey.equals("member");
                    if (system.equals("custom") ? isSystem : !system.equals(roleKey)) continue;
                    JSONObject permissions = role.optJSONObject("permissions");
                    String details = permissions.optBoolean("manageChannels") ? "Quản lý kênh" : "Tham gia trò chuyện";
                    if (permissions.optBoolean("manageMembers")) details += " · Quản lý thành viên";
                    if (permissions.optBoolean("manageRoles")) details += " · Đổi vai trò";
                    roleCard(fields, role.optString("name"), details, role, false, null);
                }
            }
            final androidx.appcompat.app.AlertDialog[] preview = new androidx.appcompat.app.AlertDialog[1];
            if (!item.optBoolean("builtIn")) button(fields, "Xóa mẫu đã lưu", () -> confirm(
                    "Xóa mẫu này?", "Các UniSpace đã tạo từ mẫu vẫn được giữ nguyên.",
                    () -> run(() -> api.spaces("DELETE", "/templates/" + key, null), ignored -> {
                        if (preview[0] != null) preview[0].dismiss();
                        loadTemplatePicker();
                    })));
            preview[0] = mutationDialog("Xem trước mẫu", "Tạo từ mẫu", fields,
                    "POST", "/templates/" + key + "/create", () -> {
                        String value = requireName(name);
                        if (value.isEmpty()) return null;
                        return new JSONObject().put("name", value).put("description", UiUtils.text(description.getText()));
                    }, this::loadList);
        });
    }

    private void templateChannels(LinearLayout fields, String title, @Nullable String categoryKey, JSONArray channels, JSONArray roles) {
        boolean heading = false;
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            String channelCategory = channel.isNull("categoryKey") ? null : channel.optString("categoryKey");
            if (!java.util.Objects.equals(categoryKey, channelCategory)) continue;
            if (!heading) {
                TextView label = text(title, 15, R.color.us_text, true);
                label.setPadding(0, dp(18), 0, dp(8));
                fields.addView(label);
                heading = true;
            }
            String details = channel.optBoolean("isPrivate") ? "Riêng tư · Mặc định ẩn"
                    : "Công khai" + (channel.optString("defaultAccess").equals("READ") ? " · Mặc định chỉ đọc" : " · Được nhắn");
            JSONArray rules = channel.optJSONArray("rules");
            for (int j = 0; rules != null && j < rules.length(); j++) {
                JSONObject rule = rules.optJSONObject(j);
                for (int k = 0; k < roles.length(); k++) {
                    JSONObject role = roles.optJSONObject(k);
                    if (!role.optString("key").equals(rule.optString("roleKey"))) continue;
                    String access = rule.optString("access");
                    details += "\n" + role.optString("name") + ": "
                            + (access.equals("WRITE") ? "Được nhắn" : access.equals("READ") ? "Chỉ đọc" : "Ẩn kênh");
                }
            }
            card(fields, (channel.optBoolean("isPrivate") ? "🔒 " : "# ") + channel.optString("name"), details, null);
        }
        // Include empty categories in the preview: these are copied too.
        if (!heading && categoryKey != null) card(fields, title, "Danh mục trống", null);
    }

    private void saveTemplate(JSONObject space, Runnable refresh) {
        LinearLayout fields = form();
        EditText name = field(fields, "Tên mẫu", space.optString("name"), 120, InputType.TYPE_CLASS_TEXT);
        EditText description = field(fields, "Mô tả mẫu", space.optString("description"), 500,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        fields.addView(text(TEMPLATE_SCOPE, 12, R.color.us_muted, false));
        mutationDialog("Lưu UniSpace thành mẫu", "Lưu mẫu", fields, "POST", "/" + spaceId + "/templates", () -> {
            String value = requireName(name);
            if (value.isEmpty()) return null;
            return new JSONObject().put("name", value).put("description", UiUtils.text(description.getText()));
        }, () -> {
            android.widget.Toast.makeText(this, "Đã lưu mẫu. Chọn + Tạo UniSpace để sử dụng.", android.widget.Toast.LENGTH_LONG).show();
            refresh.run();
        });
    }

    private void loadSpace(long id) {
        run(() -> new JSONObject()
                .put("space", api.spaces("GET", "/" + id, null))
                .put("list", api.spaces("GET", "", null)), result -> {
            if (spaceId != id) {
                selectedTab = 0;
                channelQuery = "";
                memberQuery = "";
                memberRoleId = 0;
            }
            spaceId = id;
            viewingAudit = false;
            JSONObject data = (JSONObject) result;
            viewingMemberInvitations = false;
            viewingJoinRequests = false;
            knownSpaces = data.optJSONArray("list");
            renderSpace(data.optJSONObject("space"));
        });
    }

    private void renderSpace(JSONObject space) {
        resetContent(space.optString("name"));
        renderRail();
        JSONObject access = space.optJSONObject("access");
        JSONObject role = access.optJSONObject("role");
        JSONObject permissions = role == null ? new JSONObject() : role.optJSONObject("permissions");
        if (permissions == null) permissions = new JSONObject();
        boolean owner = access.optBoolean("isOwner");
        boolean manageChannels = owner || permissions.optBoolean("manageChannels");
        boolean manageMembers = owner || permissions.optBoolean("manageMembers");
        String roleTitle = owner ? "Owner" : roleName(role);
        JSONArray members = space.optJSONArray("members");
        for (int i = 0; i < members.length(); i++) {
            JSONObject self = members.optJSONObject(i);
            if (self.optLong("userId") == api.userId()) {
                currentDisplayName = self.optString("displayName", api.displayName());
                break;
            }
        }
        profile(roleTitle + " · " + space.optString("name"));
        JSONArray roles = space.optJSONArray("roles");
        JSONArray channels = space.optJSONArray("channels");
        binding.spaceSubtitle.setText(members.length() + " thành viên · " + channels.length() + " kênh");
        renderTabs(space);
        String base = "/" + spaceId;
        Runnable refresh = () -> loadSpace(spaceId);
        if (selectedTab == 0) {
            hero("KHÔNG GIAN LÀM VIỆC", space.optString("name"),
                    space.optString("description", "").isEmpty()
                            ? "Một nơi để nhóm của bạn trò chuyện và làm việc cùng nhau."
                            : space.optString("description"));
            button(binding.spaceContent, "Mở Cộng tác", () ->
                    startActivity(CollaborationActivity.forSpace(this, spaceId)));
            TextView count = resultCount();
            LinearLayout results = resultList();
            JSONArray categories = space.optJSONArray("categories") == null ? new JSONArray() : space.optJSONArray("categories");
            Runnable[] update = new Runnable[1];
            update[0] = () -> {
                JSONArray matches = UniSpaceSearch.channels(channels, channelQuery);
                count.setText(resultTitle("Kênh trò chuyện", matches.length(), channels.length()));
                results.removeAllViews();
                if (matches.length() == 0) empty(results,
                        channels.length() == 0 ? "Chưa có kênh đang hoạt động" : "Không tìm thấy kênh",
                        channels.length() == 0 ? "Kênh của nhóm sẽ xuất hiện tại đây."
                                : "Thử tên hoặc mô tả khác, hoặc xóa tìm kiếm.");
                renderChannelGroups(results, categories, matches, channels, base, manageChannels, refresh, update[0]);
            };
            searchField("Tìm kênh", channelQuery, value -> { channelQuery = value; update[0].run(); }, count);
            update[0].run();
            if (manageChannels) {
                button(binding.spaceContent, "+ Tạo kênh", () -> createChannelDialog(base, refresh, categories, 0));
                button(binding.spaceContent, "+ Tạo danh mục", () -> categoryNameDialog(null, base, refresh));
                if (categories.length() > 1) button(binding.spaceContent, "Sắp xếp danh mục",
                        () -> categoryOrderDialog(categories, base, refresh));
                JSONArray archived = space.optJSONArray("archivedChannels");
                int archivedCount = archived == null ? 0 : archived.length();
                button(binding.spaceContent, "Kênh đã lưu trữ (" + archivedCount + ")",
                        () -> archivedChannels(archived, base, refresh));
            }
        } else if (selectedTab == 1) {
            hero("CÙNG NHAU KẾT NỐI", "Thành viên",
                    members.length() + " người trong không gian này. Vai trò quyết định quyền quản lý của từng người.");
            if (manageMembers) {
                button(binding.spaceContent, "+ Mời từ danh bạ", () -> inviteFromFriends(base));
                button(binding.spaceContent, "Lời mời đã gửi", () -> sentMemberInvitations(base, 0));
                button(binding.spaceContent, "Link và QR mời", () -> manageInvites(base, null));
                button(binding.spaceContent, "Yêu cầu tham gia (" + space.optInt("joinRequestsPending") + ")",
                        () -> loadJoinRequests(spaceId, 0, false));
            }
            // A deleted/replaced role must not leave an invisible, stale filter after refresh.
            if (memberRoleId != 0 && findRole(roles, memberRoleId) == null) memberRoleId = 0;
            TextView count = resultCount();
            LinearLayout results = resultList();
            Runnable update = () -> {
                JSONArray matches = UniSpaceSearch.members(members, memberQuery, memberRoleId);
                count.setText(resultTitle("Mọi người", matches.length(), members.length()));
                results.removeAllViews();
                if (matches.length() == 0) empty(results, "Không tìm thấy thành viên",
                        "Thử tên, username khác hoặc chọn Tất cả vai trò.");
                for (int i = 0; i < matches.length(); i++) {
                    JSONObject member = matches.optJSONObject(i);
                    JSONObject memberRole = member.optJSONObject("role");
                    boolean canChange = member.optBoolean("canChangeRole");
                    boolean canRemove = member.optBoolean("canRemove");
                    roleCard(results, member.optString("displayName"), "@" + member.optString("username"),
                            memberRole, true, canChange || canRemove
                                    ? () -> memberActions(member, roles, base, canChange, canRemove, refresh) : null);
                }
            };
            searchField("Tìm thành viên hoặc @username", memberQuery,
                    value -> { memberQuery = value; update.run(); }, count);
            roleFilter(roles, count, update);
            update.run();
        } else if (selectedTab == 2) {
            hero("PHÂN QUYỀN RÕ RÀNG", "Vai trò", "Mỗi người một vai trò, cùng xây dựng một cộng đồng.");
            if (owner) {
                button(binding.spaceContent, "+ Tạo vai trò", () -> editRole(null, base, refresh));
                int customCount = 0;
                for (int i = 0; i < roles.length(); i++) if (!roles.optJSONObject(i).optBoolean("isSystem")) customCount++;
                if (customCount > 1) button(binding.spaceContent, "Sắp xếp thứ bậc vai trò",
                        () -> orderRoles(roles, base, refresh));
            }
            label("Vai trò của nhóm · " + roles.length(), true);
            for (int i = 0; i < roles.length(); i++) {
                JSONObject item = roles.optJSONObject(i);
                JSONObject flags = item.optJSONObject("permissions");
                String details = flags.optBoolean("manageChannels") ? "Quản lý kênh" : "";
                if (flags.optBoolean("manageMembers"))
                    details = details.isEmpty() ? "Quản lý thành viên" : details + " · Quản lý thành viên";
                if (flags.optBoolean("manageRoles", "Admin".equals(item.optString("name")) || "Owner".equals(item.optString("name"))))
                    details = details.isEmpty() ? "Đổi vai trò thành viên" : details + " · Đổi vai trò thành viên";
                String summary = details.isEmpty() ? "Xem UniSpace và các kênh" : details;
                summary += "\nThứ bậc " + item.optInt("position") + " · " + item.optInt("memberCount") + " thành viên";
                roleCard(binding.spaceContent, item.optString("name"), summary, item, false,
                        owner ? () -> roleActions(item, roles, base, refresh) : null);
            }
        } else {
            hero("CÀI ĐẶT KHÔNG GIAN", "Quản trị", "Bạn đang tham gia với vai trò " + roleTitle + ".");
            if (manageChannels || manageMembers) {
                label("Hoạt động", true);
                button(binding.spaceContent, "Nhật ký quản trị", () -> loadAudit(spaceId, 0));
            }
            if (owner) {
                label("Quản lý UniSpace", true);
                button(binding.spaceContent, "Điều kiện tham gia", () -> joinPolicyDialog(base, refresh));
                button(binding.spaceContent, "Lưu UniSpace thành mẫu", () -> saveTemplate(space, refresh));
                button(binding.spaceContent, "Ảnh đại diện UniSpace", () -> editSpaceIcon(space));
                button(binding.spaceContent, "Sửa thông tin UniSpace", () -> nameDialog(
                        "Sửa UniSpace", space.optString("name"), space.optString("description", ""),
                        120, 500, "PATCH", base, refresh));
                button(binding.spaceContent, "Chuyển quyền Owner", () -> transferOwner(members, base, refresh));
                label("Thao tác cần xác nhận", true);
                button(binding.spaceContent, "Lưu trữ UniSpace", () -> confirm(
                        "Lưu trữ UniSpace?", "Thành viên sẽ mất quyền truy cập UniSpace và các kênh.",
                        () -> mutate("DELETE", base, null, this::loadList)));
            } else {
                label("Tư cách thành viên", true);
                button(binding.spaceContent, "Rời UniSpace", () -> confirm(
                        "Rời UniSpace?", "Bạn cần được thêm lại để xem các kênh.",
                        () -> mutate("DELETE", base + "/members/me", null, this::loadList)));
            }
        }
    }

    private String resultTitle(String title, int matched, int total) {
        return title + " · " + (matched == total ? String.valueOf(total) : matched + "/" + total);
    }

    private TextView resultCount() {
        TextView count = text("", 12, R.color.us_muted, true);
        count.setPadding(0, dp(18), 0, dp(12));
        count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        binding.spaceContent.addView(count);
        return count;
    }

    private LinearLayout resultList() {
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        binding.spaceContent.addView(results, new LinearLayout.LayoutParams(-1, -2));
        return results;
    }

    /** Insert controls before the count; typing only redraws rows, so focus and cursor stay put. */
    private void searchField(String hint, String value, Consumer<String> onChange, View before) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        EditText input = field(row, hint, value, 100, InputType.TYPE_CLASS_TEXT);
        LinearLayout.LayoutParams inputParams = (LinearLayout.LayoutParams) input.getLayoutParams();
        inputParams.width = 0;
        inputParams.weight = 1;
        input.setLayoutParams(inputParams);
        input.setContentDescription(hint);
        input.setSingleLine(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((view, action, event) -> { hideKeyboard(); return true; });
        MaterialButton clear = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        clear.setText("Xóa");
        clear.setAllCaps(false);
        clear.setTextSize(12);
        clear.setMinWidth(0);
        clear.setMinimumWidth(0);
        clear.setTextColor(getColor(R.color.us_accent_text));
        clear.setContentDescription("Xóa " + hint.toLowerCase(java.util.Locale.ROOT));
        clear.setVisibility(value.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        clear.setOnClickListener(view -> input.setText(""));
        row.addView(clear, new LinearLayout.LayoutParams(dp(64), dp(48)));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int beforeCount, int count) {
                clear.setVisibility(text.length() == 0 ? View.INVISIBLE : View.VISIBLE);
                onChange.accept(text.toString());
                if (input.hasFocus()) {
                    lastSearchEdit = android.os.SystemClock.uptimeMillis();
                    realtimeHandler.removeCallbacks(searchSettled);
                    realtimeHandler.postDelayed(searchSettled, 950);
                }
            }
            @Override public void afterTextChanged(Editable text) {}
        });
        binding.spaceContent.addView(row, binding.spaceContent.indexOfChild(before));
    }

    @Nullable private JSONObject findRole(JSONArray roles, long id) {
        for (int i = 0; i < roles.length(); i++) {
            JSONObject role = roles.optJSONObject(i);
            if (role != null && role.optLong("id") == id) return role;
        }
        return null;
    }

    private void roleFilter(JSONArray roles, View before, Runnable update) {
        MaterialButton filter = new MaterialButton(this);
        filter.setAllCaps(false);
        filter.setTextSize(13);
        filter.setCornerRadius(dp(10));
        filter.setMinHeight(dp(48));
        filter.setTextColor(getColor(R.color.us_text));
        filter.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.us_raised)));
        filter.setContentDescription("Lọc thành viên theo vai trò");
        JSONObject selected = findRole(roles, memberRoleId);
        filter.setText("Vai trò: " + (selected == null ? "Tất cả" : selected.optString("name")));
        filter.setOnClickListener(view -> {
            if (busy) return;
            String[] choices = new String[roles.length() + 1];
            choices[0] = "Tất cả vai trò";
            int checked = 0;
            for (int i = 0; i < roles.length(); i++) {
                JSONObject role = roles.optJSONObject(i);
                choices[i + 1] = role.optString("name");
                if (role.optLong("id") == memberRoleId) checked = i + 1;
            }
            new SpaceDialogBuilder().setTitle("Lọc thành viên theo vai trò")
                    .setSingleChoiceItems(choices, checked, (dialog, which) -> {
                        memberRoleId = which == 0 ? 0 : roles.optJSONObject(which - 1).optLong("id");
                        filter.setText("Vai trò: " + (which == 0 ? "Tất cả" : choices[which]));
                        dialog.dismiss();
                        update.run();
                    }).setNegativeButton("Hủy", null).show();
        });
        binding.spaceContent.addView(filter, binding.spaceContent.indexOfChild(before),
                new LinearLayout.LayoutParams(-1, -2));
    }

    private void renderTabs(JSONObject space) {
        binding.spaceTabs.removeAllViews();
        binding.spaceTabsScroll.setVisibility(View.VISIBLE);
        String[] names = {"Kênh", "Thành viên", "Vai trò", "Quản trị"};
        int[] icons = {R.drawable.us_ic_hash, R.drawable.us_ic_members, R.drawable.us_ic_shield, R.drawable.us_ic_settings};
        for (int i = 0; i < names.length; i++) {
            final int tab = i;
            MaterialButton choice = new MaterialButton(this);
            choice.setText(names[i]);
            choice.setTextSize(11);
            choice.setAllCaps(false);
            choice.setMinWidth(0);
            choice.setMinimumWidth(0);
            choice.setMinHeight(dp(72));
            choice.setMinimumHeight(dp(72));
            choice.setPadding(dp(3), dp(6), dp(3), dp(6));
            choice.setMaxLines(2);
            choice.setInsetTop(0);
            choice.setInsetBottom(0);
            choice.setCornerRadius(dp(10));
            choice.setIconResource(icons[i]);
            choice.setIconSize(dp(16));
            choice.setIconPadding(dp(5));
            choice.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_TOP);
            int text = getColor(tab == selectedTab ? R.color.us_on_accent : R.color.us_muted);
            choice.setTextColor(text);
            choice.setIconTint(android.content.res.ColorStateList.valueOf(text));
            choice.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    getColor(tab == selectedTab ? R.color.us_accent : R.color.us_surface)));
            choice.setContentDescription("Tab " + names[i]);
            choice.setSelected(tab == selectedTab);
            choice.setOnClickListener(view -> { if (!busy) { selectedTab = tab; renderSpace(space); } });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
            params.setMarginEnd(dp(4));
            binding.spaceTabs.addView(choice, params);
        }

    }

    private void renderRail() {
        JSONArray entries = new JSONArray();
        for (int i = 0; i < knownSpaces.length(); i++) {
            JSONObject item = knownSpaces.optJSONObject(i);
            entries.put(new JSONArray().put(item.optLong("id")).put(item.optString("name"))
                    .put(item.optString("iconUrl")));
        }
        String key = spaceId + ":" + entries;
        // Keep live touch targets and the rail scroll when only group contents changed.
        if (key.equals(renderedRailKey) && binding.spaceRail.getChildCount() > 0) return;
        renderedRailKey = key;
        android.widget.ScrollView rail = (android.widget.ScrollView) binding.spaceRail.getParent();
        int scroll = rail.getScrollY();
        binding.spaceRail.removeAllViews();
        railButton("⌂", "Danh sách UniSpace", spaceId == 0, this::loadList);
        View divider = new View(this);
        divider.setBackgroundColor(getColor(R.color.us_outline));
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(dp(26), dp(1));
        line.setMargins(0, dp(8), 0, dp(12));
        binding.spaceRail.addView(divider, line);
        for (int i = 0; i < knownSpaces.length(); i++) {
            JSONObject space = knownSpaces.optJSONObject(i);
            long id = space.optLong("id");
            railButton(initials(space.optString("name")), "Mở UniSpace " + space.optString("name"),
                    id == spaceId, space.isNull("iconUrl") ? null : space.optString("iconUrl"), () -> loadSpace(id));
        }
        railButton("+", "Tạo UniSpace", false, this::loadTemplatePicker);
        rail.post(() -> rail.scrollTo(0, scroll));
    }

    private void railButton(String title, String description, boolean active, Runnable action) {
        railButton(title, description, active, null, action);
    }

    private void railButton(String title, String description, boolean active, @Nullable String url, Runnable action) {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.setBackground(shape(active ? R.color.us_accent : R.color.us_surface, active ? 16 : 24));
        frame.setClipToOutline(true);
        TextView icon = text(title, 16, active ? R.color.us_on_accent : R.color.us_text, true);
        icon.setGravity(android.view.Gravity.CENTER);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        frame.addView(icon, new android.widget.FrameLayout.LayoutParams(-1, -1));
        NetworkImageView image = new NetworkImageView(this);
        image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        image.setBackground(shape(R.color.us_panel, active ? 14 : 22));
        image.setClipToOutline(true);
        android.widget.FrameLayout.LayoutParams photo = new android.widget.FrameLayout.LayoutParams(-1, -1);
        photo.setMargins(dp(2), dp(2), dp(2), dp(2));
        frame.addView(image, photo);
        image.setImageUrl(url);
        frame.setContentDescription(description);
        frame.setFocusable(true);
        frame.setSelected(active);
        frame.setOnClickListener(view -> { if (!busy) action.run(); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(48), dp(48));
        params.bottomMargin = dp(10);
        binding.spaceRail.addView(frame, params);
    }

    private void editSpaceIcon(JSONObject space) {
        long targetId = space.optLong("id");
        String[] actions = space.isNull("iconUrl") || space.optString("iconUrl").isEmpty()
                ? new String[]{"Chọn ảnh từ máy"} : new String[]{"Chọn ảnh từ máy", "Xóa ảnh hiện tại"};
        new SpaceDialogBuilder().setTitle("Ảnh đại diện UniSpace")
                .setItems(actions, (dialog, index) -> {
                    if (index == 0) {
                        iconEditSpaceId = targetId;
                        spaceIconPicker.launch("image/*");
                    } else {
                        confirm("Xóa ảnh UniSpace?", "Thanh chọn nhóm sẽ hiển thị chữ viết tắt.",
                                () -> mutate("DELETE", "/" + targetId + "/icon", null, () -> loadSpace(targetId)));
                    }
                }).setNegativeButton("Đóng", null).show();
    }

    private void drainIconPick() {
        if (binding == null || busy || pendingIconUri == null || iconEditSpaceId == 0
                || isFinishing() || isDestroyed()) return;
        android.net.Uri uri = android.net.Uri.parse(pendingIconUri);
        long targetId = iconEditSpaceId;
        pendingIconUri = null;
        run(() -> {
            try { return new JSONObject().put("dataUrl", SpaceIconImage.encode(this, uri)); }
            catch (IOException | RuntimeException error) {
                return new JSONObject().put("imageError", "Không thể đọc ảnh đã chọn. Hãy chọn ảnh khác.");
            }
        }, result -> {
            JSONObject data = (JSONObject) result;
            if (data.has("imageError")) { showError(data.optString("imageError")); return; }
            String encoded = data.optString("dataUrl");
            byte[] bytes = android.util.Base64.decode(encoded.substring(encoded.indexOf(',') + 1), android.util.Base64.DEFAULT);
            android.graphics.Bitmap bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            LinearLayout fields = form();
            TextView info = text("Ảnh được cắt vuông để hiển thị trên thanh chọn nhóm.", 13, R.color.us_muted, false);
            fields.addView(info);
            android.widget.ImageView preview = new android.widget.ImageView(this);
            preview.setContentDescription("Xem trước ảnh UniSpace");
            preview.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            preview.setImageBitmap(bitmap);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(180));
            params.topMargin = dp(12);
            fields.addView(preview, params);
            mutationDialog("Xem trước ảnh UniSpace", "Lưu ảnh", fields, "POST", "/" + targetId + "/icon",
                    () -> new JSONObject().put("dataUrl", encoded), () -> loadSpace(targetId));
        });
    }

    private void profile(String role) {
        String name = currentDisplayName.isEmpty() ? api.displayName() : currentDisplayName;
        binding.spaceProfileAvatar.setText(initials(name));
        binding.spaceProfileAvatar.setBackground(shape(R.color.us_accent, 12));
        binding.spaceProfileName.setText(name);
        binding.spaceProfileRole.setText(role);
    }

    private String initials(String name) {
        String[] words = name.trim().split("\\s+");
        if (words.length == 0 || words[0].isEmpty()) return "U";
        String value = words[0].substring(0, 1);
        if (words.length > 1) value += words[words.length - 1].substring(0, 1);
        return value.toUpperCase(java.util.Locale.ROOT);
    }

    private void hero(String eyebrow, String title, String summary) {
        TextView overline = text(eyebrow, 10, R.color.us_accent_text, true);
        overline.setLetterSpacing(0.12f);
        overline.setPadding(0, dp(24), 0, dp(10));
        binding.spaceContent.addView(overline);
        TextView heading = text(title, 26, R.color.us_text, true);
        heading.setLineSpacing(dp(2), 1);
        binding.spaceContent.addView(heading);
        TextView description = text(summary, 13, R.color.us_muted, false);
        description.setLineSpacing(dp(3), 1);
        description.setPadding(0, dp(10), 0, dp(18));
        binding.spaceContent.addView(description);
    }

    private void empty(String title, String summary) {
        card(title, summary, null);
    }

    private String memberInvitationStatus(String value) {
        switch (value) {
            case "ACCEPTED": return "Đã chấp nhận";
            case "DECLINED": return "Đã từ chối";
            case "REVOKED": return "Đã thu hồi";
            case "EXPIRED": return "Đã hết hạn";
            default: return "Đang chờ phản hồi";
        }
    }

    private void inviteFromFriends(String base) {
        run(() -> api.spaces("GET", base + "/invite-friends", null), result -> {
            JSONArray friends = (JSONArray) result;
            java.util.Set<Long> selected = new java.util.LinkedHashSet<>();
            LinearLayout fields = form();
            fields.addView(text("Chọn tối đa 50 bạn. Lời mời có hạn 7 ngày; người nhận chấp nhận trước khi tham gia.",
                    13, R.color.us_muted, false));
            EditText query = field(fields, "Tìm tên hoặc @username", "", 100, InputType.TYPE_CLASS_TEXT);
            query.setSingleLine(true);
            TextView message = text("", 13, R.color.us_accent_text, false);
            fields.addView(message);
            LinearLayout results = new LinearLayout(this);
            results.setOrientation(LinearLayout.VERTICAL);
            results.setContentDescription("Kết quả gửi lời mời");
            fields.addView(results);
            TextView count = text("", 12, R.color.us_muted, true);
            count.setPadding(0, dp(12), 0, dp(8));
            fields.addView(count);
            LinearLayout rows = new LinearLayout(this);
            rows.setOrientation(LinearLayout.VERTICAL);
            fields.addView(rows);
            androidx.appcompat.app.AlertDialog picker = new SpaceDialogBuilder()
                    .setTitle("Mời từ danh bạ").setView(scrollForm(fields))
                    .setPositiveButton("Gửi lời mời (0)", null).setNegativeButton("Đóng", null).create();
            Runnable update = () -> {
                rows.removeAllViews();
                int found = 0;
                String needle = UniSpaceSearch.normalize(query.getText().toString());
                for (int i = 0; i < friends.length(); i++) {
                    JSONObject friend = friends.optJSONObject(i);
                    String name = friend.optString("displayName", friend.optString("username"));
                    String alias = friend.isNull("alias") ? "" : friend.optString("alias");
                    String searchable = UniSpaceSearch.normalize(alias + " " + name + " @" + friend.optString("username"));
                    boolean matches = true;
                    for (String word : needle.split(" ")) if (!searchable.contains(word)) { matches = false; break; }
                    if (!matches) continue;
                    found++;
                    long id = friend.optLong("id");
                    boolean available = "AVAILABLE".equals(friend.optString("status"));
                    String state = "MEMBER".equals(friend.optString("status")) ? "Đã là thành viên"
                            : available ? "Chọn để mời" : "Đang chờ phản hồi";
                    Runnable toggle = () -> {
                        if (busy) return;
                        if (selected.contains(id)) selected.remove(id);
                        else if (selected.size() < 50) selected.add(id);
                        else Toast.makeText(this, "Mỗi lần chọn tối đa 50 bạn", Toast.LENGTH_SHORT).show();
                        refreshFriendChoices(picker, query);
                    };
                    LinearLayout row = friendChoice(rows, friend, alias.isEmpty() ? name : alias,
                            "@" + friend.optString("username") + " · " + state, available && !busy, toggle);
                    android.widget.CheckBox check = new android.widget.CheckBox(this);
                    check.setContentDescription("Chọn @" + friend.optString("username"));
                    check.setChecked(selected.contains(id));
                    check.setEnabled(available && !busy);
                    check.setOnClickListener(v -> toggle.run());
                    row.addView(check);
                }
                count.setText("Bạn bè · " + found + "/" + friends.length() + " · Đã chọn " + selected.size());
                if (found == 0) empty(rows, friends.length() == 0 ? "Chưa có bạn bè để mời" : "Không tìm thấy bạn bè",
                        friends.length() == 0 ? "Kết bạn trong Danh bạ rồi quay lại để gửi lời mời."
                                : "Thử tên hoặc username khác; những bạn đã chọn vẫn được giữ.");
                if (picker.isShowing()) {
                    android.widget.Button send = picker.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE);
                    send.setText("Gửi lời mời (" + selected.size() + ")");
                    send.setEnabled(!busy && !selected.isEmpty());
                    picker.getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).setEnabled(!busy);
                    picker.setCancelable(!busy);
                }
                query.setEnabled(!busy);
            };
            query.setTag(update);
            query.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) { update.run(); }
                @Override public void afterTextChanged(Editable text) {}
            });
            picker.show();
            // Keep the count and Close actions on one row on narrow phones.
            for (int which : new int[]{androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE,
                    androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE}) {
                android.widget.Button action = picker.getButton(which);
                action.setTextSize(12);
                action.setMinWidth(0);
                action.setMinimumWidth(0);
                action.setPadding(dp(6), 0, dp(6), 0);
            }
            picker.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                if (busy || selected.isEmpty()) return;
                JSONArray ids = new JSONArray();
                StringBuilder names = new StringBuilder();
                for (int i = 0; i < friends.length(); i++) {
                    JSONObject friend = friends.optJSONObject(i);
                    if (!selected.contains(friend.optLong("id"))) continue;
                    ids.put(friend.optLong("id"));
                    names.append("• ").append(friend.optString("displayName")).append("\n");
                }
                confirm("Mời " + ids.length() + " bạn vào UniSpace?", names
                        + "\nNgười nhận có thể chấp nhận hoặc từ chối.", () -> {
                    run(() -> api.spaces("POST", base + "/member-invitations/batch", new JSONObject().put("recipientIds", ids)),
                            response -> {
                                JSONObject data = (JSONObject) response;
                                JSONObject totals = data.optJSONObject("counts");
                                message.setTextColor(getColor(R.color.us_accent_text));
                                message.setText("Đã gửi: " + totals.optInt("SENT") + " · Đang chờ: " + totals.optInt("PENDING")
                                        + " · Đã tham gia: " + totals.optInt("MEMBER") + " · Lỗi: " + totals.optInt("FAILED"));
                                results.removeAllViews();
                                JSONArray answers = data.optJSONArray("results");
                                for (int i = 0; i < answers.length(); i++) {
                                    JSONObject answer = answers.optJSONObject(i);
                                    long id = answer.optLong("recipientId");
                                    String state = answer.optString("status");
                                    boolean failed = "FAILED".equals(state);
                                    String name = "Bạn bè";
                                    for (int j = 0; j < friends.length(); j++) {
                                        JSONObject friend = friends.optJSONObject(j);
                                        if (friend.optLong("id") != id) continue;
                                        name = friend.optString("displayName") + " (@" + friend.optString("username") + ")";
                                        if (!failed) {
                                            selected.remove(id);
                                            try { friend.put("status", "MEMBER".equals(state) ? "MEMBER" : "PENDING"); }
                                            catch (JSONException impossible) { throw new IllegalStateException(impossible); }
                                        }
                                    }
                                    String label = "SENT".equals(state) ? "Đã gửi lời mời"
                                            : "PENDING".equals(state) ? "Đang chờ phản hồi"
                                            : "MEMBER".equals(state) ? "Đã là thành viên"
                                            : answer.optString("message", "Chưa gửi được, hãy thử lại");
                                    TextView row = text(name + "\n" + label, 13,
                                            failed ? R.color.us_danger : R.color.us_accent_text, false);
                                    row.setPadding(0, dp(8), 0, dp(8));
                                    results.addView(row);
                                }
                                refreshFriendChoices(picker, query);
                            }, error -> {
                                message.setTextColor(getColor(R.color.us_danger));
                                message.setText(error + "\nDanh sách đã chọn được giữ lại để thử lại.");
                                refreshFriendChoices(picker, query);
                            });
                    refreshFriendChoices(picker, query);
                });
            });
            update.run();
        });
    }

    private void refreshFriendChoices(androidx.appcompat.app.AlertDialog picker, EditText query) {
        if (picker.isShowing() && query.getTag() instanceof Runnable) ((Runnable) query.getTag()).run();
    }

    private LinearLayout friendChoice(LinearLayout parent, JSONObject friend, String name, String detail,
                              boolean available, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(12), dp(10), dp(12));
        row.setBackground(shape(R.color.us_panel, 10));
        row.setContentDescription("Bạn bè @" + friend.optString("username"));
        android.widget.FrameLayout avatar = new android.widget.FrameLayout(this);
        avatar.setBackground(shape(R.color.us_raised, 12));
        avatar.setClipToOutline(true);
        TextView fallback = text(initials(name), 14, R.color.us_accent_text, true);
        fallback.setGravity(android.view.Gravity.CENTER);
        avatar.addView(fallback, new android.widget.FrameLayout.LayoutParams(-1, -1));
        NetworkImageView image = new NetworkImageView(this);
        image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.addView(image, new android.widget.FrameLayout.LayoutParams(-1, -1));
        image.setImageUrl(friend.isNull("avatarUrl") ? null : friend.optString("avatarUrl"));
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(dp(44), dp(44));
        avatarParams.setMarginEnd(dp(12));
        row.addView(avatar, avatarParams);
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(text(name, 14, R.color.us_text, true));
        TextView sub = text(detail, 12, R.color.us_muted, false);
        sub.setPadding(0, dp(4), 0, 0);
        copy.addView(sub);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        row.setEnabled(available);
        if (available) {
            row.setFocusable(true);
            row.setForeground(getDrawable(android.R.drawable.list_selector_background));
            row.setOnClickListener(view -> { if (!busy) action.run(); });
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        parent.addView(row, params);
        return row;
    }

    private void loadMemberInvitationInbox(long before) {
        run(() -> new JSONObject().put("page", api.spaces("GET",
                "/member-invitations" + (before == 0 ? "" : "?before=" + before), null))
                .put("displayName", ZoloApi.get(this).me().displayName), result -> {
            JSONObject data = (JSONObject) result;
            JSONObject page = data.optJSONObject("page");
            currentDisplayName = data.optString("displayName", "bạn");
            spaceId = 0;
            viewingAudit = false;
            viewingMemberInvitations = true;
            memberInvitationsBefore = before;
            resetContent("Lời mời UniSpace");
            binding.spaceSubtitle.setText("Chấp nhận hoặc từ chối trước khi tham gia");
            renderRail();
            profile("Lời mời đang chờ");
            hero("KẾT NỐI VỚI NHÓM", "Lời mời nhận được", "Bạn chỉ trở thành thành viên khi chọn Chấp nhận.");
            JSONArray items = page.optJSONArray("items");
            if (items.length() == 0) empty("Không có lời mời đang chờ", "Lời mời mới từ bạn bè sẽ xuất hiện tại đây.");
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                card(item.optString("spaceName"), item.optString("inviterName") + " mời bạn"
                        + "\nHết hạn " + auditTime(item.optString("expiresAt")), () -> respondMemberInvitation(item));
            }
            if (!page.isNull("nextBefore")) button(binding.spaceContent, "Lời mời cũ hơn",
                    () -> loadMemberInvitationInbox(page.optLong("nextBefore")));
            if (before != 0) button(binding.spaceContent, "Lời mời mới nhất", () -> loadMemberInvitationInbox(0));
            button(binding.spaceContent, "Về danh sách UniSpace", this::loadList);
        });
    }

    private void respondMemberInvitation(JSONObject item) {
        LinearLayout fields = form();
        fields.addView(text(item.optString("inviterName") + " mời bạn tham gia.\n\n"
                + item.optString("spaceDescription") + "\n\nHết hạn " + auditTime(item.optString("expiresAt")),
                14, R.color.us_text, false));
        androidx.appcompat.app.AlertDialog dialog = new SpaceDialogBuilder()
                .setTitle(item.optString("spaceName")).setView(scrollForm(fields)).create();
        // Full-width actions remain reachable on narrow screens and with larger text.
        button(fields, "Chấp nhận", () -> { dialog.dismiss(); submitMemberInvitationResponse(item, "ACCEPT"); });
        button(fields, "Từ chối", () -> { dialog.dismiss(); submitMemberInvitationResponse(item, "DECLINE"); });
        button(fields, "Để sau", dialog::dismiss);
        dialog.show();
    }

    private void submitMemberInvitationResponse(JSONObject item, String action) {
        run(() -> api.spaces("POST", "/member-invitations/" + item.optLong("id") + "/respond",
                new JSONObject().put("action", action)), result -> {
            JSONObject answer = (JSONObject) result;
            if (answer.optBoolean("joined")) loadSpace(answer.optLong("spaceId"));
            else {
                Toast.makeText(this, "DECLINE".equals(action) ? "Đã từ chối lời mời." : "Lời mời đã được xử lý.",
                        Toast.LENGTH_SHORT).show();
                loadMemberInvitationInbox(0);
            }
        }, error -> {
            showError(error);
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            loadMemberInvitationInbox(0);
        });
    }

    private void sentMemberInvitations(String base, long before) {
        run(() -> api.spaces("GET", base + "/member-invitations" + (before == 0 ? "" : "?before=" + before), null), result -> {
            JSONObject page = (JSONObject) result;
            JSONArray items = page.optJSONArray("items");
            java.util.List<String> choices = new java.util.ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                choices.add(item.optString("recipientName") + " (@" + item.optString("recipientUsername") + ")\n"
                        + memberInvitationStatus(item.optString("status")) + " · Hết hạn "
                        + auditTime(item.optString("expiresAt")));
            }
            boolean more = !page.isNull("nextBefore");
            if (more) choices.add("Lời mời cũ hơn");
            MaterialAlertDialogBuilder dialog = new SpaceDialogBuilder().setTitle("Lời mời đã gửi")
                    .setNegativeButton("Đóng", null);
            if (choices.isEmpty()) dialog.setMessage("Chưa có lời mời từ danh bạ.");
            else dialog.setItems(choices.toArray(new String[0]), (view, index) -> {
                if (index == items.length()) { sentMemberInvitations(base, page.optLong("nextBefore")); return; }
                JSONObject item = items.optJSONObject(index);
                if (!"PENDING".equals(item.optString("status"))) {
                    new SpaceDialogBuilder().setTitle(memberInvitationStatus(item.optString("status")))
                            .setMessage("Người nhận: " + item.optString("recipientName")).setPositiveButton("Đóng", null).show();
                    return;
                }
                confirm("Thu hồi lời mời thành viên?", "Người nhận sẽ không thể dùng lời mời này để vào nhóm.",
                        () -> mutate("DELETE", base + "/member-invitations/" + item.optLong("id"), null,
                                () -> sentMemberInvitations(base, before)));
            });
            dialog.show();
        });
    }

    private void enterInvite() {
        LinearLayout fields = form();
        EditText input = field(fields, "Link hoặc mã mời", "", 200, InputType.TYPE_CLASS_TEXT);
        androidx.appcompat.app.AlertDialog dialog = new SpaceDialogBuilder()
                .setTitle("Tham gia UniSpace").setView(scrollForm(fields))
                .setNegativeButton("Hủy", null).setNeutralButton("Quét QR", (view, which) -> {
                    com.journeyapps.barcodescanner.ScanOptions options = new com.journeyapps.barcodescanner.ScanOptions();
                    options.setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE);
                    options.setPrompt("Quét QR mời vào UniSpace");
                    options.setBeepEnabled(false);
                    options.setOrientationLocked(false);
                    inviteScanner.launch(options);
                }).setPositiveButton("Xem lời mời", null).show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String token = SpaceInviteLink.tokenFrom(UiUtils.text(input.getText()));
            if (token == null) { input.setError("Nhập link hoặc mã mời UniSpace hợp lệ"); return; }
            dialog.dismiss();
            previewInvite(token);
        });
    }

    private void clearInvite() {
        pendingInvite = null;
        getIntent().removeExtra("invite_token");
    }

    private void joinPolicyDialog(String base, Runnable refresh) {
        run(() -> api.spaces("GET", base + "/join-policy", null), result -> {
            JSONObject policy = (JSONObject) result;
            LinearLayout fields = form();
            CheckBox enabled = new CheckBox(this);
            enabled.setText("Bật duyệt khi vào bằng link/QR");
            enabled.setChecked(policy.optBoolean("enabled"));
            fields.addView(enabled);
            fields.addView(text("Tối đa 5 câu hỏi. Bỏ trống câu không dùng. Đơn chờ duyệt chưa được xem kênh. "
                    + "Lời mời trực tiếp từ quản trị qua danh bạ vẫn dùng như trước.", 12, R.color.us_muted, false));
            JSONArray old = policy.optJSONArray("questions");
            EditText[] prompts = new EditText[5];
            CheckBox[] required = new CheckBox[5];
            for (int i = 0; i < 5; i++) {
                JSONObject question = old == null ? null : old.optJSONObject(i);
                String initial = question == null ? (i == 0 ? "Bạn muốn tham gia UniSpace vì lý do gì?" : "")
                        : question.optString("prompt");
                prompts[i] = field(fields, "Câu hỏi " + (i + 1), initial, 200, InputType.TYPE_CLASS_TEXT);
                required[i] = new CheckBox(this);
                required[i].setText("Bắt buộc câu " + (i + 1));
                required[i].setChecked(question == null || question.optBoolean("required"));
                fields.addView(required[i]);
            }
            mutationDialog("Điều kiện tham gia", "Lưu điều kiện", fields, "PATCH", base + "/join-policy", () -> {
                JSONArray questions = new JSONArray();
                for (int i = 0; i < prompts.length; i++) {
                    String prompt = UiUtils.text(prompts[i].getText());
                    if (!prompt.isEmpty()) questions.put(new JSONObject().put("prompt", prompt).put("required", required[i].isChecked()));
                }
                if (enabled.isChecked() && questions.length() == 0) {
                    prompts[0].setError("Thêm ít nhất một câu hỏi"); prompts[0].requestFocus(); return null;
                }
                return new JSONObject().put("enabled", enabled.isChecked()).put("questions", questions);
            }, refresh);
        });
    }

    private String joinStatus(String status) {
        switch (status) {
            case "PENDING": return "Chờ duyệt";
            case "APPROVED": return "Đã chấp nhận";
            case "REJECTED": return "Đã từ chối";
            case "WITHDRAWN": return "Đã rút đơn";
            case "EXPIRED": return "Đơn hoặc lời mời đã hết hiệu lực";
            case "SUPERSEDED": return "Đã tham gia bằng cách khác";
            default: return status;
        }
    }

    private void loadJoinRequests(long reviewSpaceId, long before, boolean all) {
        String path = reviewSpaceId == 0 ? "/join-requests/mine" : "/" + reviewSpaceId + "/join-requests";
        path += reviewSpaceId == 0 ? "?" : "?status=" + (all ? "ALL" : "PENDING") + "&";
        if (before > 0) path += "before=" + before;
        String requestPath = path;
        run(() -> api.spaces("GET", requestPath, null), result -> {
            JSONObject page = (JSONObject) result;
            viewingAudit = false;
            viewingMemberInvitations = false;
            viewingJoinRequests = true;
            joinReviewSpaceId = reviewSpaceId;
            joinRequestsBefore = before;
            joinRequestsAll = all;
            spaceId = reviewSpaceId;
            resetContent(reviewSpaceId == 0 ? "Đơn của tôi" : "Yêu cầu tham gia");
            binding.spaceSubtitle.setText(reviewSpaceId == 0 ? "Theo dõi kết quả xét duyệt" : "Xét duyệt thành viên mới");
            renderRail();
            profile(reviewSpaceId == 0 ? "Tài khoản Zolo" : "Quản lý thành viên");
            hero("THAM GIA UNISPACE", reviewSpaceId == 0 ? "Đơn xin tham gia" : "Duyệt thành viên",
                    reviewSpaceId == 0 ? "Bạn chỉ có quyền vào nhóm sau khi đơn được chấp nhận."
                            : "Xem câu trả lời và quyết định ai được tham gia UniSpace.");
            if (reviewSpaceId > 0) button(binding.spaceContent, all ? "Chỉ xem đơn chờ duyệt" : "Xem tất cả đơn",
                    () -> loadJoinRequests(reviewSpaceId, 0, !all));
            JSONArray items = page.optJSONArray("items");
            if (items.length() == 0) empty(binding.spaceContent, "Chưa có đơn", "Đơn xin tham gia sẽ xuất hiện tại đây.");
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                LinearLayout row = card(binding.spaceContent,
                        reviewSpaceId == 0 ? item.optString("spaceName") : item.optString("displayName") + " (@" + item.optString("username") + ")",
                        joinStatus(item.optString("status")) + "\nGửi lúc " + auditTime(item.optString("createdAt")),
                        () -> showJoinRequest(item, reviewSpaceId == 0));
                row.setContentDescription("Mở đơn tham gia " + item.optLong("id"));
            }
            long next = page.optLong("nextBefore");
            if (next > 0) button(binding.spaceContent, "Xem đơn cũ hơn", () -> loadJoinRequests(reviewSpaceId, next, all));
            if (before > 0) button(binding.spaceContent, "Về đơn mới nhất", () -> loadJoinRequests(reviewSpaceId, 0, all));
        });
    }

    private void showJoinRequest(JSONObject item, boolean mine) {
        final androidx.appcompat.app.AlertDialog[] details = new androidx.appcompat.app.AlertDialog[1];
        LinearLayout fields = form();
        fields.addView(text(joinStatus(item.optString("status")), 16, R.color.us_accent_text, true));
        fields.addView(text(item.optString("displayName") + " · @" + item.optString("username"), 13, R.color.us_text, true));
        JSONArray answers = item.optJSONArray("answers");
        for (int i = 0; answers != null && i < answers.length(); i++) {
            JSONObject answer = answers.optJSONObject(i);
            card(fields, answer.optString("prompt") + (answer.optBoolean("required") ? " *" : ""),
                    answer.optString("answer").isEmpty() ? "Không trả lời" : answer.optString("answer"), null);
        }
        String note = item.optString("reviewNote");
        if (!note.isEmpty()) card(fields, "Ghi chú xét duyệt", note, null);
        fields.addView(text("Gửi: " + auditTime(item.optString("createdAt")) + "\nHạn xử lý: "
                + auditTime(item.optString("expiresAt")), 12, R.color.us_muted, false));
        if (!item.isNull("resolvedAt")) fields.addView(text("Xử lý: " + auditTime(item.optString("resolvedAt")),
                12, R.color.us_muted, false));
        if (!mine && item.optString("status").equals("PENDING")) {
            button(fields, "Chấp nhận", () -> {
                details[0].dismiss();
                binding.getRoot().post(() -> reviewJoinRequest(item, true));
            });
            button(fields, "Từ chối", () -> {
                details[0].dismiss();
                binding.getRoot().post(() -> reviewJoinRequest(item, false));
            });
        }
        MaterialAlertDialogBuilder dialog = new SpaceDialogBuilder()
                .setTitle(mine ? item.optString("spaceName") : "Xem đơn tham gia")
                .setView(scrollForm(fields)).setNegativeButton("Đóng", null);
        if (mine && item.optString("status").equals("PENDING")) {
            dialog.setPositiveButton("Rút đơn", (view, which) -> binding.getRoot().post(() -> confirm("Rút đơn tham gia?",
                    "Bạn có thể gửi đơn mới qua lời mời còn hiệu lực.",
                    () -> mutate("POST", "/join-requests/" + item.optLong("id") + "/withdraw", new JSONObject(),
                            () -> loadJoinRequests(0, 0, true)))));
        } else if (mine && item.optBoolean("joined")) {
            dialog.setPositiveButton("Mở UniSpace", (view, which) -> loadSpace(item.optLong("spaceId")));
        }
        details[0] = dialog.show();
    }

    private void reviewJoinRequest(JSONObject item, boolean approve) {
        LinearLayout fields = form();
        fields.addView(text((approve ? "Thêm " : "Từ chối ") + item.optString("displayName")
                + (approve ? " vào UniSpace với vai trò Member." : ". Người gửi sẽ thấy kết quả và ghi chú."),
                14, R.color.us_text, false));
        EditText note = field(fields, "Ghi chú cho người gửi", "", 500,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        mutationDialog(approve ? "Chấp nhận yêu cầu?" : "Từ chối yêu cầu?", approve ? "Chấp nhận" : "Từ chối",
                fields, "POST", "/" + joinReviewSpaceId + "/join-requests/" + item.optLong("id") + "/review",
                () -> new JSONObject().put("action", approve ? "APPROVE" : "REJECT").put("note", UiUtils.text(note.getText())),
                () -> loadJoinRequests(joinReviewSpaceId, 0, joinRequestsAll));
    }

    private void joinApplicationForm(String token, JSONObject invitation) {
        JSONObject policy = invitation.optJSONObject("joinPolicy");
        JSONArray questions = policy.optJSONArray("questions");
        LinearLayout fields = form();
        fields.addView(text("Trả lời câu hỏi của " + invitation.optString("name")
                + ". Bạn chưa được xem kênh cho đến khi đơn được duyệt.", 13, R.color.us_muted, false));
        EditText[] answers = new EditText[questions.length()];
        for (int i = 0; i < questions.length(); i++) {
            JSONObject question = questions.optJSONObject(i);
            fields.addView(text(question.optString("prompt") + (question.optBoolean("required") ? " *" : ""),
                    14, R.color.us_text, true));
            answers[i] = field(fields, "Trả lời câu " + (i + 1), "", 1000,
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        }
        final androidx.appcompat.app.AlertDialog[] dialog = new androidx.appcompat.app.AlertDialog[1];
        button(fields, "Tải lại câu hỏi", () -> {
            if (dialog[0] != null) dialog[0].dismiss();
            previewInvite(token);
        });
        dialog[0] = mutationDialog("Gửi yêu cầu tham gia", "Gửi đơn", fields, "POST", "/invites/apply", () -> {
            JSONArray payload = new JSONArray();
            for (int i = 0; i < answers.length; i++) {
                JSONObject question = questions.optJSONObject(i);
                String answer = UiUtils.text(answers[i].getText());
                if (question.optBoolean("required") && answer.isEmpty()) {
                    answers[i].setError("Câu hỏi bắt buộc"); answers[i].requestFocus(); return null;
                }
                payload.put(new JSONObject().put("questionId", question.optString("id")).put("answer", answer));
            }
            return new JSONObject().put("token", token).put("policyVersion", policy.optInt("version")).put("answers", payload);
        }, () -> { clearInvite(); loadJoinRequests(0, 0, true); });
        if (dialog[0] != null) {
            dialog[0].getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
                dialog[0].dismiss(); clearInvite(); loadList();
            });
            dialog[0].setOnCancelListener(view -> { clearInvite(); loadList(); });
        }
    }

    private void previewInvite(String token) {
        pendingInvite = token;
        if (knownSpaces.length() == 0) {
            resetContent("Tham gia UniSpace");
            renderRail();
            profile("Lời mời UniSpace");
            hero("LỜI MỜI UNISPACE", "Kết nối cùng nhóm", "Xem thông tin và xác nhận trước khi tham gia.");
            button(binding.spaceContent, "Nhập lời mời khác", () -> { clearInvite(); enterInvite(); });
        }
        run(() -> api.spaces("POST", "/invites/preview", new JSONObject().put("token", token)), result -> {
            JSONObject invitation = (JSONObject) result;
            JSONObject policy = invitation.optJSONObject("joinPolicy");
            JSONObject request = invitation.optJSONObject("joinRequest");
            if (!invitation.optBoolean("alreadyMember") && policy != null && policy.optBoolean("enabled")) {
                boolean pending = request != null && request.optString("status").equals("PENDING");
                new SpaceDialogBuilder().setTitle("Lời mời: " + invitation.optString("name"))
                        .setMessage(invitation.optString("description") + "\nNhóm yêu cầu xét duyệt trước khi tham gia. "
                                + (pending ? "Bạn đã có đơn chờ duyệt." : "Bạn cần trả lời " + policy.optJSONArray("questions").length() + " câu hỏi.")
                                + "\nLời mời hết hạn: " + auditTime(invitation.optString("expiresAt")))
                        .setNegativeButton("Hủy", (dialog, which) -> { clearInvite(); loadList(); })
                        .setOnCancelListener(dialog -> { clearInvite(); loadList(); })
                        .setPositiveButton(pending ? "Xem đơn đã gửi" : "Gửi yêu cầu", (dialog, which) -> {
                            if (pending) { clearInvite(); loadJoinRequests(0, 0, true); }
                            else joinApplicationForm(token, invitation);
                        }).show();
                return;
            }
            new SpaceDialogBuilder().setTitle("Lời mời: " + invitation.optString("name"))
                    .setMessage(invitation.optString("description", "") + "\nHết hạn: "
                            + auditTime(invitation.optString("expiresAt"))
                            + "\nCòn " + invitation.optInt("remainingUses") + " lượt tham gia.")
                    .setNegativeButton("Hủy", (dialog, which) -> { clearInvite(); loadList(); })
                    .setOnCancelListener(dialog -> { clearInvite(); loadList(); })
                    .setPositiveButton(invitation.optBoolean("alreadyMember") ? "Mở UniSpace" : "Tham gia",
                            (dialog, which) -> {
                                if (invitation.optBoolean("alreadyMember")) {
                                    clearInvite();
                                    loadSpace(invitation.optLong("spaceId"));
                                } else {
                                    run(() -> api.spaces("POST", "/invites/accept", new JSONObject().put("token", token)),
                                            accepted -> {
                                                clearInvite();
                                                selectedTab = 0;
                                                loadSpace(((JSONObject) accepted).optLong("spaceId"));
                                            });
                                }
                            }).show();
        });
    }

    private void manageInvites(String base, @Nullable Long before) {
        run(() -> api.spaces("GET", base + "/invites" + (before == null ? "" : "?before=" + before), null), result -> {
            JSONObject page = (JSONObject) result;
            JSONArray items = page.optJSONArray("items");
            java.util.List<String> titles = new java.util.ArrayList<>();
            titles.add("+ Tạo lời mời");
            for (int i = 0; i < items.length(); i++) {
                JSONObject invite = items.optJSONObject(i);
                String status = !invite.isNull("revokedAt") ? "Đã thu hồi"
                        : invite.optInt("uses") >= invite.optInt("maxUses") ? "Đã hết lượt" : "Hết hạn "
                        + auditTime(invite.optString("expiresAt"));
                titles.add("#" + invite.optLong("id") + " · " + invite.optInt("uses") + "/"
                        + invite.optInt("maxUses") + " lượt\n" + status);
            }
            long next = page.optLong("nextBefore");
            if (next > 0) titles.add("Xem lời mời cũ hơn");
            new SpaceDialogBuilder().setTitle("Link và QR mời")
                    .setItems(titles.toArray(new String[0]), (dialog, index) -> {
                        if (index == 0) { createInvite(base); return; }
                        if (index > items.length()) { manageInvites(base, next); return; }
                        JSONObject invite = items.optJSONObject(index - 1);
                        if (!invite.isNull("revokedAt")) {
                            Toast.makeText(this, "Lời mời đã thu hồi", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        confirm("Thu hồi lời mời #" + invite.optLong("id") + "?",
                                "Link và QR này sẽ không cho phép tham gia nữa.",
                                () -> mutate("DELETE", base + "/invites/" + invite.optLong("id"), null,
                                        () -> manageInvites(base, null)));
                    }).setNegativeButton("Đóng", null).show();
        });
    }

    private void createInvite(String base) {
        LinearLayout fields = form();
        TextView durationLabel = new TextView(this);
        durationLabel.setText("Hạn dùng");
        fields.addView(durationLabel);
        Spinner duration = new Spinner(this);
        String[] names = {"1 giờ", "24 giờ", "7 ngày", "30 ngày"};
        int[] hours = {1, 24, 168, 720};
        duration.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        duration.setSelection(1);
        fields.addView(duration);
        EditText uses = field(fields, "Số lượt tham gia (1–1000)", "10", 4, InputType.TYPE_CLASS_NUMBER);
        submitDialog("Tạo lời mời", fields, () -> {
            int limit;
            try { limit = Integer.parseInt(UiUtils.text(uses.getText())); }
            catch (NumberFormatException invalid) { uses.setError("Nhập số lượt từ 1 đến 1000"); return false; }
            if (limit < 1 || limit > 1000) { uses.setError("Nhập số lượt từ 1 đến 1000"); return false; }
            final int maxUses = limit;
            final int expiryHours = hours[duration.getSelectedItemPosition()];
            run(() -> api.spaces("POST", base + "/invites", new JSONObject()
                            .put("expiresInHours", expiryHours).put("maxUses", maxUses)),
                    result -> showCreatedInvite((JSONObject) result));
            return true;
        });
    }

    private void showCreatedInvite(JSONObject invite) {
        String link = invite.optString("link");
        LinearLayout fields = form();
        QrCodeView qr = new QrCodeView(this);
        qr.setContent(link);
        qr.setContentDescription("QR mời vào UniSpace");
        fields.addView(qr, new LinearLayout.LayoutParams(-1, dp(220)));
        TextView info = new TextView(this);
        info.setText("Hết hạn: " + auditTime(invite.optString("expiresAt")) + "\n"
                + invite.optInt("maxUses") + " lượt tham gia\n\n"
                + "Sao chép hoặc chia sẻ link trước khi đóng. Bạn có thể thu hồi trong danh sách lời mời.");
        info.setPadding(0, dp(12), 0, dp(12));
        fields.addView(info);
        new SpaceDialogBuilder().setTitle("Link và QR đã tạo").setView(scrollForm(fields))
                .setNegativeButton("Đóng", null)
                .setPositiveButton("Sao chép link", (dialog, which) -> {
                    ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                    clipboard.setPrimaryClip(ClipData.newPlainText("Lời mời UniSpace", link));
                    Toast.makeText(this, "Đã sao chép link mời", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Chia sẻ", (dialog, which) -> {
                    android.content.Intent share = new android.content.Intent(android.content.Intent.ACTION_SEND)
                            .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, link);
                    startActivity(android.content.Intent.createChooser(share, "Mời vào UniSpace"));
                }).show();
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
            new SpaceDialogBuilder().setTitle("Chuyển quyền Owner")
                    .setMessage("Thêm ít nhất một thành viên để chọn người tiếp quản.")
                    .setPositiveButton("Đóng", null).show();
            return;
        }
        new SpaceDialogBuilder().setTitle("Chọn người tiếp quản")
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

    private JSONArray channelsInCategory(JSONArray channels, long categoryId) {
        JSONArray result = new JSONArray();
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            if (channel.optLong("categoryId", 0) == categoryId) result.put(channel);
        }
        return result;
    }

    private void renderChannelGroups(LinearLayout parent, JSONArray categories, JSONArray matches, JSONArray allChannels,
                                     String base, boolean manage, Runnable refresh, Runnable redraw) {
        if (categories.length() == 0) {
            renderChannelCards(parent, matches, categories, base, manage, refresh);
            return;
        }
        JSONArray uncategorized = channelsInCategory(matches, 0);
        if (uncategorized.length() > 0) renderCategorySection(parent, null, uncategorized, allChannels,
                categories, base, manage, refresh, redraw);
        for (int i = 0; i < categories.length(); i++) {
            JSONObject category = categories.optJSONObject(i);
            JSONArray items = channelsInCategory(matches, category.optLong("id"));
            if (items.length() == 0 && (!manage || !channelQuery.trim().isEmpty())) continue;
            renderCategorySection(parent, category, items, allChannels, categories, base, manage, refresh, redraw);
        }
    }

    private void renderChannelCards(LinearLayout parent, JSONArray channels, JSONArray categories,
                                    String base, boolean manage, Runnable refresh) {
        for (int i = 0; i < channels.length(); i++) {
            JSONObject channel = channels.optJSONObject(i);
            card(parent, (channel.optBoolean("isPrivate") ? "🔒 " : "# ") + channel.optString("name"),
                    (channel.optBoolean("canSend", true) ? "Được nhắn" : "Chỉ đọc") + " · "
                            + (channel.optString("description", "").isEmpty() ? "Mở cuộc trò chuyện" : channel.optString("description")),
                    () -> openChannel(channel, base, manage, refresh, categories));
        }
    }

    private void renderCategorySection(LinearLayout parent, @Nullable JSONObject category, JSONArray channels,
                                       JSONArray allChannels, JSONArray categories, String base, boolean manage,
                                       Runnable refresh, Runnable redraw) {
        long id = category == null ? 0 : category.optLong("id");
        String name = category == null ? "Chưa phân loại" : category.optString("name");
        String preferenceKey = api.userId() + ":" + spaceId + ":" + id;
        android.content.SharedPreferences preferences = getSharedPreferences("unispace_category_collapsed", MODE_PRIVATE);
        boolean searching = !channelQuery.trim().isEmpty();
        boolean collapsed = !searching && preferences.getBoolean(preferenceKey, false);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(-1, -2);
        headerParams.topMargin = dp(10);
        headerParams.bottomMargin = dp(6);
        parent.addView(header, headerParams);
        MaterialButton toggle = new MaterialButton(this);
        toggle.setText((collapsed ? "▸ " : "▾ ") + name + " · " + channels.length());
        toggle.setAllCaps(false);
        toggle.setTextSize(13);
        toggle.setMaxLines(3);
        toggle.setMinWidth(0); toggle.setMinimumWidth(0);
        toggle.setPadding(dp(8), dp(4), dp(8), dp(4));
        toggle.setCornerRadius(dp(10));
        toggle.setTextColor(getColor(R.color.us_text));
        toggle.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.us_raised)));
        toggle.setContentDescription((collapsed ? "Mở rộng danh mục " : "Thu gọn danh mục ") + name);
        toggle.setEnabled(!searching);
        toggle.setOnClickListener(view -> {
            if (busy) return;
            int scrollY = binding.spaceScroll.getScrollY();
            preferences.edit().putBoolean(preferenceKey, !collapsed).apply();
            redraw.run();
            binding.spaceScroll.post(() -> binding.spaceScroll.scrollTo(0, scrollY));
        });
        header.addView(toggle, new LinearLayout.LayoutParams(0, -2, 1));
        if (manage) {
            MaterialButton more = new MaterialButton(this);
            more.setText("⋮");
            more.setTextSize(20);
            more.setMinWidth(0); more.setMinimumWidth(0);
            more.setPadding(0, 0, 0, 0);
            more.setContentDescription("Quản lý danh mục " + name);
            more.setOnClickListener(view -> {
                if (busy) return;
                String[] actions = category == null
                        ? new String[]{"Tạo kênh ở đây", "Sắp xếp kênh"}
                        : new String[]{"Tạo kênh ở đây", "Sắp xếp kênh", "Đổi tên danh mục", "Xóa danh mục"};
                new SpaceDialogBuilder().setTitle(name).setItems(actions, (dialog, choice) -> {
                    if (choice == 0) createChannelDialog(base, refresh, categories, id);
                    else if (choice == 1) channelOrderDialog(channelsInCategory(allChannels, id), id, base, refresh);
                    else if (choice == 2) categoryNameDialog(category, base, refresh);
                    else confirm("Xóa danh mục " + name + "?",
                            "Kênh sẽ chuyển về Chưa phân loại, giữ nguyên lịch sử trò chuyện và quyền truy cập.",
                            () -> mutate("DELETE", base + "/categories/" + id, null, refresh));
                }).setNegativeButton("Đóng", null).show();
            });
            header.addView(more, new LinearLayout.LayoutParams(dp(44), dp(48)));
        }
        if (!collapsed) {
            if (channels.length() == 0) parent.addView(text("Chưa có kênh trong danh mục này", 12, R.color.us_muted, false));
            else renderChannelCards(parent, channels, categories, base, manage, refresh);
        }
    }

    private void categoryNameDialog(@Nullable JSONObject category, String base, Runnable refresh) {
        LinearLayout fields = form();
        EditText name = field(fields, "Tên danh mục", category == null ? "" : category.optString("name"),
                100, InputType.TYPE_CLASS_TEXT);
        fields.addView(text("Tạo nhiều danh mục theo nhu cầu của nhóm; tối đa 100 danh mục trong một UniSpace.",
                13, R.color.us_muted, false));
        button(fields, "Gợi ý tên danh mục", () -> new SpaceDialogBuilder().setTitle("Chọn tên gợi ý")
                .setItems(new String[]{"Thông báo", "Học tập", "Dự án", "Tài liệu", "Hỏi đáp", "Giải trí", "Hoạt động", "Khác"},
                        (dialog, selected) -> name.setText(new String[]{"Thông báo", "Học tập", "Dự án", "Tài liệu",
                                "Hỏi đáp", "Giải trí", "Hoạt động", "Khác"}[selected]))
                .setNegativeButton("Hủy", null).show());
        mutationDialog(category == null ? "Tạo danh mục" : "Đổi tên danh mục", category == null ? "Tạo" : "Lưu",
                fields, category == null ? "POST" : "PATCH",
                base + "/categories" + (category == null ? "" : "/" + category.optLong("id")), () -> {
                    String value = requireName(name);
                    return value.isEmpty() ? null : new JSONObject().put("name", value);
                }, refresh);
    }

    private Spinner categorySpinner(JSONArray categories, long selectedId) {
        String[] names = new String[categories.length() + 1];
        names[0] = "Chưa phân loại";
        int selected = 0;
        for (int i = 0; i < categories.length(); i++) {
            JSONObject category = categories.optJSONObject(i);
            names[i + 1] = category.optString("name");
            if (category.optLong("id") == selectedId) selected = i + 1;
        }
        Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        spinner.setSelection(selected);
        spinner.setMinimumHeight(dp(48));
        return spinner;
    }

    private Object selectedCategoryValue(JSONArray categories, Spinner selected) {
        int index = selected.getSelectedItemPosition();
        return index <= 0 ? JSONObject.NULL : categories.optJSONObject(index - 1).optLong("id");
    }

    private void moveChannelCategory(JSONObject channel, JSONArray categories, String base, Runnable refresh) {
        LinearLayout fields = form();
        fields.addView(text("Chọn danh mục cho #" + channel.optString("name")
                + ". Hội thoại, lịch sử và quyền kênh được giữ nguyên.", 13, R.color.us_muted, false));
        Spinner selected = categorySpinner(categories, channel.optLong("categoryId", 0));
        selected.setContentDescription("Danh mục đích");
        fields.addView(selected);
        mutationDialog("Chuyển danh mục", "Chuyển", fields, "PATCH",
                base + "/channels/" + channel.optLong("id") + "/category",
                () -> new JSONObject().put("categoryId", selectedCategoryValue(categories, selected)), refresh);
    }

    private void categoryOrderDialog(JSONArray categories, String base, Runnable refresh) {
        orderCategoryItems("Sắp xếp danh mục", "danh mục", categories, base + "/categories/order",
                "categoryIds", null, refresh);
    }

    private void channelOrderDialog(JSONArray channels, long categoryId, String base, Runnable refresh) {
        if (channels.length() < 2) {
            Toast.makeText(this, "Cần ít nhất hai kênh để sắp xếp", Toast.LENGTH_SHORT).show();
            return;
        }
        orderCategoryItems("Sắp xếp kênh", "kênh", channels, base + "/channels/order",
                "channelIds", categoryId, refresh);
    }

    private void orderCategoryItems(String title, String itemType, JSONArray items, String path,
                                    String key, @Nullable Long categoryId, Runnable refresh) {
        java.util.List<JSONObject> ordered = new java.util.ArrayList<>();
        for (int i = 0; i < items.length(); i++) ordered.add(items.optJSONObject(i));
        LinearLayout fields = form();
        fields.addView(text("Dùng ↑ / ↓ để đổi thứ tự, sau đó bấm Lưu thứ tự.", 13, R.color.us_muted, false));
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        fields.addView(rows);
        renderCategoryOrderRows(rows, ordered, itemType);
        mutationDialog(title, "Lưu thứ tự", fields, "PATCH", path, () -> {
            JSONArray ids = new JSONArray();
            for (JSONObject item : ordered) ids.put(item.optLong("id"));
            JSONObject body = new JSONObject().put(key, ids);
            if (categoryId != null) body.put("categoryId", categoryId == 0 ? JSONObject.NULL : categoryId);
            return body;
        }, refresh);
    }

    private void renderCategoryOrderRows(LinearLayout parent, java.util.List<JSONObject> ordered, String itemType) {
        parent.removeAllViews();
        for (int i = 0; i < ordered.size(); i++) {
            int index = i;
            JSONObject item = ordered.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.addView(text((i + 1) + ". " + item.optString("name"), 14, R.color.us_text, true),
                    new LinearLayout.LayoutParams(0, -2, 1));
            for (int direction : new int[]{-1, 1}) {
                MaterialButton move = new MaterialButton(this);
                move.setText(direction < 0 ? "↑" : "↓");
                move.setTextSize(18);
                move.setPadding(0, 0, 0, 0);
                move.setMinWidth(0); move.setMinimumWidth(0);
                move.setContentDescription((direction < 0 ? "Nâng " : "Hạ ") + itemType + " " + item.optString("name"));
                move.setEnabled(index + direction >= 0 && index + direction < ordered.size());
                move.setOnClickListener(view -> {
                    java.util.Collections.swap(ordered, index, index + direction);
                    renderCategoryOrderRows(parent, ordered, itemType);
                });
                row.addView(move, new LinearLayout.LayoutParams(dp(44), dp(48)));
            }
            parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void openChannel(JSONObject channel, String base, boolean manage, Runnable refresh, JSONArray categories) {
        String name = channel.optString("name");
        long conversationId = channel.optLong("conversationId");
        String idLabel = conversationId > 0 ? "ID hội thoại: " + conversationId : "Kênh chưa có hội thoại";
        MaterialAlertDialogBuilder dialog = new SpaceDialogBuilder()
                .setTitle("# " + name)
                .setMessage((channel.optBoolean("isPrivate") ? "Kênh riêng tư · " : "")
                        + (channel.optBoolean("canSend", true) ? "Được nhắn" : "Chỉ đọc") + "\n" + idLabel)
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
                        ? new String[]{"Sửa kênh", "Quyền kênh", "Chuyển danh mục", "Lưu trữ kênh"} : new String[]{"Sửa kênh"};
                new SpaceDialogBuilder().setTitle("# " + name)
                        .setItems(actions, (options, index) -> {
                            if (index == 0) {
                                nameDialog("Sửa kênh", name, channel.optString("description", ""),
                                        100, 300, "PATCH", path, refresh);
                            } else if (index == 1) {
                                channelPermissions(base, channel.optLong("id"), refresh);
                            } else if (index == 2) {
                                moveChannelCategory(channel, categories, base, refresh);
                            } else {
                                confirm("Lưu trữ kênh?", "Thành viên sẽ mất quyền truy cập hội thoại.",
                                        () -> mutate("DELETE", path, null, refresh));
                            }
                        }).show();
            });
        }
        dialog.show();
    }

    private void createChannelDialog(String base, Runnable refresh, JSONArray categories, long selectedCategoryId) {
        LinearLayout fields = form();
        EditText name = field(fields, "Tên kênh", "", 100, InputType.TYPE_CLASS_TEXT);
        EditText description = field(fields, "Mô tả", "", 300, InputType.TYPE_CLASS_TEXT);
        fields.addView(text("Danh mục", 13, R.color.us_text, true));
        Spinner category = categorySpinner(categories, selectedCategoryId);
        category.setContentDescription("Danh mục kênh mới");
        fields.addView(category);
        android.widget.CheckBox privateChannel = new android.widget.CheckBox(this);
        privateChannel.setText("Kênh riêng tư");
        fields.addView(privateChannel);
        fields.addView(text("Kênh riêng tư ban đầu chỉ có Owner và người quản lý kênh. Mở Quản lý → Quyền kênh để cấp quyền.", 13, R.color.us_muted, false));
        mutationDialog("Tạo kênh", "Tạo", fields, "POST", base + "/channels", () -> {
            String value = UiUtils.text(name.getText());
            if (value.isEmpty()) throw new JSONException("Nhập tên kênh");
            return new JSONObject().put("name", value).put("description", UiUtils.text(description.getText()))
                    .put("isPrivate", privateChannel.isChecked()).put("categoryId", selectedCategoryValue(categories, category));
        }, refresh);
    }

    private void channelPermissions(String base, long channelId, Runnable refresh) {
        String path = base + "/channels/" + channelId + "/access";
        run(() -> new JSONObject().put("space", api.spaces("GET", base, null))
                .put("policy", api.spaces("GET", path, null)), result -> {
            JSONObject data = (JSONObject) result;
            JSONObject space = data.optJSONObject("space");
            JSONObject policy = data.optJSONObject("policy");
            LinearLayout fields = form();
            android.widget.CheckBox privateChannel = new android.widget.CheckBox(this);
            privateChannel.setText("Kênh riêng tư");
            privateChannel.setChecked(policy.optBoolean("isPrivate"));
            fields.addView(privateChannel);
            fields.addView(text("Owner và người quản lý kênh luôn được xem/nhắn. Quyền thành viên ưu tiên hơn vai trò; Kế thừa dùng quyền vai trò hoặc mặc định.", 13, R.color.us_muted, false));
            fields.addView(text("Quyền mặc định của kênh công khai", 13, R.color.us_text, true));
            android.widget.Spinner defaults = accessSpinner(new String[]{"Chỉ đọc", "Được nhắn"});
            defaults.setSelection("READ".equals(policy.optString("defaultAccess")) ? 0 : 1);
            fields.addView(defaults);
            privateChannel.setOnCheckedChangeListener((v, checked) -> defaults.setEnabled(!checked));
            defaults.setEnabled(!privateChannel.isChecked());
            java.util.List<JSONObject> targets = new java.util.ArrayList<>();
            java.util.List<android.widget.Spinner> choices = new java.util.ArrayList<>();
            JSONArray rules = policy.optJSONArray("rules");
            for (String type : new String[]{"ROLE", "USER"}) {
                fields.addView(text(type.equals("ROLE") ? "Theo vai trò" : "Theo thành viên", 16, R.color.us_text, true));
                JSONArray items = space.optJSONArray(type.equals("ROLE") ? "roles" : "members");
                for (int i = 0; i < items.length(); i++) {
                    JSONObject item = items.optJSONObject(i);
                    long id = item.optLong(type.equals("ROLE") ? "id" : "userId");
                    JSONObject role = type.equals("ROLE") ? item : item.optJSONObject("role");
                    boolean manager = role != null && role.optJSONObject("permissions") != null
                            && role.optJSONObject("permissions").optBoolean("manageChannels");
                    String label = type.equals("ROLE") ? item.optString("name")
                            : item.optString("displayName") + " (@" + item.optString("username") + ")";
                    fields.addView(text(label, 14, R.color.us_text, true));
                    if (manager || (type.equals("USER") && id == space.optLong("ownerId"))) {
                        fields.addView(text("Luôn được xem và nhắn (quản lý kênh)", 12, R.color.us_muted, false));
                        continue;
                    }
                    android.widget.Spinner choice = accessSpinner(new String[]{"Kế thừa", "Không được xem", "Chỉ đọc", "Được nhắn"});
                    choice.setContentDescription("Quyền " + label);
                    for (int j = 0; j < rules.length(); j++) {
                        JSONObject rule = rules.optJSONObject(j);
                        if (type.equals(rule.optString("subjectType")) && id == rule.optLong("subjectId")) {
                            String access = rule.optString("access");
                            choice.setSelection("NONE".equals(access) ? 1 : "READ".equals(access) ? 2 : 3);
                        }
                    }
                    fields.addView(choice);
                    try { targets.add(new JSONObject().put("subjectType", type).put("subjectId", id)); }
                    catch (JSONException impossible) { throw new IllegalStateException(impossible); }
                    choices.add(choice);
                }
            }
            mutationDialog("Quyền kênh", "Lưu quyền", fields, "PATCH", path, () -> {
                JSONArray updated = new JSONArray();
                // Preserve dormant manager overrides so demotion never silently grants access.
                for (int j = 0; j < rules.length(); j++) {
                    JSONObject old = rules.optJSONObject(j);
                    boolean editable = false;
                    for (JSONObject target : targets) if (target.optString("subjectType").equals(old.optString("subjectType"))
                            && target.optLong("subjectId") == old.optLong("subjectId")) editable = true;
                    if (!editable) updated.put(old);
                }
                for (int i = 0; i < choices.size(); i++) {
                    int choice = choices.get(i).getSelectedItemPosition();
                    if (choice != 0) updated.put(new JSONObject(targets.get(i).toString())
                            .put("access", choice == 1 ? "NONE" : choice == 2 ? "READ" : "WRITE"));
                }
                return new JSONObject().put("isPrivate", privateChannel.isChecked())
                        .put("defaultAccess", defaults.getSelectedItemPosition() == 0 ? "READ" : "WRITE").put("rules", updated);
            }, refresh);
        });
    }

    private android.widget.Spinner accessSpinner(String[] items) {
        android.widget.Spinner spinner = new android.widget.Spinner(this);
        spinner.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, items));
        spinner.setMinimumHeight(dp(48));
        return spinner;
    }

    private void archivedChannels(@Nullable JSONArray channels, String base, Runnable refresh) {
        if (channels == null || channels.length() == 0) {
            new SpaceDialogBuilder().setTitle("Kênh đã lưu trữ")
                    .setMessage("Chưa có kênh đã lưu trữ.").setPositiveButton("Đóng", null).show();
            return;
        }
        String[] names = new String[channels.length()];
        for (int i = 0; i < channels.length(); i++) {
            names[i] = "# " + channels.optJSONObject(i).optString("name");
        }
        new SpaceDialogBuilder().setTitle("Kênh đã lưu trữ")
                .setItems(names, (dialog, index) -> {
                    JSONObject channel = channels.optJSONObject(index);
                    LinearLayout fields = form();
                    TextView explanation = new TextView(this);
                    explanation.setText("Thành viên có quyền xem sẽ được mở lại kênh "
                            + "với lịch sử trò chuyện và bình chọn đã có.");
                    fields.addView(explanation);
                    mutationDialog("Khôi phục " + names[index] + "?", "Khôi phục", fields,
                            "POST", base + "/channels/" + channel.optLong("id") + "/restore",
                            JSONObject::new, refresh);
                }).setNegativeButton("Đóng", null).show();
    }

    private void memberActions(JSONObject member, JSONArray roles, String base,
                               boolean canChange, boolean canRemove, Runnable refresh) {
        String path = base + "/members/" + member.optLong("userId");
        java.util.List<String> choices = new java.util.ArrayList<>();
        if (canChange) choices.add("Đổi vai trò");
        if (canRemove) choices.add("Xóa khỏi UniSpace");
        new SpaceDialogBuilder().setTitle(member.optString("displayName"))
                .setItems(choices.toArray(new String[0]), (dialog, index) -> {
                    if ("Đổi vai trò".equals(choices.get(index))) chooseRole(roles, path, refresh);
                    else confirm("Xóa thành viên?", "Tài khoản sẽ mất quyền truy cập các kênh.",
                            () -> mutate("DELETE", path, null, refresh));
                }).show();
    }

    private void chooseRole(JSONArray roles, String path, Runnable refresh) {
        java.util.List<String> names = new java.util.ArrayList<>();
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (int i = 0; i < roles.length(); i++) {
            JSONObject role = roles.optJSONObject(i);
            if (role.optBoolean("assignable")) {
                names.add(role.optString("name"));
                ids.add(role.optLong("id"));
            }
        }
        if (ids.isEmpty()) { showError("Không có vai trò thấp hơn có thể gán."); return; }
        new SpaceDialogBuilder().setTitle("Chọn vai trò")
                .setItems(names.toArray(new String[0]), (dialog, index) -> run(
                        () -> api.spaces("PATCH", path, new JSONObject().put("roleId", ids.get(index))),
                        ignored -> refresh.run())).show();
    }

    private void roleActions(JSONObject role, JSONArray roles, String base, Runnable refresh) {
        if (role.optBoolean("isSystem")) { editSystemRoleColor(role, base, refresh); return; }
        new SpaceDialogBuilder().setTitle(role.optString("name"))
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
        EditText color = roleColorField(fields, creating ? "Vai trò mới" : role.optString("name"),
                creating || role.isNull("colorHex") ? "" : role.optString("colorHex"));
        JSONObject flags = creating ? new JSONObject() : role.optJSONObject("permissions");
        CheckBox channels = checkBox(fields, "Quản lý kênh");
        channels.setChecked(flags.optBoolean("manageChannels"));
        CheckBox members = checkBox(fields, "Quản lý thành viên");
        members.setChecked(flags.optBoolean("manageMembers"));
        CheckBox roleChanges = checkBox(fields, "Đổi vai trò thành viên");
        roleChanges.setChecked(flags.optBoolean("manageRoles"));
        mutationDialog(creating ? "Tạo vai trò" : "Sửa vai trò", "Lưu", fields,
                creating ? "POST" : "PATCH", creating ? base + "/roles" : base + "/roles/" + role.optLong("id"),
                () -> {
                    String value = UiUtils.text(name.getText());
                    if (value.isEmpty()) { name.setError("Nhập tên vai trò"); return null; }
                    Object chosenColor = roleColorValue(color);
                    if (chosenColor == null) return null;
                    return new JSONObject().put("name", value).put("colorHex", chosenColor)
                            .put("permissions", new JSONObject().put("manageChannels", channels.isChecked())
                                    .put("manageMembers", members.isChecked()).put("manageRoles", roleChanges.isChecked()));
                }, refresh);
    }

    private EditText roleColorField(LinearLayout fields, String roleName, String initial) {
        EditText color = field(fields, "Màu #RRGGBB", initial, 7,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        color.setSingleLine(true);
        TextView hint = text("Để trống để dùng màu mặc định. Màu không tự cấp quyền quản lý.", 12, R.color.us_muted, false);
        fields.addView(hint);
        TextView preview = text("Xem trước · " + roleName, 13, R.color.us_text, true);
        preview.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(-1, -2);
        previewParams.topMargin = dp(10);
        fields.addView(preview, previewParams);
        Runnable update = () -> {
            String value = color.getText().toString().trim();
            String background = RoleAppearance.valid(value) ? value : RoleAppearance.defaultColor(roleName);
            preview.setBackground(coloredShape(background, 10));
            preview.setTextColor(android.graphics.Color.parseColor(RoleAppearance.foreground(background)));
            if (value.isEmpty() || RoleAppearance.valid(value)) color.setError(null);
        };
        color.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { update.run(); }
            @Override public void afterTextChanged(Editable text) {}
        });
        String[] names = {"Xanh dương", "Tím", "Hồng", "Đỏ", "Cam", "Xanh lá", "Xám", "Mặc định"};
        String[] colors = {"#5865F2", "#7C3AED", "#DB2777", "#DC2626", "#D97706", "#15803D", "#64748B", ""};
        button(fields, "Bảng màu", () -> new SpaceDialogBuilder().setTitle("Chọn màu vai trò")
                .setItems(names, (dialog, index) -> color.setText(colors[index])).setNegativeButton("Hủy", null).show());
        update.run();
        return color;
    }

    @Nullable private Object roleColorValue(EditText field) {
        String value = field.getText().toString().trim();
        if (value.isEmpty()) return JSONObject.NULL;
        if (!RoleAppearance.valid(value)) { field.setError("Nhập màu dạng #RRGGBB"); return null; }
        return value.toUpperCase(java.util.Locale.ROOT);
    }

    private void editSystemRoleColor(JSONObject role, String base, Runnable refresh) {
        LinearLayout fields = form();
        EditText color = roleColorField(fields, role.optString("name"),
                role.isNull("colorHex") ? "" : role.optString("colorHex"));
        mutationDialog("Màu vai trò " + role.optString("name"), "Lưu màu", fields,
                "PATCH", base + "/roles/" + role.optLong("id"), () -> {
                    Object value = roleColorValue(color);
                    return value == null ? null : new JSONObject().put("colorHex", value);
                }, refresh);
    }

    private void orderRoles(JSONArray roles, String base, Runnable refresh) {
        java.util.List<JSONObject> ordered = new java.util.ArrayList<>();
        for (int i = 0; i < roles.length(); i++) {
            JSONObject role = roles.optJSONObject(i);
            if (!role.optBoolean("isSystem")) ordered.add(role);
        }
        LinearLayout fields = form();
        fields.addView(text("Vai trò cao đứng trên. Owner, Admin và Member giữ thứ bậc cố định. "
                + "Người quản lý cần có quyền phù hợp và chỉ thao tác với vai trò thấp hơn.",
                13, R.color.us_muted, false));
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        fields.addView(rows);
        renderRoleOrderRows(rows, ordered);
        mutationDialog("Sắp xếp thứ bậc vai trò", "Lưu thứ bậc", fields, "PATCH", base + "/roles/order",
                () -> {
                    JSONArray ids = new JSONArray();
                    for (JSONObject role : ordered) ids.put(role.optLong("id"));
                    return new JSONObject().put("roleIds", ids);
                }, refresh);
    }

    private void renderRoleOrderRows(LinearLayout parent, java.util.List<JSONObject> ordered) {
        parent.removeAllViews();
        for (int i = 0; i < ordered.size(); i++) {
            int index = i;
            JSONObject role = ordered.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView name = text((i + 1) + ". " + role.optString("name"), 14, R.color.us_text, true);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            for (int direction : new int[]{-1, 1}) {
                MaterialButton move = new MaterialButton(this);
                move.setText(direction < 0 ? "↑" : "↓");
                move.setTextSize(18);
                move.setPadding(0, 0, 0, 0);
                move.setMinWidth(0); move.setMinimumWidth(0);
                move.setCornerRadius(dp(10));
                move.setContentDescription((direction < 0 ? "Nâng vai trò " : "Hạ vai trò ") + role.optString("name"));
                move.setEnabled(index + direction >= 0 && index + direction < ordered.size());
                move.setOnClickListener(view -> {
                    java.util.Collections.swap(ordered, index, index + direction);
                    renderRoleOrderRows(parent, ordered);
                });
                row.addView(move, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(10);
            parent.addView(row, params);
        }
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

    private androidx.appcompat.app.AlertDialog mutationDialog(String title, String action, LinearLayout fields,
                                String method, String path, MutationPayload payload, Runnable refresh) {
        if (busy) return null;
        TextView error = new TextView(this);
        error.setTextColor(getColor(R.color.us_danger));
        error.setVisibility(View.GONE);
        fields.addView(error);
        androidx.appcompat.app.AlertDialog dialog = new SpaceDialogBuilder()
                .setTitle(title).setView(scrollForm(fields)).setNegativeButton("Hủy", null)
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
                if (!api.isSignedIn()) {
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
        return dialog;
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
        new SpaceDialogBuilder().setTitle(title).setMessage(message)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xác nhận", (dialog, which) -> action.run()).show();
    }

    private void submitDialog(String title, LinearLayout fields, FormSubmit submit) {
        if (busy) return;
        androidx.appcompat.app.AlertDialog dialog = new SpaceDialogBuilder()
                .setTitle(title).setView(scrollForm(fields)).setNegativeButton("Hủy", null)
                .setPositiveButton("Lưu", null).show();
        dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    if (submit.save()) dialog.dismiss();
                });
    }

    private void resetContent(String title) {
        binding.spaceTitle.setText(title);
        binding.spaceSubtitle.setText(viewingAudit ? "Lịch sử hoạt động của nhóm" : "Không gian của bạn");
        binding.spaceContent.removeAllViews();
        binding.spaceContent.setFocusableInTouchMode(true);
        binding.spaceContent.requestFocus();
        binding.spaceTabsScroll.setVisibility(View.GONE);
        binding.spaceStatus.setVisibility(View.GONE);
        binding.spaceScroll.scrollTo(0, 0);
    }

    private android.graphics.drawable.GradientDrawable shape(int color, int radius) {
        android.graphics.drawable.GradientDrawable drawable = new android.graphics.drawable.GradientDrawable();
        drawable.setColor(getColor(color));
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(getColor(color));
        view.setTextSize(size);
        if (bold) view.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        return view;
    }

    private void label(String value, boolean heading) {
        TextView view = text(value, heading ? 12 : 13, R.color.us_muted, heading);
        view.setPadding(0, dp(heading ? 22 : 4), 0, dp(12));
        binding.spaceContent.addView(view);
    }

    private void empty(LinearLayout parent, String title, String subtitle) {
        card(parent, title, subtitle, null);
    }

    private LinearLayout card(String title, String subtitle, @Nullable Runnable action) {
        return card(binding.spaceContent, title, subtitle, action);
    }

    private LinearLayout card(LinearLayout parent, String title, String subtitle, @Nullable Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackground(shape(R.color.us_panel, 12));
        row.setPadding(dp(12), dp(14), dp(12), dp(14));
        row.setMinimumHeight(dp(72));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(8);
        parent.addView(row, params);
        boolean channel = title.startsWith("# ");
        boolean privateChannel = title.startsWith("🔒 ");
        TextView badge = text(privateChannel ? "🔒" : channel ? "#" : initials(title), channel || privateChannel ? 26 : 13,
                R.color.us_accent_text, true);
        badge.setGravity(android.view.Gravity.CENTER);
        badge.setBackground(shape(R.color.us_raised, 12));
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(dp(38), dp(38));
        badgeParams.setMarginEnd(dp(12));
        row.addView(badge, badgeParams);
        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        TextView main = text(channel ? title.substring(2) : title, 15, R.color.us_text, true);
        copy.addView(main);
        if (!subtitle.isEmpty()) {
            TextView sub = text(subtitle, 12, R.color.us_muted, false);
            sub.setPadding(0, dp(5), 0, 0);
            sub.setLineSpacing(dp(2), 1);
            copy.addView(sub);
        }
        if (action != null) {
            android.widget.ImageView arrow = new android.widget.ImageView(this);
            arrow.setImageResource(R.drawable.us_ic_chevron);
            arrow.setImageTintList(android.content.res.ColorStateList.valueOf(getColor(R.color.us_muted)));
            row.addView(arrow, new LinearLayout.LayoutParams(dp(16), dp(20)));
            row.setFocusable(true);
            row.setForeground(getDrawable(android.R.drawable.list_selector_background));
            row.setOnClickListener(view -> { if (!busy) action.run(); });
        }
        return row;
    }

    private android.graphics.drawable.GradientDrawable coloredShape(String hex, int radius) {
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(android.graphics.Color.parseColor(hex));
        background.setCornerRadius(dp(radius));
        return background;
    }

    private void roleCard(LinearLayout parent, String title, String subtitle, @Nullable JSONObject role,
                          boolean showLabel, @Nullable Runnable action) {
        LinearLayout row = card(parent, title, subtitle, action);
        String background = RoleAppearance.background(role);
        int foreground = android.graphics.Color.parseColor(RoleAppearance.foreground(background));
        TextView avatar = (TextView) row.getChildAt(0);
        avatar.setBackground(coloredShape(background, 12));
        avatar.setTextColor(foreground);
        if (showLabel) {
            TextView label = text(roleName(role), 11, R.color.us_text, true);
            label.setTextColor(foreground);
            label.setBackground(coloredShape(background, 6));
            label.setPadding(dp(7), dp(3), dp(7), dp(3));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            params.topMargin = dp(5);
            ((LinearLayout) row.getChildAt(1)).addView(label, 1, params);
        }
    }

    private void button(LinearLayout parent, String title, Runnable action) {
        MaterialButton button = new MaterialButton(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextSize(13);
        button.setCornerRadius(dp(10));
        button.setInsetTop(0);
        button.setInsetBottom(0);
        button.setMinHeight(dp(48));
        boolean primary = title.startsWith("+") || title.equals("Mở Cộng tác");
        boolean danger = title.equals("Rời UniSpace") || title.equals("Lưu trữ UniSpace");
        button.setTextColor(getColor(danger ? R.color.us_danger : primary ? R.color.us_on_accent : R.color.us_text));
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                getColor(primary ? R.color.us_accent : R.color.us_raised)));
        button.setOnClickListener(view -> { if (!busy) action.run(); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(6);
        params.bottomMargin = dp(4);
        parent.addView(button, params);
    }

    private android.widget.ScrollView scrollForm(LinearLayout fields) {
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(fields);
        return scroll;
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
        field.setTextColor(getColor(R.color.us_text));
        field.setHintTextColor(getColor(R.color.us_muted));
        field.setTextSize(15);
        field.setMinHeight(dp(56));
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        android.graphics.drawable.GradientDrawable outline = shape(R.color.us_panel, 10);
        outline.setStroke(dp(1), getColor(R.color.us_outline));
        field.setBackground(outline);
        field.setText(value);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(10);
        params.bottomMargin = dp(8);
        parent.addView(field, params);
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
        boolean background = startingRealtimeRead;
        if (background && backgroundLoading) return;
        if (background) backgroundLoading = true;
        else {
            busy = true;
            viewRevision++;
            binding.spaceRefresh.setEnabled(false);
            binding.spaceProgress.setVisibility(View.VISIBLE);
            binding.spaceStatus.setVisibility(View.GONE);
        }
        RequestState state = new RequestState(background, accessRevision, viewRevision, realtimeScreenKey());
        boolean wasSignedIn = api.isSignedIn();
        UniSpaceApi.IO.execute(() -> {
            try {
                Object data = request.send();
                finishRequest(state, () -> onSuccess.accept(data));
            } catch (UniSpaceApi.ApiException error) {
                finishRequest(state, () -> {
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
                finishRequest(state, () -> {
                    if (wasSignedIn && !api.isSignedIn()) renderLogin();
                    showError("Không kết nối được backend. Kiểm tra server cổng 3000 rồi thử lại.", onFailure);
                });
            } catch (JSONException error) {
                finishRequest(state, () -> showError("Dữ liệu phản hồi từ backend chưa hợp lệ.", onFailure));
            }
        });
    }

    private void finishRequest(RequestState state, Runnable update) {
        runOnUiThread(() -> {
            if (state.background) backgroundLoading = false;
            if (isFinishing() || isDestroyed()) return;
            if (state.background) {
                boolean current = realtime != null && state.access == accessRevision && state.view == viewRevision
                        && state.screen.equals(realtimeScreenKey()) && canApplyRealtime();
                if (current) {
                    captureRealtimePosition();
                    update.run();
                    restoreRealtimePosition();
                } else if (!api.isSignedIn()) renderLogin();
                else if (realtime != null) realtime.signal();
            } else {
                busy = false;
                binding.spaceRefresh.setEnabled(true);
                binding.spaceProgress.setVisibility(View.GONE);
                if (state.access == accessRevision) update.run();
                else if (!api.isSignedIn()) renderLogin();
                drainIconPick();
            }
            if (realtime != null) realtime.poke();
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
