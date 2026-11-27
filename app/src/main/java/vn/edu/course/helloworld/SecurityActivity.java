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
                            ? "☎  Chưa liên kết số điện thoại"
                            : "☎  " + me.phone + "     ✓");
                    binding.emailText.setText(me.email == null
                            ? "✉  Chưa liên kết email" : "✉  " + me.email + "     ✓");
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
            TextView empty = text("Không có thiết bị đăng nhập", 14, false);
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
            row.addView(text(icon + safe(device.deviceName, "Thiết bị Zolo"), 15, true));
            TextView detail = text(device.isCurrent ? "Thiết bị này • đang hoạt động"
                    : "Hoạt động gần nhất: " + formatTime(device.lastActiveAt), 12, false);
            detail.setTextColor(getColor(device.isCurrent
                    ? R.color.zolo_success : R.color.zolo_text_secondary));
            detail.setPadding(dp(29), dp(3), 0, 0);
            row.addView(detail);
            if (!device.isCurrent) {
                hasOther = true;
                MaterialButton revoke = new MaterialButton(this);
                revoke.setText("Đăng xuất thiết bị này");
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
        binding.twoFactorSwitch.setEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                api.updateTwoFactor(enabled);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.twoFactorSwitch.setEnabled(true);
                    Toast.makeText(this, enabled ? "Đã bật xác thực OTP"
                            : "Đã tắt xác thực OTP", Toast.LENGTH_SHORT).show();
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
        EditText current = passwordField("Mật khẩu hiện tại");
        EditText next = passwordField("Mật khẩu mới (ít nhất 6 ký tự)");
        EditText confirm = passwordField("Nhập lại mật khẩu mới");
        fields.addView(current);
        fields.addView(next);
        fields.addView(confirm);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đổi mật khẩu")
                .setMessage("Các thiết bị khác sẽ bị đăng xuất sau khi đổi thành công.")
                .setView(fields)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Đổi mật khẩu", (dialog, which) -> {
                    String oldValue = UiUtils.text(current.getText());
                    String newValue = UiUtils.text(next.getText());
                    if (oldValue.isEmpty() || newValue.length() < 6
                            || !newValue.equals(UiUtils.text(confirm.getText()))) {
                        Toast.makeText(this, "Kiểm tra lại mật khẩu đã nhập", Toast.LENGTH_LONG).show();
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
                            "Đã đổi mật khẩu và đăng xuất thiết bị khác", Toast.LENGTH_LONG).show();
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
        phone.setHint("Số điện thoại mới");
        phone.setInputType(InputType.TYPE_CLASS_PHONE);
        EditText password = passwordField("Mật khẩu hiện tại");
        fields.addView(phone);
        fields.addView(password);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đổi số điện thoại")
                .setMessage("Zolo sẽ gửi OTP đến số mới. Mật khẩu được yêu cầu để xác minh lại.")
                .setView(fields)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Gửi OTP", (dialog, which) -> requestPhoneOtp(
                        UiUtils.text(phone.getText()), UiUtils.text(password.getText())))
                .show();
    }

    private void requestPhoneOtp(String phone, String password) {
        if (phone.length() < 9 || password.isEmpty()) {
            Toast.makeText(this, "Nhập số điện thoại và mật khẩu hiện tại", Toast.LENGTH_LONG).show();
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
        code.setHint("Mã OTP 6 số");
        code.setInputType(InputType.TYPE_CLASS_NUMBER);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Xác minh số điện thoại")
                .setMessage(devOtp == null ? "Nhập OTP đã gửi tới số mới"
                        : "OTP demo trên backend local: " + devOtp)
                .setView(code)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Xác nhận", (dialog, which) -> confirmPhoneChange(
                        phone, password, UiUtils.text(code.getText())))
                .show();
    }

    private void confirmPhoneChange(String phone, String password, String code) {
        if (!code.matches("\\d{6}")) {
            Toast.makeText(this, "OTP phải gồm 6 chữ số", Toast.LENGTH_LONG).show();
            return;
        }
        ZoloApi.IO.execute(() -> {
            try {
                api.confirmPhoneChange(phone, password, code);
                runOnUiThread(() -> {
                    if (isUsable()) Toast.makeText(this,
                            "Đã đổi và xác minh số điện thoại", Toast.LENGTH_LONG).show();
                    loadSecurity();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void confirmRevokeDevice(ZoloApi.DeviceDto device) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đăng xuất " + safe(device.deviceName, "thiết bị") + "?")
                .setMessage("Phiên đăng nhập và refresh token trên thiết bị này sẽ bị thu hồi.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Đăng xuất", (dialog, which) -> revokeDevice(device.id))
                .show();
    }

    private void revokeDevice(long deviceId) {
        ZoloApi.IO.execute(() -> {
            try {
                api.revokeDevice(deviceId);
                runOnUiThread(() -> {
                    if (isUsable()) Toast.makeText(this, "Đã đăng xuất thiết bị", Toast.LENGTH_SHORT).show();
                    loadSecurity();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void confirmRevokeOthers() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đăng xuất mọi thiết bị khác?")
                .setMessage("Thiết bị hiện tại vẫn được giữ đăng nhập.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Đăng xuất", (dialog, which) -> ZoloApi.IO.execute(() -> {
                    try {
                        api.revokeOtherDevices();
                        runOnUiThread(() -> {
                            if (isUsable()) Toast.makeText(this,
                                    "Đã đăng xuất các thiết bị khác", Toast.LENGTH_SHORT).show();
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
            return value == null ? "Không rõ" : value;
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
            Toast.makeText(this, error.getMessage() == null
                    ? getString(R.string.backend_unavailable) : error.getMessage(),
                    Toast.LENGTH_LONG).show();
        });
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
