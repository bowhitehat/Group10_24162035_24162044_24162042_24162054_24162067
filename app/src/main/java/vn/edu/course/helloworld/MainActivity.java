package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.net.Uri;
import android.view.inputmethod.EditorInfo;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;

import vn.edu.course.helloworld.databinding.ActivityMainBinding;

public class MainActivity extends AppCompatActivity {
    public static final String EXTRA_ADD_ACCOUNT = "add_account";
    public static final String EXTRA_ACCOUNT_HINT = "account_hint";

    private ActivityMainBinding binding;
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
        captureProfileLink(getIntent());
        api = ZoloApi.get(this);
        if (api.hasSession() && !getIntent().getBooleanExtra(EXTRA_ADD_ACCOUNT, false)) {
            openHome();
            return;
        }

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
        binding.savedAccountsButton.setOnClickListener(view ->
                startActivity(SettingsActivity.accountsIntent(this)));
        String accountHint = getIntent().getStringExtra(EXTRA_ACCOUNT_HINT);
        if (accountHint != null) binding.accountInput.setText(accountHint);
        ZoloApi.IO.execute(() -> {
            boolean hasSavedAccounts = !api.savedAccounts().isEmpty();
            runOnUiThread(() -> {
                if (isUsable()) binding.savedAccountsButton.setVisibility(
                        hasSavedAccounts ? android.view.View.VISIBLE : android.view.View.GONE);
            });
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (api != null && binding != null && api.hasSession()
                && !getIntent().getBooleanExtra(EXTRA_ADD_ACCOUNT, false)) openHome();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        captureProfileLink(intent);
        if (api != null && api.hasSession()
                && !intent.getBooleanExtra(EXTRA_ADD_ACCOUNT, false)) openHome();
    }

    private void captureProfileLink(Intent intent) {
        Uri data = intent == null ? null : intent.getData();
        if (data == null) return;
        String invite = data.getScheme() == null ? null : SpaceInviteLink.tokenFrom(data.toString());
        if (invite != null) {
            getSharedPreferences("zolo_deep_links", MODE_PRIVATE).edit()
                    .putString("pending_space_invite", invite).apply();
            return;
        }
        if (!"zolo.app".equalsIgnoreCase(data.getHost())) return;
        java.util.List<String> segments = data.getPathSegments();
        if (segments.size() >= 2 && "p".equalsIgnoreCase(segments.get(0))
                && segments.get(1).matches("[A-Za-z0-9_-]{43}")) {
            getSharedPreferences("zolo_deep_links", MODE_PRIVATE).edit()
                    .putString("pending_profile_token", segments.get(1)).apply();
        }
    }

    private void submitLogin() {
        String account = UiUtils.text(binding.accountInput.getText());
        String password = UiUtils.text(binding.passwordInput.getText());
        boolean valid = true;

        binding.accountInputLayout.setError(null);
        binding.passwordInputLayout.setError(null);

        if (!AccountValidator.isValid(account)) {
            binding.accountInputLayout.setError(getString(R.string.tv1_login_account_invalid));
            valid = false;
        }
        if (password.length() < 6) {
            binding.passwordInputLayout.setError(getString(R.string.tv1_password_min));
            valid = false;
        }
        if (!valid) return;

        runWithLocalNetworkPermission(() -> performLogin(account, password));
    }

    private void performLogin(String account, String password) {
        binding.loginButton.setEnabled(false);
        binding.loginButton.setText(getString(R.string.tv1_signing_in));
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.LoginData result = api.login(account, password);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    restoreLoginButton();
                    if (result.requiresOtp) {
                        Intent intent = new Intent(this, OtpActivity.class);
                        intent.putExtra(OtpActivity.EXTRA_TARGET,
                                result.maskedDestination == null ? account : result.maskedDestination);
                        intent.putExtra(OtpActivity.EXTRA_FLOW, OtpActivity.FLOW_LOGIN);
                        intent.putExtra(OtpActivity.EXTRA_CHALLENGE_TOKEN, result.challengeToken);
                        intent.putExtra(OtpActivity.EXTRA_DEV_OTP, result.devOtp);
                        startActivity(intent);
                    } else {
                        saveProfile(result.user);
                        openHome();
                    }
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    restoreLoginButton();
                    binding.passwordInputLayout.setError(error.getMessage());
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    restoreLoginButton();
                    InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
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

    private void restoreLoginButton() {
        binding.loginButton.setEnabled(true);
        binding.loginButton.setText(getString(R.string.login_sign_in));
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }

    private void openHome() {
        Intent intent = new Intent(this, HomeActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(intent);
        finish();
    }
}
