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
    public static final String EXTRA_USERNAME = "username";
    public static final String EXTRA_PASSWORD = "password";
    public static final String EXTRA_CHALLENGE_TOKEN = "challenge_token";
    public static final String EXTRA_DEV_OTP = "dev_otp";
    public static final String FLOW_LOGIN = "login";
    public static final String FLOW_REGISTER = "register";
    public static final String FLOW_RESET = "reset";
    private ActivityOtpBinding binding;
    private EditText[] digits;
    private String demoOtp;
    private OtpUiViewModel uiState;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int secondsRemaining = 60;

    private final Runnable countdown = new Runnable() {
        @Override
        public void run() {
            secondsRemaining = uiState.remaining();
            if (secondsRemaining > 0) {
                binding.resendButton.setText(getString(R.string.tv1_otp_resend_in,
                        secondsRemaining));
                binding.resendButton.setTextColor(getColor(R.color.zolo_text_secondary));
                secondsRemaining--;
                handler.postDelayed(this, 1000);
            } else {
                binding.resendButton.setText(getString(R.string.tv1_otp_resend));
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

        uiState = new androidx.lifecycle.ViewModelProvider(this).get(OtpUiViewModel.class);
        String backendOtp = getIntent().getStringExtra(EXTRA_DEV_OTP);
        if (backendOtp != null && backendOtp.matches("\\d{6}")) demoOtp = backendOtp;
        if (uiState.initialized) demoOtp = uiState.demoOtp;
        else { uiState.demoOtp = demoOtp; uiState.initialized = true; }
        secondsRemaining = uiState.remaining();
        updateDemoCodeButton();

        String flow = getIntent().getStringExtra(EXTRA_FLOW);
        if (FLOW_RESET.equals(flow)) {
            binding.otpTitle.setText(getString(R.string.tv1_otp_reset_title));
            binding.resetPasswordFields.setVisibility(View.VISIBLE);
            binding.verifyButton.setText(getString(R.string.tv1_otp_set_password));
        } else if (FLOW_REGISTER.equals(flow)) {
            binding.otpTitle.setText(getString(R.string.tv1_otp_register_title));
        }

        digits = new EditText[]{binding.otp1, binding.otp2, binding.otp3,
                binding.otp4, binding.otp5, binding.otp6};
        setupDigitInputs();

        String target = getIntent().getStringExtra(EXTRA_TARGET);
        binding.otpSubtitle.setText(getString(R.string.tv1_otp_sent_to, maskTarget(target)));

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
        if (demoOtp == null || !demoOtp.matches("\\d{6}")) return;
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
            showOtpError(getString(R.string.tv1_otp_six_required));
            return;
        }

        String flow = getIntent().getStringExtra(EXTRA_FLOW);
        String challenge = getIntent().getStringExtra(EXTRA_CHALLENGE_TOKEN);
        if (FLOW_LOGIN.equals(flow) && challenge != null) {
            verifyBackendLogin(challenge, code);
            return;
        }
        String account = getIntent().getStringExtra(EXTRA_TARGET);
        if (FLOW_REGISTER.equals(flow) && account != null) {
            verifyBackendRegistration(account, code);
            return;
        }
        if (FLOW_RESET.equals(flow) && account != null) {
            verifyBackendPasswordReset(account, code);
            return;
        }
        showOtpError(getString(R.string.tv1_otp_session_invalid));
    }

    private void verifyBackendRegistration(String account, String code) {
        String username = getIntent().getStringExtra(EXTRA_USERNAME);
        String name = getIntent().getStringExtra(EXTRA_NAME);
        String password = getIntent().getStringExtra(EXTRA_PASSWORD);
        if (username == null || name == null || password == null) {
            showOtpError(getString(R.string.tv1_otp_registration_missing));
            return;
        }
        setVerifyBusy(getString(R.string.tv1_otp_creating_account));
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi api = ZoloApi.get(this);
                ZoloApi.VerificationResult verified = api.verifyRegistrationOtp(account, code);
                ZoloApi.SessionData session = api.register(
                        verified.verificationToken, username, name, password);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    saveProfile(session.user);
                    openHome();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> showBackendOtpError(error.getMessage()));
            } catch (IOException error) {
                runOnUiThread(() -> showBackendOtpError(getString(R.string.backend_unavailable)));
            }
        });
    }

    private void verifyBackendPasswordReset(String account, String code) {
        String password = UiUtils.text(binding.newPasswordInput.getText());
        String confirmation = UiUtils.text(binding.confirmNewPasswordInput.getText());
        binding.newPasswordLayout.setError(null);
        binding.confirmNewPasswordLayout.setError(null);
        if (password.length() < 6) {
            binding.newPasswordLayout.setError(getString(R.string.tv1_password_min));
            return;
        }
        if (!password.equals(confirmation)) {
            binding.confirmNewPasswordLayout.setError(getString(R.string.tv1_password_mismatch));
            return;
        }
        setVerifyBusy(getString(R.string.tv1_otp_changing_password));
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.get(this).resetPassword(account, code, password);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(getString(R.string.tv1_otp_password_success))
                            .setMessage(getString(R.string.tv1_otp_password_success_note))
                            .setCancelable(false)
                            .setPositiveButton(getString(R.string.tv1_otp_back_to_login), (dialog, which) -> openLogin())
                            .show();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> showBackendOtpError(error.getMessage()));
            } catch (IOException error) {
                runOnUiThread(() -> showBackendOtpError(getString(R.string.backend_unavailable)));
            }
        });
    }

    private void verifyBackendLogin(String challenge, String code) {
        setVerifyBusy(getString(R.string.tv1_otp_verifying));
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.SessionData session = ZoloApi.get(this).verifyLogin(challenge, code);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    saveProfile(session.user);
                    openHome();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> showBackendOtpError(error.getMessage()));
            } catch (IOException error) {
                runOnUiThread(() -> showBackendOtpError(getString(R.string.backend_unavailable)));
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

    private void resendCode() {
        if (secondsRemaining > 0) return;
        String flow = getIntent().getStringExtra(EXTRA_FLOW);
        if (FLOW_LOGIN.equals(flow) && getIntent().hasExtra(EXTRA_CHALLENGE_TOKEN)) {
            resendBackendLoginCode(getIntent().getStringExtra(EXTRA_CHALLENGE_TOKEN));
            return;
        }
        String account = getIntent().getStringExtra(EXTRA_TARGET);
        if ((FLOW_REGISTER.equals(flow) || FLOW_RESET.equals(flow)) && account != null) {
            resendBackendAccountCode(flow, account);
        }
    }

    private void resendBackendLoginCode(String challenge) {
        binding.resendButton.setEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.OtpResult result = ZoloApi.get(this).resendLoginOtp(challenge);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    demoOtp = result.devOtp != null && result.devOtp.matches("\\d{6}")
                            ? result.devOtp : null;
                    uiState.demoOtp = demoOtp;
                    updateDemoCodeButton();
                    uiState.resetCooldown();
                    secondsRemaining = 60;
                    handler.removeCallbacks(countdown);
                    handler.post(countdown);
                    binding.resendButton.setEnabled(true);
                    InAppNotice.makeText(this, getString(R.string.tv1_otp_resent), InAppNotice.LENGTH_SHORT).show();
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.resendButton.setEnabled(true);
                    InAppNotice.makeText(this, error.getMessage(), InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void resendBackendAccountCode(String flow, String account) {
        binding.resendButton.setEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi api = ZoloApi.get(this);
                ZoloApi.OtpResult result = FLOW_REGISTER.equals(flow)
                        ? api.requestRegistrationOtp(account)
                        : api.requestPasswordReset(account);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    demoOtp = result.devOtp != null && result.devOtp.matches("\\d{6}")
                            ? result.devOtp : null;
                    uiState.demoOtp = demoOtp;
                    updateDemoCodeButton();
                    uiState.resetCooldown();
                    secondsRemaining = 60;
                    handler.removeCallbacks(countdown);
                    handler.post(countdown);
                    binding.resendButton.setEnabled(true);
                    InAppNotice.makeText(this, getString(R.string.tv1_otp_resent), InAppNotice.LENGTH_SHORT).show();
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.resendButton.setEnabled(true);
                    InAppNotice.makeText(this, error.getMessage(), InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showOtpError(String message) {
        binding.otpError.setText(message);
        binding.otpError.setVisibility(View.VISIBLE);
    }

    private void restoreVerifyButton() {
        binding.verifyButton.setEnabled(true);
        binding.verifyButton.setText(FLOW_RESET.equals(
                getIntent().getStringExtra(EXTRA_FLOW))
                ? getString(R.string.tv1_otp_set_password) : getString(R.string.tv1_otp_verify_continue));
    }

    private void setVerifyBusy(String label) {
        binding.verifyButton.setEnabled(false);
        binding.verifyButton.setText(label);
    }

    private void showBackendOtpError(String message) {
        if (!isUsable()) return;
        restoreVerifyButton();
        showOtpError(message);
    }

    private void updateDemoCodeButton() {
        if (demoOtp == null || !demoOtp.matches("\\d{6}")) {
            binding.useDemoCodeButton.setVisibility(View.GONE);
            return;
        }
        binding.useDemoCodeButton.setText(getString(R.string.tv1_otp_demo_code, demoOtp));
        binding.useDemoCodeButton.setVisibility(View.VISIBLE);
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }

    private String maskTarget(@Nullable String target) {
        if (target == null || target.isEmpty()) return getString(R.string.tv1_otp_your_account);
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
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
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
