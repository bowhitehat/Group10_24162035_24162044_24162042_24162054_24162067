package vn.edu.course.helloworld;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import vn.edu.course.helloworld.databinding.ActivityRegisterBinding;

public class RegisterActivity extends AppCompatActivity {

    private ActivityRegisterBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityRegisterBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        binding.backButton.setOnClickListener(view -> finish());
        binding.createAccountButton.setOnClickListener(view -> createAccount());
    }

    private void createAccount() {
        String name = UiUtils.text(binding.nameInput.getText());
        String account = UiUtils.text(binding.registerAccountInput.getText());
        String password = UiUtils.text(binding.registerPasswordInput.getText());
        String confirmation = UiUtils.text(binding.confirmPasswordInput.getText());

        binding.registerAccountLayout.setError(null);
        binding.registerPasswordLayout.setError(null);
        binding.confirmPasswordLayout.setError(null);

        if (name.length() < 2) {
            binding.nameInput.setError("Vui lòng nhập họ tên");
            binding.nameInput.requestFocus();
            return;
        }
        if (!AccountValidator.isValid(account)) {
            binding.registerAccountLayout.setError("Email hoặc số điện thoại chưa hợp lệ");
            return;
        }
        if (password.length() < 6) {
            binding.registerPasswordLayout.setError("Mật khẩu cần ít nhất 6 ký tự");
            return;
        }
        if (!password.equals(confirmation)) {
            binding.confirmPasswordLayout.setError("Mật khẩu nhập lại chưa khớp");
            return;
        }
        if (!binding.termsCheck.isChecked()) {
            binding.termsCheck.setError("Bạn cần đồng ý để tiếp tục");
            return;
        }

        Intent intent = new Intent(this, OtpActivity.class);
        intent.putExtra(OtpActivity.EXTRA_TARGET, account);
        intent.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_REGISTER);
        intent.putExtra(OtpActivity.EXTRA_NAME, name);
        startActivity(intent);
    }
}
