package vn.edu.course.helloworld;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.io.IOException;

import vn.edu.course.helloworld.databinding.ActivityPrivacyBinding;

public class PrivacyActivity extends AppCompatActivity {
    private ActivityPrivacyBinding binding;
    private ZoloApi api;
    private boolean bindingValues;
    private boolean busy;
    private ZoloApi.PrivacyDto lastServerPrivacy;
    private String birthdayAudience = "FRIENDS";
    private String bioAudience = "EVERYONE";
    private String statusAudience = "EVERYONE";
    private String mutualAudience = "EVERYONE";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityPrivacyBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);

        binding.backButton.setOnClickListener(view -> finish());
        MaterialSwitch[] switches = switches();
        for (MaterialSwitch toggle : switches) {
            toggle.setEnabled(false);
            toggle.setOnCheckedChangeListener((button, checked) -> {
                if (!bindingValues && !busy) savePrivacy();
            });
        }
        binding.birthdayAudienceRow.setOnClickListener(view -> chooseAudience(
                getString(R.string.tv1_audience_birthday_question), birthdayAudience,
                value -> birthdayAudience = value));
        binding.bioAudienceRow.setOnClickListener(view -> chooseAudience(
                getString(R.string.tv1_audience_bio_question), bioAudience, value -> bioAudience = value));
        binding.statusAudienceRow.setOnClickListener(view -> chooseAudience(
                getString(R.string.tv1_audience_status_question), statusAudience,
                value -> statusAudience = value));
        binding.mutualAudienceRow.setOnClickListener(view -> chooseAudience(
                getString(R.string.tv1_audience_mutual_question), mutualAudience,
                value -> mutualAudience = value));
        binding.blockedUsersRow.setOnClickListener(view ->
                startActivity(new Intent(this, BlockedUsersActivity.class)));
        loadPrivacy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding != null) loadBlockedCount();
    }

    private void loadPrivacy() {
        busy = true;
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.PrivacyDto value = api.privacy();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    lastServerPrivacy = value;
                    renderPrivacy(value);
                    busy = false;
                    setSwitchesEnabled(true);
                    restoreAudienceDialog();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void savePrivacy() {
        busy = true;
        setSwitchesEnabled(false);
        ZoloApi.PrivacyUpdate update = new ZoloApi.PrivacyUpdate(
                binding.findByPhoneSwitch.isChecked(),
                binding.findByEmailSwitch.isChecked(),
                binding.findByUsernameSwitch.isChecked(),
                binding.findByQrSwitch.isChecked(),
                binding.onlineStatusSwitch.isChecked(),
                binding.readReceiptsSwitch.isChecked(),
                birthdayAudience, bioAudience, statusAudience, mutualAudience);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.PrivacyDto saved = api.updatePrivacy(update);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    lastServerPrivacy = saved;
                    renderPrivacy(saved);
                    busy = false;
                    setSwitchesEnabled(true);
                    binding.privacySavedLabel.setText(R.string.tv1_privacy_saved_server);
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private MaterialSwitch[] switches() {
        return new MaterialSwitch[]{binding.findByPhoneSwitch, binding.findByEmailSwitch,
                binding.findByUsernameSwitch, binding.findByQrSwitch,
                binding.onlineStatusSwitch, binding.readReceiptsSwitch};
    }

    private void renderPrivacy(ZoloApi.PrivacyDto value) {
        bindingValues = true;
        binding.findByPhoneSwitch.setChecked(value.discoverableByPhone);
        binding.findByEmailSwitch.setChecked(value.discoverableByEmail);
        binding.findByUsernameSwitch.setChecked(value.discoverableByUsername);
        binding.findByQrSwitch.setChecked(value.discoverableByQr);
        binding.onlineStatusSwitch.setChecked(value.showOnlineStatus);
        binding.readReceiptsSwitch.setChecked(value.showReadReceipts);
        birthdayAudience = fallback(value.birthDateAudience, "FRIENDS");
        bioAudience = fallback(value.bioAudience, "EVERYONE");
        statusAudience = fallback(value.statusAudience, "EVERYONE");
        mutualAudience = fallback(value.mutualFriendsAudience, "EVERYONE");
        renderAudienceLabels();
        bindingValues = false;
    }

    private void restoreAudienceDialog() {
        String key = Tv1DialogState.get(this).key;
        if (getString(R.string.tv1_audience_birthday_question).equals(key)) binding.birthdayAudienceRow.performClick();
        else if (getString(R.string.tv1_audience_bio_question).equals(key)) binding.bioAudienceRow.performClick();
        else if (getString(R.string.tv1_audience_status_question).equals(key)) binding.statusAudienceRow.performClick();
        else if (getString(R.string.tv1_audience_mutual_question).equals(key)) binding.mutualAudienceRow.performClick();
    }

    private void chooseAudience(String title, String current,
                                java.util.function.Consumer<String> setter) {
        if (busy) return;
        String[] values = {"EVERYONE", "FRIENDS", "NOBODY"};
        String[] labels = {getString(R.string.tv1_audience_everyone),
                getString(R.string.tv1_audience_friends), getString(R.string.tv1_audience_nobody)};
        int selected = java.util.Arrays.asList(values).indexOf(current);
        Tv1DialogState.show(this, title, new MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, Math.max(0, selected), (dialog, which) -> {
                    setter.accept(values[which]);
                    renderAudienceLabels();
                    dialog.dismiss();
                    savePrivacy();
                })
                .setNegativeButton(R.string.tv1_cancel, null)
                );
    }

    private void renderAudienceLabels() {
        binding.birthdayAudienceText.setText(audienceLabel(birthdayAudience));
        binding.bioAudienceText.setText(audienceLabel(bioAudience));
        binding.statusAudienceText.setText(audienceLabel(statusAudience));
        binding.mutualAudienceText.setText(audienceLabel(mutualAudience));
    }

    private String audienceLabel(String audience) {
        if ("NOBODY".equals(audience)) return getString(R.string.tv1_audience_nobody);
        if ("FRIENDS".equals(audience)) return getString(R.string.tv1_audience_friends);
        return getString(R.string.tv1_audience_everyone);
    }

    private String fallback(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    private void loadBlockedCount() {
        ZoloApi.IO.execute(() -> {
            try {
                int count = api.blockedUsers().size();
                runOnUiThread(() -> {
                    if (isUsable()) binding.blockedUsersCountText.setText(
                            getResources().getQuantityString(R.plurals.tv1_blocked_count,
                                    count, count));
                });
            } catch (IOException ignored) {
                runOnUiThread(() -> {
                    if (isUsable()) binding.blockedUsersCountText.setText(R.string.tv1_load_failed);
                });
            }
        });
    }

    private void setSwitchesEnabled(boolean enabled) {
        for (MaterialSwitch toggle : switches()) toggle.setEnabled(enabled);
    }

    private void showError(Exception error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            busy = false;
            if (lastServerPrivacy != null) renderPrivacy(lastServerPrivacy);
            setSwitchesEnabled(lastServerPrivacy != null);
            InAppNotice.makeText(this, UiUtils.userMessage(this, error),
                    InAppNotice.LENGTH_LONG).show();
        });
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
