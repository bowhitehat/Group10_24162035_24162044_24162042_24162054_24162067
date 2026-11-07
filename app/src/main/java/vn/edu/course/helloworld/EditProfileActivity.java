package vn.edu.course.helloworld;

import android.app.DatePickerDialog;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Calendar;
import java.util.Locale;

import vn.edu.course.helloworld.databinding.ActivityEditProfileBinding;

public class EditProfileActivity extends AppCompatActivity {

    private ActivityEditProfileBinding binding;
    private SharedPreferences profile;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityEditProfileBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String name = profile.getString("name", "Minh Nguyễn");
        binding.editNameInput.setText(name);
        binding.editUsernameInput.setText(profile.getString("username", "minh.nguyen"));
        binding.editBioInput.setText(profile.getString("bio", "Học, code và kết nối mỗi ngày ✨"));
        binding.editBirthdayInput.setText(profile.getString("birthday", "15/08/2004"));
        binding.editAvatar.setText(ProfileFormatter.initials(name));

        binding.backButton.setOnClickListener(view -> finish());
        binding.saveProfileButton.setOnClickListener(view -> saveProfile());
        binding.editBirthdayInput.setOnClickListener(view -> pickBirthday());
        binding.changeAvatarButton.setOnClickListener(view ->
                Toast.makeText(this, "Bản demo: đã mở bộ chọn ảnh đại diện", Toast.LENGTH_SHORT).show());
    }

    private void saveProfile() {
        String name = UiUtils.text(binding.editNameInput.getText());
        String username = UiUtils.text(binding.editUsernameInput.getText())
                .replace("@", "").replace(" ", "");
        if (name.length() < 2) {
            binding.editNameInput.setError("Tên hiển thị quá ngắn");
            return;
        }
        if (username.length() < 3) {
            binding.editUsernameInput.setError("Tên người dùng cần ít nhất 3 ký tự");
            return;
        }
        profile.edit()
                .putString("name", name)
                .putString("username", username)
                .putString("bio", UiUtils.text(binding.editBioInput.getText()))
                .putString("birthday", UiUtils.text(binding.editBirthdayInput.getText()))
                .apply();
        Toast.makeText(this, "Đã cập nhật hồ sơ", Toast.LENGTH_SHORT).show();
        finish();
    }

    private void pickBirthday() {
        Calendar calendar = Calendar.getInstance();
        DatePickerDialog dialog = new DatePickerDialog(this,
                (view, year, month, day) -> binding.editBirthdayInput.setText(
                        String.format(Locale.getDefault(), "%02d/%02d/%04d", day, month + 1, year)),
                2004, 7, 15);
        dialog.getDatePicker().setMaxDate(System.currentTimeMillis());
        dialog.show();
    }

}
