package vn.edu.course.helloworld;

import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import vn.edu.course.helloworld.databinding.ActivityPrivacyBinding;

public class PrivacyActivity extends AppCompatActivity {

    private ActivityPrivacyBinding binding;
    private SharedPreferences preferences;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityPrivacyBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        preferences = getSharedPreferences("zolo_privacy", MODE_PRIVATE);
        setupSwitch(binding.findByPhoneSwitch, "find_phone", true);
        setupSwitch(binding.findByEmailSwitch, "find_email", false);
        setupSwitch(binding.onlineStatusSwitch, "online", true);
        setupSwitch(binding.readReceiptsSwitch, "receipts", true);

        binding.backButton.setOnClickListener(view -> finish());
        binding.blockedUsersRow.setOnClickListener(view ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Tài khoản đã chặn")
                        .setItems(new String[]{"Tài khoản quảng cáo 01", "Người dùng ẩn danh"}, null)
                        .setPositiveButton("Xong", null)
                        .show());
    }

    private void setupSwitch(MaterialSwitch toggle, String key, boolean defaultValue) {
        toggle.setChecked(preferences.getBoolean(key, defaultValue));
        toggle.setOnCheckedChangeListener((button, isChecked) -> {
            preferences.edit().putBoolean(key, isChecked).apply();
            binding.privacySavedLabel.setText("✓ Đã lưu thay đổi");
        });
    }
}
