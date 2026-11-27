package vn.edu.course.helloworld;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.io.File;
import java.io.IOException;
import java.io.BufferedWriter;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The entry point for settings that already have a working local or server implementation. */
public class SettingsActivity extends AppCompatActivity {
    private static final String EXTRA_PAGE = "page";
    private static final String DEMO_TRAN_EMAIL = "bao.tran@gmail.com";
    private static final String DEMO_LINH_EMAIL = "ha.linh@gmail.com";
    private String page;
    private LinearLayout content;
    private boolean accountActionInProgress;
    private TextView profileNameView;
    private TextView profileInitialsView;
    private NetworkImageView profileImageView;
    private final ActivityResultLauncher<Intent> exportTextFile = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null
                        && result.getData().getData() != null) {
                    exportMessages(result.getData().getData());
                }
            });

    static Intent accountsIntent(Context context) {
        return new Intent(context, SettingsActivity.class).putExtra(EXTRA_PAGE, "accounts");
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        page = getIntent().getStringExtra(EXTRA_PAGE);
        if (page == null) page = "main";
        buildScreen();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if ("main".equals(page) && profileNameView != null) loadProfile();
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(getColor(R.color.zolo_background));
        setContentView(root);
        UiUtils.applyEdgeToEdge(this, root);

        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setPadding(dp(10), dp(4), dp(20), dp(4));
        GradientDrawable header = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{getColor(R.color.zolo_header_start), getColor(R.color.zolo_header_end)});
        toolbar.setBackground(header);
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(70)));
        ImageButton back = new ImageButton(this);
        back.setImageResource(R.drawable.ic_arrow_back);
        back.setColorFilter(getColor(android.R.color.white));
        back.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        back.setContentDescription(SettingsText.get(this, "Quay lại"));
        back.setOnClickListener(v -> finish());
        toolbar.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView title = label(title(), 22, true, android.R.color.white);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleParams.leftMargin = dp(8);
        toolbar.addView(title, titleParams);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(20), dp(18), dp(32));
        scroll.addView(content);

        switch (page) {
            case "storage": showStorage(); break;
            case "notifications": showNotifications(); break;
            case "messages": showMessages(); break;
            case "quick_replies": showQuickReplies(); break;
            case "calls": showCalls(); break;
            case "contacts": showContacts(); break;
            case "appearance": showAppearance(); break;
            case "accounts": showAccounts(); break;
            case "about": showAbout(); break;
            default: showMain(); break;
        }
    }

    private String title() {
        switch (page) {
            case "storage": return "Dữ liệu trên máy";
            case "notifications": return "Thông báo";
            case "messages": return "Tin nhắn";
            case "quick_replies": return "Tin nhắn nhanh";
            case "calls": return "Cuộc gọi";
            case "contacts": return "Danh bạ";
            case "appearance": return "Giao diện và ngôn ngữ";
            case "accounts": return "Chuyển tài khoản";
            case "about": return "Thông tin về Zolo";
            default: return "Cài đặt";
        }
    }

    private void showMain() {
        profileCard();
        section("Tài khoản của bạn");
        LinearLayout account = group();
        row(account, "Tài khoản và bảo mật", "Mật khẩu, OTP, số điện thoại, thiết bị",
                R.drawable.ic_shield_outline, () -> open(SecurityActivity.class));
        row(account, "Quyền riêng tư", "Ai có thể tìm thấy và liên hệ bạn",
                R.drawable.ic_lock_outline, () -> open(PrivacyActivity.class));
        section("Ứng dụng");
        LinearLayout app = group();
        row(app, "Dữ liệu trên máy", "Xem dung lượng và dọn bộ nhớ đệm",
                R.drawable.ic_delete, () -> navigate("storage"));
        row(app, "Sao lưu tin nhắn văn bản", "Lưu bản sao các tin nhắn lên tệp của bạn",
                R.drawable.ic_chat_outline, this::chooseMessageBackupFile);
        row(app, "Thông báo", "Lời mời kết bạn và cảnh báo đăng nhập",
                R.drawable.ic_notifications, () -> navigate("notifications"));
        row(app, "Tin nhắn", "Tin nhắn nhanh và cách gửi tin",
                R.drawable.ic_chat_outline, () -> navigate("messages"));
        row(app, "Cuộc gọi", "Quyền thiết bị và tài khoản bị chặn",
                R.drawable.ic_call, () -> navigate("calls"));
        row(app, "Danh bạ", "Bạn bè Zolo và nguồn tìm kiếm",
                R.drawable.ic_contacts, () -> navigate("contacts"));
        row(app, "Giao diện và ngôn ngữ", "Cỡ chữ theo điện thoại, tiếng Việt",
                R.drawable.ic_palette, () -> navigate("appearance"));
        section("Thông tin");
        LinearLayout info = group();
        row(info, "Thông tin về Zolo", "Phiên bản và cài đặt ứng dụng",
                R.drawable.ic_profile, () -> navigate("about"));
        row(info, "Chuyển tài khoản", "Chọn tài khoản đã lưu hoặc tài khoản mẫu",
                R.drawable.ic_add_person, () -> navigate("accounts"));
    }

    private void profileCard() {
        MaterialCardView card = card();
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(18), dp(18), dp(18), dp(18));
        row.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(row);
        FrameLayout avatar = new FrameLayout(this);
        TextView initials = label("Z", 22, true, R.color.zolo_primary_dark);
        profileInitialsView = initials;
        initials.setGravity(Gravity.CENTER);
        initials.setBackgroundResource(R.drawable.bg_circle_soft);
        avatar.addView(initials, new FrameLayout.LayoutParams(-1, -1));
        NetworkImageView image = new NetworkImageView(this);
        profileImageView = image;
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundResource(R.drawable.bg_circle_soft);
        image.setClipToOutline(true);
        avatar.addView(image, new FrameLayout.LayoutParams(-1, -1));
        row.addView(avatar, new LinearLayout.LayoutParams(dp(66), dp(66)));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, -2, 1);
        textParams.leftMargin = dp(16);
        row.addView(text, textParams);
        text.addView(label("Hồ sơ của bạn", 13, false, R.color.zolo_text_secondary));
        TextView name = label(getSharedPreferences("zolo_profile", MODE_PRIVATE)
                .getString("name", "Tài khoản Zolo"), 19, true, R.color.zolo_text);
        profileNameView = name;
        text.addView(name);
        row.addView(chevron());
        card.setOnClickListener(v -> open(EditProfileActivity.class));
        card.setClickable(true);
        card.setFocusable(true);
        content.addView(card);
    }

    private void loadProfile() {
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto me = ZoloApi.get(this).me();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    profileNameView.setText(me.displayName);
                    profileInitialsView.setText(ProfileFormatter.initials(me.displayName));
                    profileImageView.setImageUrl(me.avatarUrl);
                });
            } catch (IOException ignored) {
                // Keep the last cached name while offline.
            }
        });
    }

    private void showStorage() {
        TextView usage = label("Đang tính dung lượng…", 26, true, R.color.zolo_text);
        content.addView(usage);
        TextView detail = label("Dữ liệu cục bộ của Zolo trên điện thoại này", 14,
                false, R.color.zolo_text_secondary);
        detail.setPadding(0, dp(5), 0, dp(14));
        content.addView(detail);
        section("Bộ nhớ đệm");
        LinearLayout cache = group();
        TextView cacheSize = row(cache, "Tệp tạm", "Đang tính…", R.drawable.ic_delete,
                this::confirmClearCache);
        section("Quản lý dữ liệu");
        LinearLayout data = group();
        row(data, "Mở cài đặt bộ nhớ Android", "Xem dữ liệu và quyền của ứng dụng",
                R.drawable.us_ic_settings, this::openSystemAppSettings);
        row(data, "Sao lưu tin nhắn văn bản", "Xuất nội dung tin nhắn thành tệp .txt",
                R.drawable.ic_chat_outline, this::chooseMessageBackupFile);
        TextView note = label("Dọn bộ nhớ đệm không xóa tài khoản hay tin nhắn trên server.",
                13, false, R.color.zolo_text_secondary);
        note.setPadding(dp(4), dp(16), dp(4), 0);
        content.addView(note);
        ZoloApi.IO.execute(() -> {
            long cacheBytes = bytes(getCacheDir()) + bytes(getExternalCacheDir());
            long appBytes = bytes(new File(getApplicationInfo().dataDir))
                    + bytes(getExternalCacheDir());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                usage.setText(size(appBytes));
                cacheSize.setText(size(cacheBytes) + " • Nhấn để dọn dẹp");
            });
        });
    }

    private void confirmClearCache() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, "Dọn bộ nhớ đệm?"))
                .setMessage(SettingsText.get(this, "Chỉ xóa tệp tạm trên máy. Dữ liệu tài khoản và tin nhắn trên server vẫn được giữ."))
                .setNegativeButton(SettingsText.get(this, "Hủy"), null)
                .setPositiveButton(SettingsText.get(this, "Dọn dẹp"), (dialog, which) -> ZoloApi.IO.execute(() -> {
                    clearChildren(getCacheDir());
                    clearChildren(getExternalCacheDir());
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, SettingsText.get(this, "Đã dọn bộ nhớ đệm"), Toast.LENGTH_SHORT).show();
                        content.removeAllViews();
                        showStorage();
                    });
                })).show();
    }

    private void showNotifications() {
        section("Kết bạn");
        LinearLayout social = group();
        toggle(social, "Lời mời kết bạn", "Báo khi có lời mời mới",
                SettingsPreferences.FRIEND_REQUESTS, true);
        toggle(social, "Đã chấp nhận kết bạn", "Báo khi lời mời được đồng ý",
                SettingsPreferences.FRIEND_ACCEPTED, true);
        section("Bảo mật");
        LinearLayout security = group();
        toggle(security, "Cảnh báo đăng nhập", "Thông báo khi tài khoản đăng nhập",
                SettingsPreferences.LOGIN_ALERTS, true);
        section("Hiển thị");
        LinearLayout display = group();
        toggle(display, "Xem trước nội dung", "Hiện nội dung trên thông báo của Zolo",
                SettingsPreferences.NOTIFICATION_PREVIEW, true);
        row(display, "Quyền thông báo Android", "Mở cài đặt thông báo của điện thoại",
                R.drawable.ic_notifications, this::openSystemNotificationSettings);
        note("Các lựa chọn này áp dụng cho thông báo do Zolo hiển thị trên thiết bị này.");
    }

    private void showMessages() {
        section("Bong bóng chat");
        LinearLayout bubbles = group();
        toggle(bubbles, "Dùng bong bóng chat", "Mở cuộc trò chuyện nổi trên ứng dụng khác",
                SettingsPreferences.BUBBLE_CHAT, true);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            row(bubbles, "Quyền bong bóng Android", "Cho phép Zolo hiển thị bong bóng trên điện thoại",
                    R.drawable.ic_chat_outline, () -> ChatBubbleManager.openSystemSettings(this));
        }
        note("Trong cuộc trò chuyện, mở menu và chọn Mở bong bóng chat.");
        section("Soạn tin");
        LinearLayout compose = group();
        row(compose, "Quản lý tin nhắn nhanh", "Tạo câu trả lời; gõ / trong ô chat để chọn",
                R.drawable.ic_chat_outline, () -> navigate("quick_replies"));
        toggle(compose, "Gửi khi bấm Enter", "Dùng Enter để gửi, Shift + Enter để xuống dòng",
                SettingsPreferences.SEND_WITH_ENTER, false);
        section("Quyền riêng tư");
        LinearLayout privacy = group();
        row(privacy, "Trạng thái đã xem", "Chọn có cho người khác thấy đã đọc hay không",
                R.drawable.ic_shield_outline, () -> open(PrivacyActivity.class));
        row(privacy, "Tài khoản đã chặn", "Xem và bỏ chặn người dùng",
                R.drawable.ic_lock_outline, () -> open(BlockedUsersActivity.class));
    }

    private void showQuickReplies() {
        List<SettingsPreferences.QuickReply> replies = SettingsPreferences.quickReplies(this);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(54));
        com.google.android.material.button.MaterialButton add =
                new com.google.android.material.button.MaterialButton(this);
        add.setText(SettingsText.get(this, "+  Thêm tin nhắn nhanh"));
        add.setOnClickListener(v -> editQuickReply(-1));
        content.addView(add, buttonParams);
        if (replies.isEmpty()) {
            note("Chưa có tin nhắn nhanh. Tạo một câu trả lời để dùng trong cuộc trò chuyện.");
            return;
        }
        section("Đã lưu trên điện thoại này");
        LinearLayout list = group();
        for (int index = 0; index < replies.size(); index++) {
            final int position = index;
            SettingsPreferences.QuickReply reply = replies.get(index);
            row(list, "/" + reply.shortcut, reply.message, R.drawable.ic_edit,
                    () -> editQuickReply(position));
        }
    }

    private void editQuickReply(int index) {
        List<SettingsPreferences.QuickReply> replies = SettingsPreferences.quickReplies(this);
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(22), 0, dp(22), 0);
        EditText shortcut = new EditText(this);
        shortcut.setHint(SettingsText.get(this, "Lệnh tắt, ví dụ: xinchao"));
        shortcut.setSingleLine(true);
        EditText message = new EditText(this);
        message.setHint(SettingsText.get(this, "Nội dung tin nhắn"));
        message.setMinLines(2);
        fields.addView(shortcut);
        fields.addView(message);
        if (index >= 0) {
            shortcut.setText(replies.get(index).shortcut);
            message.setText(replies.get(index).message);
        }
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, index < 0 ? "Thêm tin nhắn nhanh" : "Sửa tin nhắn nhanh"))
                .setView(fields)
                .setNegativeButton(SettingsText.get(this, "Hủy"), null)
                .setPositiveButton(SettingsText.get(this, "Lưu"), null);
        if (index >= 0) dialog.setNeutralButton(SettingsText.get(this, "Xóa"), (ignored, which) -> {
            replies.remove(index);
            SettingsPreferences.saveQuickReplies(this, replies);
            content.removeAllViews();
            showQuickReplies();
        });
        androidx.appcompat.app.AlertDialog alert = dialog.create();
        alert.setOnShowListener(ignored -> alert.getButton(
                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String key = UiUtils.text(shortcut.getText()).replaceFirst("^/", "");
                    String value = UiUtils.text(message.getText());
                    if (!key.matches("[a-zA-Z0-9_]{1,24}")) {
                        shortcut.setError(SettingsText.get(this, "Chỉ dùng chữ, số hoặc _, tối đa 24 ký tự"));
                        return;
                    }
                    if (value.isEmpty()) {
                        message.setError(SettingsText.get(this, "Nhập nội dung tin nhắn"));
                        return;
                    }
                    for (int i = 0; i < replies.size(); i++) {
                        if (i != index && replies.get(i).shortcut.equalsIgnoreCase(key)) {
                            shortcut.setError(SettingsText.get(this, "Lệnh tắt này đã tồn tại"));
                            return;
                        }
                    }
                    if (index < 0) replies.add(new SettingsPreferences.QuickReply(key, value));
                    else replies.set(index, new SettingsPreferences.QuickReply(key, value));
                    SettingsPreferences.saveQuickReplies(this, replies);
                    alert.dismiss();
                    content.removeAllViews();
                    showQuickReplies();
                }));
        alert.show();
    }

    private void showCalls() {
        section("Quyền và an toàn");
        LinearLayout calls = group();
        row(calls, "Camera, micro và thông báo", "Quản lý quyền cuộc gọi trong Android",
                R.drawable.ic_call, this::openSystemAppSettings);
        row(calls, "Người dùng đã chặn", "Quản lý tài khoản không thể liên hệ bạn",
                R.drawable.ic_lock_outline, () -> open(BlockedUsersActivity.class));
        note("Chất lượng và giao diện cuộc gọi do module Cuộc gọi của nhóm quản lý.");
    }

    private void showContacts() {
        section("Bạn bè Zolo");
        LinearLayout contacts = group();
        row(contacts, "Mở danh bạ", "Xem bạn bè, lời mời và gợi ý",
                R.drawable.ic_contacts, () -> {
                    Intent intent = new Intent(this, HomeActivity.class);
                    intent.putExtra("open_contacts", true);
                    startActivity(intent);
                });
        row(contacts, "Nguồn tìm kiếm và kết bạn", "Số điện thoại, email, username và QR",
                R.drawable.ic_search, () -> open(PrivacyActivity.class));
        note("Danh bạ Zolo lấy từ server. Quyền đọc danh bạ điện thoại chưa được ứng dụng sử dụng.");
    }

    private void showAppearance() {
        section("Giao diện");
        LinearLayout display = group();
        row(display, "Chế độ hiển thị", themeLabel(), R.drawable.ic_palette,
                this::chooseTheme);
        row(display, "Cỡ chữ trên điện thoại", "Mở cài đặt hiển thị của Android",
                R.drawable.ic_palette, () -> startActivity(
                        new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
        section("Ngôn ngữ");
        LinearLayout language = group();
        row(language, "Ngôn ngữ ứng dụng", languageLabel(),
                R.drawable.ic_chat_outline, this::chooseLanguage);
        note("Cỡ chữ trong ứng dụng thay đổi theo cài đặt của máy.");
    }

    private String themeLabel() {
        String mode = SettingsPreferences.getString(this, SettingsPreferences.THEME_MODE, "system");
        if ("light".equals(mode)) return "Sáng";
        if ("dark".equals(mode)) return "Tối";
        return "Theo hệ thống";
    }

    private String languageLabel() {
        return "en".equals(SettingsPreferences.getString(this, SettingsPreferences.LANGUAGE, "vi"))
                ? "English" : "Tiếng Việt";
    }

    private void chooseTheme() {
        String[] values = {"system", "light", "dark"};
        String[] labels = {SettingsText.get(this, "Theo hệ thống"),
                SettingsText.get(this, "Sáng"), SettingsText.get(this, "Tối")};
        String current = SettingsPreferences.getString(this, SettingsPreferences.THEME_MODE, "system");
        int selected = java.util.Arrays.asList(values).indexOf(current);
        new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, "Chế độ hiển thị"))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    SettingsPreferences.putString(this, SettingsPreferences.THEME_MODE, values[which]);
                    dialog.dismiss();
                    AppCompatDelegate.setDefaultNightMode(which == 1
                            ? AppCompatDelegate.MODE_NIGHT_NO : which == 2
                            ? AppCompatDelegate.MODE_NIGHT_YES
                            : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                }).show();
    }

    private void chooseLanguage() {
        String[] values = {"vi", "en"};
        String[] labels = {"Tiếng Việt", "English"};
        String current = SettingsPreferences.getString(this, SettingsPreferences.LANGUAGE, "vi");
        int selected = "en".equals(current) ? 1 : 0;
        new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, "Ngôn ngữ ứng dụng"))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    SettingsPreferences.putString(this, SettingsPreferences.LANGUAGE, values[which]);
                    dialog.dismiss();
                    AppCompatDelegate.setApplicationLocales(
                            LocaleListCompat.forLanguageTags(values[which]));
                }).show();
    }

    private void showAbout() {
        String version = "Không rõ";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) { }
        section("Ứng dụng");
        LinearLayout info = group();
        row(info, "Zolo", "Phiên bản " + version,
                R.drawable.ic_profile, this::openSystemAppSettings);
        note("Zolo là ứng dụng của nhóm trong môn Lập trình di động.");
    }

    private void chooseMessageBackupFile() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, "zolo-tin-nhan-"
                + new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                .format(new java.util.Date()) + ".txt");
        exportTextFile.launch(intent);
    }

    private void exportMessages(Uri destination) {
        Toast.makeText(this, "Đang sao lưu tin nhắn…", Toast.LENGTH_SHORT).show();
        ZoloApi.IO.execute(() -> {
            try {
                ChatApi chat = new ChatApi(getString(R.string.zolo_api_url), ZoloApi.get(this));
                List<ChatApi.ConversationDto> conversations = chat.listConversations();
                try (OutputStream stream = getContentResolver().openOutputStream(destination)) {
                    if (stream == null) throw new IOException("Không mở được tệp đã chọn");
                    BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                            stream, StandardCharsets.UTF_8));
                    writer.write("BẢN SAO TIN NHẮN VĂN BẢN ZOLO\n");
                    writer.write("Tin nhắn trong mỗi cuộc trò chuyện được xếp mới đến cũ.\n");
                    for (ChatApi.ConversationDto conversation : conversations) {
                        writer.write("\n=== " + conversation.displayName() + " ===\n");
                        Long before = null;
                        while (true) {
                            List<ChatApi.MessageDto> batch = chat.getMessages(
                                    conversation.id, before, 100);
                            if (batch.isEmpty()) break;
                            for (int index = batch.size() - 1; index >= 0; index--) {
                                ChatApi.MessageDto message = batch.get(index);
                                if (message.deleted || !"TEXT".equals(message.type)) continue;
                                writer.write(safe(message.createdAt) + " | "
                                        + safe(message.senderName) + ": "
                                        + safe(message.content).replace('\n', ' ') + "\n");
                            }
                            before = batch.get(0).id;
                            if (batch.size() < 100) break;
                        }
                    }
                    writer.flush();
                }
                runOnUiThread(() -> Toast.makeText(this,
                        "Đã lưu bản sao tin nhắn", Toast.LENGTH_LONG).show());
            } catch (Exception error) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Sao lưu thất bại: " + error.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private String safe(String value) { return value == null ? "" : value; }

    private void showAccounts() {
        section("Tài khoản trên điện thoại này");
        LinearLayout list = group();
        TextView loading = label("Đang tải tài khoản…", 14, false,
                R.color.zolo_text_secondary);
        loading.setPadding(dp(18), dp(20), dp(18), dp(20));
        list.addView(loading);
        ZoloApi.IO.execute(() -> {
            List<SecureSessionStore.Account> accounts = ZoloApi.get(this).savedAccounts();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                list.removeAllViews();
                SecureSessionStore.Account current = null;
                for (SecureSessionStore.Account account : accounts) {
                    if (account.active) current = account;
                }
                if (current != null) addSavedAccount(list, current);
                if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                    addDemoAccount(list, accounts, "Bảo Trân", "bao.tran", DEMO_TRAN_EMAIL);
                    addDemoAccount(list, accounts, "Hà Linh", "ha.linh", DEMO_LINH_EMAIL);
                }
                for (SecureSessionStore.Account account : accounts) {
                    if (account != current && !"bao.tran".equals(account.username)
                            && !"ha.linh".equals(account.username)) {
                        addSavedAccount(list, account);
                    }
                }
                row(list, "Thêm tài khoản khác", "Đăng nhập một lần để chuyển nhanh về sau",
                        R.drawable.ic_add_person, () -> openAddAccount(null));
            });
        });
        note("Chuyển tài khoản không đăng xuất các tài khoản đã lưu.");
    }

    private void addDemoAccount(LinearLayout list, List<SecureSessionStore.Account> accounts,
                                String name, String username, String email) {
        for (SecureSessionStore.Account account : accounts) {
            if (username.equals(account.username)) {
                if (!account.active) addSavedAccount(list, account);
                return;
            }
        }
        row(list, name, "Tài khoản mẫu · chạm để đăng nhập",
                R.drawable.ic_profile, () -> quickLogin(email));
    }

    private void addSavedAccount(LinearLayout list, SecureSessionStore.Account account) {
        String name = account.displayName.isEmpty()
                ? account.username.isEmpty() ? "Tài khoản " + account.id : account.username
                : account.displayName;
        String subtitle = account.active ? "Đang sử dụng"
                : account.username.isEmpty() ? "Chạm để chuyển"
                : "@" + account.username + " · " + SettingsText.get(this, "Chạm để chuyển");
        row(list, name, subtitle, R.drawable.ic_profile,
                account.active ? null : () -> switchToSavedAccount(account));
    }

    private void switchToSavedAccount(SecureSessionStore.Account account) {
        if (account.active || accountActionInProgress) return;
        accountActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            boolean switched = ZoloApi.get(this).switchAccount(account.id);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                accountActionInProgress = false;
                if (!switched) {
                    Toast.makeText(this, SettingsText.get(this,
                            "Không mở được tài khoản đã lưu"), Toast.LENGTH_LONG).show();
                    return;
                }
                cacheProfile(account.displayName, account.username);
                openSwitchedHome();
            });
        });
    }

    private void quickLogin(String email) {
        if (accountActionInProgress) return;
        int passwordId = getResources().getIdentifier("zolo_demo_password", "string",
                getPackageName());
        if (passwordId == 0) {
            openAddAccount(email);
            return;
        }
        accountActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi api = ZoloApi.get(this);
                ZoloApi.LoginData result = api.login(email, getString(passwordId));
                ZoloApi.SessionData signedIn = result;
                if (result.requiresOtp && result.devOtp != null
                        && result.devOtp.matches("[0-9]{6}")) {
                    signedIn = api.verifyLogin(result.challengeToken, result.devOtp);
                }
                ZoloApi.SessionData completed = signedIn;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    accountActionInProgress = false;
                    if (result.requiresOtp && completed == result) {
                        Intent otp = new Intent(this, OtpActivity.class);
                        otp.putExtra(OtpActivity.EXTRA_TARGET,
                                result.maskedDestination == null ? email : result.maskedDestination);
                        otp.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_LOGIN);
                        otp.putExtra(OtpActivity.EXTRA_CHALLENGE_TOKEN, result.challengeToken);
                        otp.putExtra(OtpActivity.EXTRA_DEV_OTP, result.devOtp);
                        startActivity(otp);
                    } else {
                        if (completed.user != null) cacheProfile(
                                completed.user.displayName, completed.user.username);
                        openSwitchedHome();
                    }
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    accountActionInProgress = false;
                    Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void cacheProfile(String name, String username) {
        getSharedPreferences("zolo_profile", MODE_PRIVATE).edit()
                .putString("name", name == null ? "" : name)
                .putString("username", username == null ? "" : username)
                .remove("bio").apply();
    }

    private void openAddAccount(@Nullable String email) {
        Intent login = new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_ADD_ACCOUNT, true);
        if (email != null) login.putExtra(MainActivity.EXTRA_ACCOUNT_HINT, email);
        startActivity(login);
    }

    private void openSwitchedHome() {
        Intent home = new Intent(this, HomeActivity.class);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(home);
    }

    private void openSystemAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(intent);
    }

    private void openSystemNotificationSettings() {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        startActivity(intent);
    }

    private void open(Class<?> activity) { startActivity(new Intent(this, activity)); }
    private void navigate(String destination) {
        startActivity(new Intent(this, SettingsActivity.class).putExtra(EXTRA_PAGE, destination));
    }

    private void section(String title) {
        TextView heading = label(title, 15, true, R.color.zolo_primary);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(24);
        params.bottomMargin = dp(10);
        heading.setPadding(dp(3), 0, 0, 0);
        content.addView(heading, params);
    }

    private LinearLayout group() {
        MaterialCardView card = card();
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        card.addView(rows);
        content.addView(card);
        return rows;
    }

    private MaterialCardView card() {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(getColor(R.color.zolo_surface));
        card.setRadius(dp(20));
        card.setCardElevation(0);
        card.setStrokeColor(getColor(R.color.zolo_outline));
        card.setStrokeWidth(dp(1));
        return card;
    }

    private TextView row(LinearLayout group, String title, String subtitle,
                         int iconResource, Runnable action) {
        divider(group);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(13), dp(14), dp(13));
        row.setMinimumHeight(dp(74));
        ImageView icon = new ImageView(this);
        icon.setImageResource(iconResource);
        icon.setColorFilter(getColor(R.color.zolo_primary));
        icon.setPadding(dp(11), dp(11), dp(11), dp(11));
        icon.setBackgroundResource(R.drawable.bg_circle_soft);
        row.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams labelsParams = new LinearLayout.LayoutParams(0, -2, 1);
        labelsParams.leftMargin = dp(14);
        labelsParams.rightMargin = dp(6);
        row.addView(labels, labelsParams);
        labels.addView(label(title, 15, true, R.color.zolo_text));
        TextView secondary = label(subtitle, 12, false, R.color.zolo_text_secondary);
        secondary.setPadding(0, dp(3), 0, 0);
        labels.addView(secondary);
        if (action != null) {
            row.addView(chevron());
            row.setBackgroundResource(android.R.drawable.list_selector_background);
            row.setClickable(true);
            row.setFocusable(true);
            row.setOnClickListener(v -> action.run());
        }
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return secondary;
    }

    private void toggle(LinearLayout group, String title, String subtitle,
                        String key, boolean defaultValue) {
        divider(group);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(14), dp(12), dp(14));
        row.setMinimumHeight(dp(72));
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        row.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        labels.addView(label(title, 15, true, R.color.zolo_text));
        TextView detail = label(subtitle, 12, false, R.color.zolo_text_secondary);
        detail.setPadding(0, dp(3), 0, 0);
        labels.addView(detail);
        MaterialSwitch control = new MaterialSwitch(this);
        control.setChecked(SettingsPreferences.get(this, key, defaultValue));
        control.setOnCheckedChangeListener((button, checked) -> {
            SettingsPreferences.put(this, key, checked);
            if (SettingsPreferences.BUBBLE_CHAT.equals(key) && !checked) {
                ChatBubbleManager.dismissAll(this);
            }
        });
        row.addView(control);
        row.setOnClickListener(v -> control.setChecked(!control.isChecked()));
        group.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void divider(LinearLayout group) {
        if (group.getChildCount() == 0) return;
        View line = new View(this);
        line.setBackgroundColor(getColor(R.color.zolo_outline));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.leftMargin = dp(70);
        params.rightMargin = dp(14);
        group.addView(line, params);
    }

    private ImageView chevron() {
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_chevron_right);
        icon.setColorFilter(getColor(R.color.zolo_text_secondary));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(18), dp(18));
        icon.setLayoutParams(params);
        return icon;
    }

    private TextView label(String text, int size, boolean bold, int color) {
        TextView view = new TextView(this);
        view.setText(SettingsText.get(this, text));
        view.setTextSize(size);
        view.setTextColor(getColor(color));
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void note(String value) {
        TextView note = label(value, 13, false, R.color.zolo_text_secondary);
        note.setPadding(dp(4), dp(16), dp(4), 0);
        content.addView(note);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static long bytes(File file) {
        if (file == null || !file.exists()) return 0;
        if (file.isFile()) return file.length();
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) total += bytes(child);
        return total;
    }

    private static void clearChildren(File directory) {
        if (directory == null) return;
        File[] children = directory.listFiles();
        if (children != null) for (File child : children) deleteRecursively(child);
    }

    private static void deleteRecursively(File file) {
        if (file.isDirectory()) clearChildren(file);
        // Only called for descendants of the application's cache directories.
        if (!file.delete()) android.util.Log.w("ZoloSettings", "Could not remove cached file");
    }

    private static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.getDefault(),
                "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format(
                java.util.Locale.getDefault(), "%.1f MB", bytes / 1048576.0);
        return String.format(java.util.Locale.getDefault(), "%.2f GB", bytes / 1073741824.0);
    }
}
