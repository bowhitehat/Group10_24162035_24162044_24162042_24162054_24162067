package vn.edu.course.helloworld;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;

import vn.edu.course.helloworld.databinding.ActivityOtpBinding;

public class OtpActivity extends AppCompatActivity {

    public static final String EXTRA_TARGET = "target";
    public static final String EXTRA_FLOW = "flow";
    public static final String EXTRA_NAME = "name";
    public static final String EXTRA_CHALLENGE_TOKEN = "challenge_token";
    public static final String EXTRA_DEV_OTP = "dev_otp";
    public static final String FLOW_LOGIN = "login";
    public static final String FLOW_REGISTER = "register";
    public static final String FLOW_RESET = "reset";
    private static final String LOCAL_DEMO_OTP = "482615";

    private ActivityOtpBinding binding;
    private EditText[] digits;
    private String demoOtp = LOCAL_DEMO_OTP;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int secondsRemaining = 30;

    private final Runnable countdown = new Runnable() {
        @Override
        public void run() {
            if (secondsRemaining > 0) {
                binding.resendButton.setText("Gửi lại mã sau " + secondsRemaining + "s");
                binding.resendButton.setTextColor(getColor(R.color.zolo_text_secondary));
                secondsRemaining--;
                handler.postDelayed(this, 1000);
            } else {
                binding.resendButton.setText("Gửi lại mã OTP");
                binding.resendButton.setTextColor(getColor(R.color.zolo_primary));
            }
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityOtpBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        String backendOtp = getIntent().getStringExtra(EXTRA_DEV_OTP);
        if (backendOtp != null && backendOtp.matches("\\d{6}")) demoOtp = backendOtp;
        binding.useDemoCodeButton.setText("Dùng mã demo " + demoOtp);

        digits = new EditText[]{binding.otp1, binding.otp2, binding.otp3,
                binding.otp4, binding.otp5, binding.otp6};
        setupDigitInputs();

        String target = getIntent().getStringExtra(EXTRA_TARGET);
        binding.otpSubtitle.setText("Mã gồm 6 chữ số đã được gửi tới\n" + maskTarget(target));

        binding.backButton.setOnClickListener(view -> finish());
        binding.verifyButton.setOnClickListener(view -> verifyCode());
        binding.useDemoCodeButton.setOnClickListener(view -> fillDemoCode());
        binding.resendButton.setOnClickListener(view -> resendCode());
        handler.post(countdown);
    }

    private void setupDigitInputs() {
        for (int index = 0; index < digits.length; index++) {
            final int position = index;
            digits[index].addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    binding.otpError.setVisibility(View.GONE);
                    if (s.length() == 1 && position < digits.length - 1) {
                        digits[position + 1].requestFocus();
                    }
                }
                @Override public void afterTextChanged(Editable s) { }
            });
            digits[index].setOnKeyListener((view, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_DEL
                        && event.getAction() == KeyEvent.ACTION_DOWN
                        && digits[position].getText().length() == 0
                        && position > 0) {
                    digits[position - 1].requestFocus();
                    digits[position - 1].setText("");
                    return true;
                }
                return false;
            });
        }
        digits[0].requestFocus();
    }

    private void fillDemoCode() {
        for (int i = 0; i < digits.length; i++) {
            digits[i].setText(String.valueOf(demoOtp.charAt(i)));
        }
        digits[digits.length - 1].requestFocus();
    }

    private String enteredCode() {
        StringBuilder value = new StringBuilder();
        for (EditText digit : digits) value.append(UiUtils.text(digit.getText()));
        return value.toString();
    }

    private void verifyCode() {
        String code = enteredCode();
        if (!code.matches("\\d{6}")) {
            showOtpError("Mã OTP phải gồm đủ 6 chữ số.");
            return;
        }

        String flow = getIntent().getStringExtra(EXTRA_FLOW);
        String challenge = getIntent().getStringExtra(EXTRA_CHALLENGE_TOKEN);
        if (FLOW_LOGIN.equals(flow) && challenge != null) {
            verifyBackendLogin(challenge, code);
            return;
        }
        if (!LOCAL_DEMO_OTP.equals(code)) {
            showOtpError("Mã OTP chưa đúng. Vui lòng thử lại.");
            return;
        }

        if (FLOW_RESET.equals(flow)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Xác minh thành công")
                    .setMessage("Tài khoản đã được xác minh. Bản demo đã sẵn sàng để nối API đặt lại mật khẩu.")
                    .setPositiveButton("Về đăng nhập", (dialog, which) -> openLogin())
                    .show();
            return;
        }
        saveLocalRegistrationProfile();
        openHome();
    }

    private void verifyBackendLogin(String challenge, String code) {
        binding.verifyButton.setEnabled(false);
        binding.verifyButton.setText("Đang xác minh với backend…");
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.SessionData session = ZoloApi.get(this).verifyLogin(challenge, code);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    saveProfile(session.user);
                    openHome();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    restoreVerifyButton();
                    showOtpError(error.getMessage());
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    restoreVerifyButton();
                    showOtpError(getString(R.string.backend_unavailable));
                });
            }
        });
    }

    private void saveProfile(@Nullable ZoloApi.UserDto user) {
        if (user == null) return;
        getSharedPreferences("zolo_profile", MODE_PRIVATE).edit()
                .putString("name", user.displayName)
                .putString("username", user.username)
                .apply();
    }

    private void saveLocalRegistrationProfile() {
        String name = getIntent().getStringExtra(EXTRA_NAME);
        if (name != null && !name.trim().isEmpty()) {
            getSharedPreferences("zolo_profile", MODE_PRIVATE)
                    .edit().putString("name", name.trim()).apply();
        }
    }

    private void resendCode() {
        if (secondsRemaining > 0) return;
        if (getIntent().hasExtra(EXTRA_CHALLENGE_TOKEN)) {
            Toast.makeText(this, "Hãy quay lại đăng nhập để yêu cầu mã OTP mới.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        secondsRemaining = 30;
        handler.removeCallbacks(countdown);
        handler.post(countdown);
        Toast.makeText(this, "Đã gửi lại mã OTP demo", Toast.LENGTH_SHORT).show();
    }

    private void showOtpError(String message) {
        binding.otpError.setText(message);
        binding.otpError.setVisibility(View.VISIBLE);
    }

    private void restoreVerifyButton() {
        binding.verifyButton.setEnabled(true);
        binding.verifyButton.setText("Xác minh & tiếp tục");
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }

    private String maskTarget(@Nullable String target) {
        if (target == null || target.isEmpty()) return "tài khoản của bạn";
        if (target.contains("***")) return target;
        int at = target.indexOf('@');
        if (at > 1) return target.substring(0, Math.min(2, at)) + "***" + target.substring(at);
        String digitsOnly = target.replaceAll("[^0-9]", "");
        if (digitsOnly.length() >= 6) {
            return "*** *** " + digitsOnly.substring(digitsOnly.length() - 4);
        }
        return target;
    }

    private void openLogin() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        finishAffinity();
    }

    private void openHome() {
        Intent intent = new Intent(this, HomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        finishAffinity();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(countdown);
        super.onDestroy();
    }
}
