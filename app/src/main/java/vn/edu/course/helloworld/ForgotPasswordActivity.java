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

import vn.edu.course.helloworld.databinding.ActivityForgotPasswordBinding;

public class ForgotPasswordActivity extends AppCompatActivity {

    private ActivityForgotPasswordBinding binding;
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
        binding = ActivityForgotPasswordBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);

        binding.backButton.setOnClickListener(view -> finish());
        binding.sendOtpButton.setOnClickListener(view -> sendOtp());
    }

    private void sendOtp() {
        String account = UiUtils.text(binding.recoveryAccountInput.getText());
        binding.recoveryAccountLayout.setError(null);
        if (!AccountValidator.isValid(account)) {
            binding.recoveryAccountLayout.setError(getString(R.string.tv1_account_invalid));
            return;
        }

        runWithLocalNetworkPermission(() -> requestResetOtp(account));
    }

    private void requestResetOtp(String account) {
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.OtpResult result = api.requestPasswordReset(account);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    Intent intent = new Intent(this, OtpActivity.class);
                    intent.putExtra(OtpActivity.EXTRA_TARGET, account);
                    intent.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_RESET);
                    intent.putExtra(OtpActivity.EXTRA_DEV_OTP, result.devOtp);
                    startActivity(intent);
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    binding.recoveryAccountLayout.setError(error.getMessage());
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
        binding.sendOtpButton.setEnabled(!busy);
        binding.sendOtpButton.setText(busy ? getString(R.string.tv1_sending_otp) : getString(R.string.tv1_send_verification));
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
