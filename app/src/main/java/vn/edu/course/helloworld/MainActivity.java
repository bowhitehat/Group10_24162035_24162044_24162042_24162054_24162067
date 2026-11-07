package vn.edu.course.helloworld;

import android.content.Intent;
import android.os.Bundle;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import vn.edu.course.helloworld.databinding.ActivityMainBinding;

public class MainActivity extends AppCompatActivity {

    private ActivityMainBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        binding.loginButton.setOnClickListener(view -> submitLogin());
        binding.passwordInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitLogin();
                return true;
            }
            return false;
        });
        binding.registerButton.setOnClickListener(view ->
                startActivity(new Intent(this, RegisterActivity.class)));
        binding.forgotPasswordButton.setOnClickListener(view ->
                startActivity(new Intent(this, ForgotPasswordActivity.class)));
    }

    private void submitLogin() {
        String account = UiUtils.text(binding.accountInput.getText());
        String password = UiUtils.text(binding.passwordInput.getText());
        boolean valid = true;

        binding.accountInputLayout.setError(null);
        binding.passwordInputLayout.setError(null);

        if (!AccountValidator.isValid(account)) {
            binding.accountInputLayout.setError("Nhập email hoặc số điện thoại hợp lệ");
            valid = false;
        }
        if (password.length() < 6) {
            binding.passwordInputLayout.setError("Mật khẩu cần ít nhất 6 ký tự");
            valid = false;
        }
        if (!valid) {
            return;
        }

        Intent intent = new Intent(this, OtpActivity.class);
        intent.putExtra(OtpActivity.EXTRA_TARGET, account);
        intent.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_LOGIN);
        startActivity(intent);
    }

}
