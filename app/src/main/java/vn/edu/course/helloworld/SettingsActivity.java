package vn.edu.course.helloworld;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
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

import vn.edu.course.helloworld.databinding.ActivitySettingsBinding;
import vn.edu.course.helloworld.databinding.ItemSettingsRowBinding;
import vn.edu.course.helloworld.databinding.ItemSettingsToggleBinding;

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

    @Override protected void onPostCreate(@Nullable Bundle state) {
        super.onPostCreate(state);
        String dialog = Tv1DialogState.get(this).key;
        if ("confirmClearCache".equals(dialog)) confirmClearCache();
        if ("chooseTheme".equals(dialog)) chooseTheme();
        if ("chooseLanguage".equals(dialog)) chooseLanguage();
    }

    private void buildScreen() {
        ActivitySettingsBinding binding = ActivitySettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.settingsRoot);
        binding.settingsBack.setOnClickListener(v -> finish());
        binding.settingsTitle.setText(SettingsText.get(this, title()));
        content = binding.settingsContent;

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
            case "storage": return getString(R.string.tv1_settings_label_8);
            case "notifications": return getString(R.string.tv1_settings_label_12);
            case "messages": return getString(R.string.tv1_settings_label_14);
            case "quick_replies": return getString(R.string.tv1_settings_label_85);
            case "calls": return getString(R.string.tv1_settings_label_16);
            case "contacts": return getString(R.string.tv1_settings_label_18);
            case "appearance": return getString(R.string.tv1_settings_label_20);
            case "accounts": return getString(R.string.tv1_settings_label_25);
            case "about": return getString(R.string.tv1_settings_label_23);
            default: return getString(R.string.tv1_settings_label_0);
        }
    }

    private void showMain() {
        profileCard();
        section(getString(R.string.tv1_settings_label_2));
        LinearLayout account = group();
        row(account, getString(R.string.tv1_settings_label_3), getString(R.string.tv1_settings_label_4),
                R.drawable.ic_shield_outline, () -> open(SecurityActivity.class));
        row(account, getString(R.string.tv1_settings_label_5), getString(R.string.tv1_settings_label_6),
                R.drawable.ic_lock_outline, () -> open(PrivacyActivity.class));
        section(getString(R.string.tv1_settings_label_7));
        LinearLayout app = group();
        row(app, getString(R.string.tv1_settings_label_8), getString(R.string.tv1_settings_label_9),
                R.drawable.ic_delete, () -> navigate("storage"));
        row(app, getString(R.string.tv1_settings_label_10), getString(R.string.tv1_settings_label_11),
                R.drawable.ic_chat_outline, this::chooseMessageBackupFile);
        row(app, getString(R.string.tv1_settings_label_12), getString(R.string.tv1_settings_label_13),
                R.drawable.ic_notifications, () -> navigate("notifications"));
        row(app, getString(R.string.tv1_settings_label_14), getString(R.string.tv1_settings_label_15),
                R.drawable.ic_chat_outline, () -> navigate("messages"));
        row(app, getString(R.string.tv1_settings_label_16), getString(R.string.tv1_settings_label_17),
                R.drawable.ic_call, () -> navigate("calls"));
        row(app, getString(R.string.tv1_settings_label_18), getString(R.string.tv1_settings_label_19),
                R.drawable.ic_contacts, () -> navigate("contacts"));
        row(app, getString(R.string.tv1_settings_label_20), getString(R.string.tv1_settings_label_21),
                R.drawable.ic_palette, () -> navigate("appearance"));
        section(getString(R.string.tv1_settings_label_22));
        LinearLayout info = group();
        row(info, getString(R.string.tv1_settings_label_23), getString(R.string.tv1_settings_label_24),
                R.drawable.ic_profile, () -> navigate("about"));
        row(info, getString(R.string.tv1_settings_label_25), getString(R.string.tv1_settings_label_26),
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
        text.addView(label(getString(R.string.tv1_settings_label_47), 13, false, R.color.zolo_text_secondary));
        TextView name = label(getSharedPreferences("zolo_profile", MODE_PRIVATE)
                .getString("name", getString(R.string.tv1_settings_label_48)), 19, true, R.color.zolo_text);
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
        TextView usage = label(getString(R.string.tv1_settings_label_108), 26, true, R.color.zolo_text);
        content.addView(usage);
        TextView detail = label(getString(R.string.tv1_settings_label_109), 14,
                false, R.color.zolo_text_secondary);
        detail.setPadding(0, dp(5), 0, dp(14));
        content.addView(detail);
        section(getString(R.string.tv1_settings_label_49));
        LinearLayout cache = group();
        TextView cacheSize = row(cache, getString(R.string.tv1_settings_label_50), getString(R.string.tv1_settings_label_51), R.drawable.ic_delete,
                this::confirmClearCache);
        section(getString(R.string.tv1_settings_label_52));
        LinearLayout data = group();
        row(data, getString(R.string.tv1_settings_label_53), getString(R.string.tv1_settings_label_54),
                R.drawable.us_ic_settings, this::openSystemAppSettings);
        row(data, getString(R.string.tv1_settings_label_10), getString(R.string.tv1_settings_label_55),
                R.drawable.ic_chat_outline, this::chooseMessageBackupFile);
        TextView note = label(getString(R.string.tv1_settings_label_56),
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
                cacheSize.setText(getString(R.string.tv1_cache_tap_clear, size(cacheBytes)));
            });
        });
    }

    private void confirmClearCache() {
        Tv1DialogState.show(this, "confirmClearCache", new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, getString(R.string.tv1_settings_label_111)))
                .setMessage(SettingsText.get(this, getString(R.string.tv1_settings_label_112)))
                .setNegativeButton(SettingsText.get(this, getString(R.string.tv1_settings_label_113)), null)
                .setPositiveButton(SettingsText.get(this, getString(R.string.tv1_settings_label_114)), (dialog, which) -> ZoloApi.IO.execute(() -> {
                    clearChildren(getCacheDir());
                    clearChildren(getExternalCacheDir());
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        InAppNotice.makeText(this, SettingsText.get(this, getString(R.string.tv1_settings_label_115)), InAppNotice.LENGTH_SHORT).show();
                        content.removeAllViews();
                        showStorage();
                    });
                })));
    }

    private void showNotifications() {
        section(getString(R.string.tv1_settings_label_57));
        LinearLayout social = group();
        toggle(social, getString(R.string.tv1_settings_label_58), getString(R.string.tv1_settings_label_59),
                SettingsPreferences.FRIEND_REQUESTS, true);
        toggle(social, getString(R.string.tv1_settings_label_60), getString(R.string.tv1_settings_label_61),
                SettingsPreferences.FRIEND_ACCEPTED, true);
        section(getString(R.string.tv1_settings_label_62));
        LinearLayout security = group();
        toggle(security, getString(R.string.tv1_settings_label_63), getString(R.string.tv1_settings_label_64),
                SettingsPreferences.LOGIN_ALERTS, true);
        section(getString(R.string.tv1_settings_label_65));
        LinearLayout display = group();
        toggle(display, getString(R.string.tv1_settings_label_66), getString(R.string.tv1_settings_label_67),
                SettingsPreferences.NOTIFICATION_PREVIEW, true);
        row(display, getString(R.string.tv1_settings_label_68), getString(R.string.tv1_settings_label_69),
                R.drawable.ic_notifications, this::openSystemNotificationSettings);
        note(getString(R.string.tv1_settings_label_36));
    }

    private void showMessages() {
        section(getString(R.string.tv1_settings_label_71));
        LinearLayout bubbles = group();
        toggle(bubbles, getString(R.string.tv1_settings_label_72), getString(R.string.tv1_settings_label_73),
                SettingsPreferences.BUBBLE_CHAT, true);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            row(bubbles, getString(R.string.tv1_settings_label_74), getString(R.string.tv1_settings_label_75),
                    R.drawable.ic_chat_outline, () -> ChatBubbleManager.openSystemSettings(this));
        }
        note(getString(R.string.tv1_settings_label_76));
        section(getString(R.string.tv1_settings_label_70));
        LinearLayout compose = group();
        row(compose, getString(R.string.tv1_settings_label_77), getString(R.string.tv1_settings_label_78),
                R.drawable.ic_chat_outline, () -> navigate("quick_replies"));
        toggle(compose, getString(R.string.tv1_settings_label_79), getString(R.string.tv1_settings_label_80),
                SettingsPreferences.SEND_WITH_ENTER, false);
        section(getString(R.string.tv1_settings_label_5));
        LinearLayout privacy = group();
        row(privacy, getString(R.string.tv1_settings_label_81), getString(R.string.tv1_settings_label_82),
                R.drawable.ic_shield_outline, () -> open(PrivacyActivity.class));
        row(privacy, getString(R.string.tv1_settings_label_83), getString(R.string.tv1_settings_label_84),
                R.drawable.ic_lock_outline, () -> open(BlockedUsersActivity.class));
    }

    private void showQuickReplies() {
        List<SettingsPreferences.QuickReply> replies = SettingsPreferences.quickReplies(this);
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(54));
        com.google.android.material.button.MaterialButton add =
                new com.google.android.material.button.MaterialButton(this);
        add.setText(SettingsText.get(this, getString(R.string.tv1_settings_label_110)));
        add.setOnClickListener(v -> editQuickReply(-1));
        content.addView(add, buttonParams);
        if (replies.isEmpty()) {
            note(getString(R.string.tv1_settings_label_37));
            return;
        }
        section(getString(R.string.tv1_settings_label_86));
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
        shortcut.setHint(SettingsText.get(this, getString(R.string.tv1_settings_label_116)));
        shortcut.setSingleLine(true);
        EditText message = new EditText(this);
        message.setHint(SettingsText.get(this, getString(R.string.tv1_settings_label_117)));
        message.setMinLines(2);
        fields.addView(shortcut);
        fields.addView(message);
        if (index >= 0) {
            shortcut.setText(replies.get(index).shortcut);
            message.setText(replies.get(index).message);
        }
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, index < 0 ? getString(R.string.tv1_settings_label_118) : getString(R.string.tv1_settings_label_119)))
                .setView(fields)
                .setNegativeButton(SettingsText.get(this, getString(R.string.tv1_settings_label_113)), null)
                .setPositiveButton(SettingsText.get(this, getString(R.string.tv1_settings_label_120)), null);
        if (index >= 0) dialog.setNeutralButton(SettingsText.get(this, getString(R.string.tv1_settings_label_121)), (ignored, which) -> {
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
                        shortcut.setError(SettingsText.get(this, getString(R.string.tv1_settings_label_122)));
                        return;
                    }
                    if (value.isEmpty()) {
                        message.setError(SettingsText.get(this, getString(R.string.tv1_settings_label_123)));
                        return;
                    }
                    for (int i = 0; i < replies.size(); i++) {
                        if (i != index && replies.get(i).shortcut.equalsIgnoreCase(key)) {
                            shortcut.setError(SettingsText.get(this, getString(R.string.tv1_settings_label_124)));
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
        section(getString(R.string.tv1_settings_label_87));
        LinearLayout calls = group();
        row(calls, getString(R.string.tv1_settings_label_88), getString(R.string.tv1_settings_label_89),
                R.drawable.ic_call, this::openSystemAppSettings);
        row(calls, getString(R.string.tv1_settings_label_90), getString(R.string.tv1_settings_label_91),
                R.drawable.ic_lock_outline, () -> open(BlockedUsersActivity.class));
        note(getString(R.string.tv1_settings_label_38));
    }

    private void showContacts() {
        section(getString(R.string.tv1_settings_label_92));
        LinearLayout contacts = group();
        row(contacts, getString(R.string.tv1_settings_label_93), getString(R.string.tv1_settings_label_94),
                R.drawable.ic_contacts, () -> {
                    Intent intent = new Intent(this, HomeActivity.class);
                    intent.putExtra("open_contacts", true);
                    startActivity(intent);
                });
        row(contacts, getString(R.string.tv1_settings_label_95), getString(R.string.tv1_settings_label_96),
                R.drawable.ic_search, () -> open(PrivacyActivity.class));
        note(getString(R.string.tv1_settings_label_39));
    }

    private void showAppearance() {
        section(getString(R.string.tv1_settings_label_97));
        LinearLayout display = group();
        row(display, getString(R.string.tv1_settings_label_98), themeLabel(), R.drawable.ic_palette,
                this::chooseTheme);
        row(display, getString(R.string.tv1_settings_label_99), getString(R.string.tv1_settings_label_100),
                R.drawable.ic_palette, () -> startActivity(
                        new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
        section(getString(R.string.tv1_settings_label_101));
        LinearLayout language = group();
        row(language, getString(R.string.tv1_settings_label_102), languageLabel(),
                R.drawable.ic_chat_outline, this::chooseLanguage);
        note(getString(R.string.tv1_settings_label_103));
    }

    private String themeLabel() {
        String mode = SettingsPreferences.getString(this, SettingsPreferences.THEME_MODE, "system");
        if ("light".equals(mode)) return getString(R.string.tv1_settings_label_104);
        if ("dark".equals(mode)) return getString(R.string.tv1_settings_label_105);
        return getString(R.string.tv1_settings_label_106);
    }

    private String languageLabel() {
        return "en".equals(SettingsPreferences.getString(this, SettingsPreferences.LANGUAGE, "vi"))
                ? "English" : "Tiếng Việt";
    }

    private void chooseTheme() {
        String[] values = {"system", "light", "dark"};
        String[] labels = {SettingsText.get(this, getString(R.string.tv1_settings_label_106)),
                SettingsText.get(this, getString(R.string.tv1_settings_label_104)), SettingsText.get(this, getString(R.string.tv1_settings_label_105))};
        String current = SettingsPreferences.getString(this, SettingsPreferences.THEME_MODE, "system");
        int selected = java.util.Arrays.asList(values).indexOf(current);
        Tv1DialogState.show(this, "chooseTheme", new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, getString(R.string.tv1_settings_label_98)))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    SettingsPreferences.putString(this, SettingsPreferences.THEME_MODE, values[which]);
                    dialog.dismiss();
                    AppCompatDelegate.setDefaultNightMode(which == 1
                            ? AppCompatDelegate.MODE_NIGHT_NO : which == 2
                            ? AppCompatDelegate.MODE_NIGHT_YES
                            : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                }));
    }

    private void chooseLanguage() {
        String[] values = {"vi", "en"};
        String[] labels = {"Tiếng Việt", "English"};
        String current = SettingsPreferences.getString(this, SettingsPreferences.LANGUAGE, "vi");
        int selected = "en".equals(current) ? 1 : 0;
        Tv1DialogState.show(this, "chooseLanguage", new MaterialAlertDialogBuilder(this)
                .setTitle(SettingsText.get(this, getString(R.string.tv1_settings_label_102)))
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    SettingsPreferences.putString(this, SettingsPreferences.LANGUAGE, values[which]);
                    dialog.dismiss();
                    AppCompatDelegate.setApplicationLocales(
                            LocaleListCompat.forLanguageTags(values[which]));
                }));
    }

    private void showAbout() {
        String version = getString(R.string.tv1_settings_label_107);
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) { }
        section(getString(R.string.tv1_settings_label_7));
        LinearLayout info = group();
        row(info, "Zolo", getString(R.string.tv1_app_version, version),
                R.drawable.ic_profile, this::openSystemAppSettings);
        note(getString(R.string.tv1_settings_label_40));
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
        InAppNotice.makeText(this, SettingsText.get(this, getString(R.string.tv1_settings_label_41)),
                InAppNotice.LENGTH_SHORT).show();
        ZoloApi.IO.execute(() -> {
            try {
                ChatApi chat = new ChatApi(UiUtils.apiUrl(this), ZoloApi.get(this));
                List<ChatApi.ConversationDto> conversations = chat.listConversations();
                try (OutputStream stream = getContentResolver().openOutputStream(destination)) {
                    if (stream == null) throw new IOException(
                            SettingsText.get(this, getString(R.string.tv1_settings_label_42)));
                    BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(
                            stream, StandardCharsets.UTF_8));
                    writer.write(SettingsText.get(this, getString(R.string.tv1_settings_label_43)) + "\n");
                    writer.write(SettingsText.get(this,
                            getString(R.string.tv1_settings_label_44)) + "\n");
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
                runOnUiThread(() -> InAppNotice.makeText(this,
                        SettingsText.get(this, getString(R.string.tv1_settings_label_45)), InAppNotice.LENGTH_LONG).show());
            } catch (Exception error) {
                runOnUiThread(() -> InAppNotice.makeText(this,
                        SettingsText.get(this, getString(R.string.tv1_settings_label_46)) + error.getMessage(),
                        InAppNotice.LENGTH_LONG).show());
            }
        });
    }

    private String safe(String value) { return value == null ? "" : value; }

    private void showAccounts() {
        section(getString(R.string.tv1_settings_label_27));
        LinearLayout list = group();
        TextView loading = label(getString(R.string.tv1_settings_label_28), 14, false,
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
                row(list, getString(R.string.tv1_settings_label_32), getString(R.string.tv1_settings_label_33),
                        R.drawable.ic_add_person, () -> openAddAccount(null));
            });
        });
        note(getString(R.string.tv1_settings_label_34));
    }

    private void addDemoAccount(LinearLayout list, List<SecureSessionStore.Account> accounts,
                                String name, String username, String email) {
        for (SecureSessionStore.Account account : accounts) {
            if (username.equals(account.username) && account.active) return;
        }
        row(list, name, getString(R.string.tv1_settings_label_31),
                R.drawable.ic_profile, () -> quickLogin(email));
    }

    private void addSavedAccount(LinearLayout list, SecureSessionStore.Account account) {
        String name = account.displayName.isEmpty()
                ? account.username.isEmpty() ? getString(R.string.tv1_account_number, account.id)
                        : account.username
                : account.displayName;
        String subtitle = account.active ? getString(R.string.tv1_settings_label_29)
                : account.username.isEmpty() ? getString(R.string.tv1_settings_label_30)
                : "@" + account.username + " · " + SettingsText.get(this, getString(R.string.tv1_settings_label_30));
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
                    InAppNotice.makeText(this, SettingsText.get(this,
                            getString(R.string.tv1_settings_label_35)), InAppNotice.LENGTH_LONG).show();
                    return;
                }
                cacheProfile(account.displayName, account.username);
                openSwitchedHome();
            });
        });
    }

    private void quickLogin(String email) {
        if (accountActionInProgress) return;
        String demoPassword = getString(R.string.zolo_demo_password);
        if (demoPassword.isEmpty()) {
            openAddAccount(email);
            return;
        }
        accountActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi api = ZoloApi.get(this);
                ZoloApi.LoginData result = api.login(email, demoPassword);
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
                    InAppNotice.makeText(this, UiUtils.userMessage(this, error),
                            InAppNotice.LENGTH_LONG).show();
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
        ItemSettingsRowBinding binding = ItemSettingsRowBinding.inflate(
                getLayoutInflater(), group, false);
        binding.settingIcon.setImageResource(iconResource);
        binding.settingTitle.setText(SettingsText.get(this, title));
        binding.settingSubtitle.setText(SettingsText.get(this, subtitle));
        if (action != null) {
            binding.getRoot().setBackgroundResource(android.R.drawable.list_selector_background);
            binding.getRoot().setClickable(true);
            binding.getRoot().setFocusable(true);
            binding.getRoot().setOnClickListener(v -> action.run());
        } else {
            binding.settingChevron.setVisibility(View.GONE);
        }
        group.addView(binding.getRoot());
        return binding.settingSubtitle;
    }

    private void toggle(LinearLayout group, String title, String subtitle,
                        String key, boolean defaultValue) {
        divider(group);
        ItemSettingsToggleBinding binding = ItemSettingsToggleBinding.inflate(
                getLayoutInflater(), group, false);
        binding.toggleTitle.setText(SettingsText.get(this, title));
        binding.toggleSubtitle.setText(SettingsText.get(this, subtitle));
        MaterialSwitch control = binding.toggleControl;
        control.setContentDescription(SettingsText.get(this, title));
        control.setChecked(SettingsPreferences.get(this, key, defaultValue));
        control.setOnCheckedChangeListener((button, checked) -> {
            SettingsPreferences.put(this, key, checked);
            if (SettingsPreferences.BUBBLE_CHAT.equals(key) && !checked) {
                ChatBubbleManager.dismissAll(this);
            }
        });
        binding.getRoot().setOnClickListener(v -> control.setChecked(!control.isChecked()));
        group.addView(binding.getRoot());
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
