package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.util.Locale;

import vn.edu.course.helloworld.databinding.ActivityRegisterBinding;

public class RegisterActivity extends AppCompatActivity {

    private ActivityRegisterBinding binding;
    private ZoloApi api;
    private Runnable pendingNetworkAction;
    private final ActivityResultLauncher<String> localNetworkPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action = pendingNetworkAction;
                pendingNetworkAction = null;
                if (granted && action != null) action.run();
                else if (!granted) InAppNotice.makeText(this,
                        getString(R.string.tv1_local_network_required),
                        InAppNotice.LENGTH_LONG).show();
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityRegisterBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);

        binding.backButton.setOnClickListener(view -> finish());
        binding.readPolicyButton.setOnClickListener(view -> startActivity(new Intent(this, PolicyActivity.class)));
        binding.createAccountButton.setOnClickListener(view -> createAccount());
    }

    private void createAccount() {
        String name = UiUtils.text(binding.nameInput.getText());
        String username = UiUtils.text(binding.usernameInput.getText())
                .replace("@", "").replace(" ", "").toLowerCase(Locale.ROOT);
        String account = UiUtils.text(binding.registerAccountInput.getText());
        String password = UiUtils.text(binding.registerPasswordInput.getText());
        String confirmation = UiUtils.text(binding.confirmPasswordInput.getText());

        binding.registerAccountLayout.setError(null);
        binding.usernameLayout.setError(null);
        binding.registerPasswordLayout.setError(null);
        binding.confirmPasswordLayout.setError(null);

        if (name.length() < 2) {
            binding.nameInput.setError(getString(R.string.tv1_name_required));
            binding.nameInput.requestFocus();
            return;
        }
        if (!username.matches("[a-zA-Z0-9._]{3,40}")) {
            binding.usernameLayout.setError(
                    getString(R.string.tv1_username_invalid));
            return;
        }
        if (!AccountValidator.isValid(account)) {
            binding.registerAccountLayout.setError(getString(R.string.tv1_account_invalid));
            return;
        }
        if (password.length() < 6) {
            binding.registerPasswordLayout.setError(getString(R.string.tv1_password_min));
            return;
        }
        if (!password.equals(confirmation)) {
            binding.confirmPasswordLayout.setError(getString(R.string.tv1_password_mismatch));
            return;
        }
        if (!binding.termsCheck.isChecked()) {
            binding.termsCheck.setError(getString(R.string.tv1_terms_required));
            return;
        }

        runWithLocalNetworkPermission(() -> requestOtp(name, username, account, password));
    }

    private void requestOtp(String name, String username, String account, String password) {
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.OtpResult result = api.requestRegistrationOtp(account);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    Intent intent = new Intent(this, OtpActivity.class);
                    intent.putExtra(OtpActivity.EXTRA_TARGET, account);
                    intent.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_REGISTER);
                    intent.putExtra(OtpActivity.EXTRA_NAME, name);
                    intent.putExtra(OtpActivity.EXTRA_USERNAME, username);
                    intent.putExtra(OtpActivity.EXTRA_PASSWORD, password);
                    intent.putExtra(OtpActivity.EXTRA_DEV_OTP, result.devOtp);
                    startActivity(intent);
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    binding.registerAccountLayout.setError(error.getMessage());
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void setBusy(boolean busy) {
        binding.createAccountButton.setEnabled(!busy);
        binding.createAccountButton.setText(busy
                ? getString(R.string.tv1_sending_otp) : getString(R.string.tv1_register_submit));
    }

    private void runWithLocalNetworkPermission(Runnable action) {
        if (UiUtils.requiresLocalNetworkPermission(this, UiUtils.apiUrl(this))
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED) {
            pendingNetworkAction = action;
            localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
            return;
        }
        action.run();
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
