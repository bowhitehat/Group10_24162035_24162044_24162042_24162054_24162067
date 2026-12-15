package vn.edu.course.helloworld;

import android.graphics.Typeface;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

import vn.edu.course.helloworld.databinding.ActivitySecurityBinding;

public class SecurityActivity extends AppCompatActivity {
    private ActivitySecurityBinding binding;
    private ZoloApi api;
    private boolean bindingValues;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySecurityBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);

        binding.historyPinSecurityButton.setOnClickListener(v ->
                startActivity(new Intent(this, HistoryPinActivity.class)));
        binding.backButton.setOnClickListener(view -> finish());
        binding.personalInfoCard.setOnClickListener(view ->
                startActivity(new Intent(this, EditProfileActivity.class)));
        binding.myQrRow.setOnClickListener(view ->
                startActivity(new Intent(this, AddFriendActivity.class)));
        binding.changePasswordRow.setOnClickListener(view -> showChangePasswordDialog());
        binding.changePhoneRow.setOnClickListener(view -> showChangePhoneDialog());
        binding.logoutOtherDevicesButton.setOnClickListener(view -> confirmRevokeOthers());
        binding.twoFactorSwitch.setEnabled(false);
        binding.twoFactorSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!bindingValues) updateTwoFactor(checked);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding != null) loadSecurity();
    }

    private void loadSecurity() {
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto me = api.me();
                ZoloApi.PrivacyDto privacy = api.privacy();
                List<ZoloApi.DeviceDto> devices = api.devices();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.phoneText.setText(me.phone == null
                            ? getString(R.string.tv1_security_phone_unlinked)
                            : "☎  " + me.phone + "     ✓");
                    binding.emailText.setText(me.email == null
                            ? getString(R.string.tv1_security_email_unlinked) : "✉  " + me.email + "     ✓");
                    binding.personalInfoName.setText(me.displayName);
                    bindingValues = true;
                    binding.twoFactorSwitch.setChecked(privacy.twoFactorEnabled);
                    bindingValues = false;
                    binding.twoFactorSwitch.setEnabled(true);
                    renderDevices(devices);
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void renderDevices(List<ZoloApi.DeviceDto> devices) {
        binding.devicesContainer.removeAllViews();
        if (devices.isEmpty()) {
            TextView empty = text(getString(R.string.tv1_security_no_devices), 14, false);
            empty.setTextColor(getColor(R.color.zolo_text_secondary));
            binding.devicesContainer.addView(empty);
            return;
        }
        boolean hasOther = false;
        for (int index = 0; index < devices.size(); index++) {
            ZoloApi.DeviceDto device = devices.get(index);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            String icon = "ANDROID".equals(device.platform) || "IOS".equals(device.platform)
                    ? "📱  " : "💻  ";
            row.addView(text(icon + safe(device.deviceName,
                    getString(R.string.tv1_security_device_default)), 15, true));
            TextView detail = text(device.isCurrent
                    ? getString(R.string.tv1_security_this_device_active)
                    : getString(R.string.tv1_security_last_active,
                            formatTime(device.lastActiveAt)), 12, false);
            detail.setTextColor(getColor(device.isCurrent
                    ? R.color.zolo_success : R.color.zolo_text_secondary));
            detail.setPadding(dp(29), dp(3), 0, 0);
            row.addView(detail);
            if (!device.isCurrent) {
                hasOther = true;
                MaterialButton revoke = new MaterialButton(this);
                revoke.setText(R.string.tv1_security_revoke_this);
                revoke.setTextColor(getColor(R.color.zolo_coral));
                revoke.setOnClickListener(view -> confirmRevokeDevice(device));
                row.addView(revoke, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
            }
            binding.devicesContainer.addView(row);
            if (index < devices.size() - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(getColor(R.color.zolo_outline));
                binding.devicesContainer.addView(divider, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
        }
        binding.logoutOtherDevicesButton.setEnabled(hasOther);
    }

    private void updateTwoFactor(boolean enabled) {
        if (enabled) {
            saveTwoFactor(true, null);
            return;
        }
        // Keep the displayed state until the server confirms the password and change.
        bindingValues = true;
        binding.twoFactorSwitch.setChecked(true);
        bindingValues = false;
        LinearLayout fields = dialogFields();
        EditText password = passwordField(getString(R.string.tv1_security_current_password));
        fields.addView(password);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_security_disable_otp_title)
                .setMessage(R.string.tv1_security_disable_otp_note)
                .setView(fields)
                .setNegativeButton(R.string.tv1_cancel, null)
                .setPositiveButton(R.string.tv1_security_confirm, (dialog, which) -> {
                    String value = password.getText().toString();
                    password.setText("");
                    if (value.isEmpty()) {
                        Toast.makeText(this, R.string.tv1_security_password_required, Toast.LENGTH_LONG).show();
                        return;
                    }
                    saveTwoFactor(false, value);
                })
                .show();
    }

    private void saveTwoFactor(boolean enabled, @Nullable String currentPassword) {
        binding.twoFactorSwitch.setEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                api.updateTwoFactor(enabled, currentPassword);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    bindingValues = true;
                    binding.twoFactorSwitch.setChecked(enabled);
                    bindingValues = false;
                    binding.twoFactorSwitch.setEnabled(true);
                    Toast.makeText(this, enabled ? R.string.tv1_security_otp_enabled
                            : R.string.tv1_security_otp_disabled, Toast.LENGTH_SHORT).show();
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    bindingValues = true;
                    binding.twoFactorSwitch.setChecked(!enabled);
                    bindingValues = false;
                    binding.twoFactorSwitch.setEnabled(true);
                });
                showError(error);
            }
        });
    }

    private void showChangePasswordDialog() {
        LinearLayout fields = dialogFields();
        EditText current = passwordField(getString(R.string.tv1_security_current_password));
        EditText next = passwordField(getString(R.string.tv1_security_new_password));
        EditText confirm = passwordField(getString(R.string.tv1_security_confirm_password));
        fields.addView(current);
        fields.addView(next);
        fields.addView(confirm);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_security_change_password)
                .setMessage(R.string.tv1_security_other_devices_revoke_note)
                .setView(fields)
                .setNegativeButton(R.string.tv1_cancel, null)
                .setPositiveButton(R.string.tv1_security_change_password, (dialog, which) -> {
                    String oldValue = UiUtils.text(current.getText());
                    String newValue = UiUtils.text(next.getText());
                    if (oldValue.isEmpty() || newValue.length() < 6
                            || !newValue.equals(UiUtils.text(confirm.getText()))) {
                        Toast.makeText(this, R.string.tv1_security_invalid_password, Toast.LENGTH_LONG).show();
                        return;
                    }
                    changePassword(oldValue, newValue);
                })
                .show();
    }

    private void changePassword(String current, String next) {
        ZoloApi.IO.execute(() -> {
            try {
                api.changePassword(current, next);
                runOnUiThread(() -> {
                    if (isUsable()) Toast.makeText(this,
                            R.string.tv1_security_password_changed, Toast.LENGTH_LONG).show();
                    loadSecurity();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void showChangePhoneDialog() {
        LinearLayout fields = dialogFields();
        EditText phone = new EditText(this);
        phone.setHint(R.string.tv1_security_new_phone);
        phone.setInputType(InputType.TYPE_CLASS_PHONE);
        EditText password = passwordField(getString(R.string.tv1_security_current_password));
        fields.addView(phone);
        fields.addView(password);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_security_change_phone)
                .setMessage(R.string.tv1_security_phone_change_note)
                .setView(fields)
                .setNegativeButton(R.string.tv1_cancel, null)
                .setPositiveButton(R.string.tv1_security_send_otp, (dialog, which) -> requestPhoneOtp(
                        UiUtils.text(phone.getText()), UiUtils.text(password.getText())))
                .show();
    }

    private void requestPhoneOtp(String phone, String password) {
        if (phone.length() < 9 || password.isEmpty()) {
            Toast.makeText(this, R.string.tv1_security_phone_password_required,
                    Toast.LENGTH_LONG).show();
            return;
        }
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.OtpResult result = api.requestPhoneChange(phone, password);
                runOnUiThread(() -> {
                    if (isUsable()) showPhoneOtpDialog(phone, password, result.devOtp);
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void showPhoneOtpDialog(String phone, String password, @Nullable String devOtp) {
        EditText code = new EditText(this);
        code.setHint(R.string.tv1_security_otp_hint);
        code.setInputType(InputType.TYPE_CLASS_NUMBER);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_security_verify_phone)
                .setMessage(devOtp == null ? getString(R.string.tv1_security_otp_sent)
                        : getString(R.string.tv1_security_dev_otp, devOtp))
                .setView(code)
                .setNegativeButton(R.string.tv1_cancel, null)
                .setPositiveButton(R.string.tv1_security_confirm, (dialog, which) -> confirmPhoneChange(
                        phone, password, UiUtils.text(code.getText())))
                .show();
    }

    private void confirmPhoneChange(String phone, String password, String code) {
        if (!code.matches("\\d{6}")) {
            Toast.makeText(this, R.string.tv1_security_otp_six_digits, Toast.LENGTH_LONG).show();
            return;
        }
        ZoloApi.IO.execute(() -> {
            try {
                api.confirmPhoneChange(phone, password, code);
                runOnUiThread(() -> {
                    if (isUsable()) Toast.makeText(this,
                            R.string.tv1_security_phone_changed, Toast.LENGTH_LONG).show();
                    loadSecurity();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void confirmRevokeDevice(ZoloApi.DeviceDto device) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_security_revoke_device_question,
                        safe(device.deviceName, getString(R.string.tv1_security_device_generic))))
                .setMessage(R.string.tv1_security_revoke_note)
                .setNegativeButton(R.string.tv1_cancel, null)
                .setPositiveButton(R.string.tv1_security_sign_out, (dialog, which) -> revokeDevice(device.id))
                .show();
    }

    private void revokeDevice(long deviceId) {
        ZoloApi.IO.execute(() -> {
            try {
                api.revokeDevice(deviceId);
                runOnUiThread(() -> {
                    if (isUsable()) Toast.makeText(this, R.string.tv1_security_device_revoked,
                            Toast.LENGTH_SHORT).show();
                    loadSecurity();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void confirmRevokeOthers() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_security_revoke_others_question)
                .setMessage(R.string.tv1_security_current_kept)
                .setNegativeButton(R.string.tv1_cancel, null)
                .setPositiveButton(R.string.tv1_security_sign_out, (dialog, which) -> ZoloApi.IO.execute(() -> {
                    try {
                        api.revokeOtherDevices();
                        runOnUiThread(() -> {
                            if (isUsable()) Toast.makeText(this,
                                    R.string.tv1_security_others_revoked, Toast.LENGTH_SHORT).show();
                            loadSecurity();
                        });
                    } catch (IOException error) {
                        showError(error);
                    }
                })).show();
    }

    private LinearLayout dialogFields() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(22), dp(6), dp(22), 0);
        return layout;
    }

    private EditText passwordField(String hint) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return field;
    }

    private TextView text(String value, int size, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(getColor(R.color.zolo_text));
        view.setTextSize(size);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private String formatTime(String value) {
        try {
            return DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
                    .withZone(ZoneId.systemDefault()).format(Instant.parse(value));
        } catch (Exception ignored) {
            return value == null ? getString(R.string.tv1_security_unknown) : value;
        }
    }

    private String safe(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void showError(Exception error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            String message = error.getMessage() == null ? getString(R.string.backend_unavailable) : error.getMessage();
            if (error instanceof ZoloApi.ApiException) {
                String code = ((ZoloApi.ApiException) error).code;
                if ("REAUTH_REQUIRED".equals(code)) message = getString(R.string.tv1_security_password_required);
                if ("INVALID_PASSWORD".equals(code)) message = getString(R.string.tv1_security_wrong_password);
                if ("RATE_LIMITED".equals(code)) message = getString(R.string.tv1_security_try_later);
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        });
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
