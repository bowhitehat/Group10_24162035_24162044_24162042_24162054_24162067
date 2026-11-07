package vn.edu.course.helloworld;

import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import vn.edu.course.helloworld.databinding.ActivityForgotPasswordBinding;

public class ForgotPasswordActivity extends AppCompatActivity {

    private ActivityForgotPasswordBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityForgotPasswordBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        binding.backButton.setOnClickListener(view -> finish());
        binding.sendOtpButton.setOnClickListener(view -> sendOtp());
    }

    private void sendOtp() {
        String account = UiUtils.text(binding.recoveryAccountInput.getText());
        binding.recoveryAccountLayout.setError(null);
        if (!AccountValidator.isValid(account)) {
            binding.recoveryAccountLayout.setError("Email hoặc số điện thoại chưa hợp lệ");
            return;
        }

        Intent intent = new Intent(this, OtpActivity.class);
        intent.putExtra(OtpActivity.EXTRA_TARGET, account);
        intent.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_RESET);
        startActivity(intent);
    }
}
