package vn.edu.course.helloworld;

import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import vn.edu.course.helloworld.databinding.ActivitySecurityBinding;

public class SecurityActivity extends AppCompatActivity {

    private ActivitySecurityBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySecurityBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        boolean twoFactor = getSharedPreferences("zolo_security", MODE_PRIVATE)
                .getBoolean("two_factor", true);
        binding.twoFactorSwitch.setChecked(twoFactor);

        binding.backButton.setOnClickListener(view -> finish());
        binding.twoFactorSwitch.setOnCheckedChangeListener((button, checked) -> {
            getSharedPreferences("zolo_security", MODE_PRIVATE)
                    .edit().putBoolean("two_factor", checked).apply();
            Toast.makeText(this,
                    checked ? "Đã bật xác thực OTP" : "Đã tắt xác thực OTP",
                    Toast.LENGTH_SHORT).show();
        });
        binding.changePasswordRow.setOnClickListener(view ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Đổi mật khẩu")
                        .setMessage("Để bảo mật, một mã OTP sẽ được gửi trước khi đổi mật khẩu.")
                        .setNegativeButton("Để sau", null)
                        .setPositiveButton("Gửi OTP", (dialog, which) ->
                                Toast.makeText(this, "Đã gửi OTP tới email", Toast.LENGTH_SHORT).show())
                        .show());
        binding.logoutOtherDevicesButton.setOnClickListener(view ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Đăng xuất thiết bị khác?")
                        .setMessage("Chrome trên Windows sẽ phải xác minh OTP khi đăng nhập lại.")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Đăng xuất", (dialog, which) ->
                                Toast.makeText(this, "Đã đăng xuất 1 thiết bị", Toast.LENGTH_SHORT).show())
                        .show());
    }
}
