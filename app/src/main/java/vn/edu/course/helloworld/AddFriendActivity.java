package vn.edu.course.helloworld;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import java.io.IOException;
import java.util.List;

import vn.edu.course.helloworld.databinding.ActivityAddFriendBinding;

public class AddFriendActivity extends AppCompatActivity {

    public static final String EXTRA_PHONE_TAB = "phone_tab";
    private ActivityAddFriendBinding binding;
    private ZoloApi api;
    private ZoloApi.UserDto selectedUser;
    private String selectedSource = "PHONE";
    private boolean busy;

    private final ActivityResultLauncher<ScanOptions> qrScanner =
            registerForActivityResult(new ScanContract(), result -> {
                if (result.getContents() == null) {
                    Toast.makeText(this, "Đã đóng trình quét", Toast.LENGTH_SHORT).show();
                    return;
                }
                String username = usernameFromQr(result.getContents());
                if (username == null) {
                    Toast.makeText(this, "Mã QR này không phải hồ sơ Zolo hợp lệ.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                searchUser(username, "QR", true);
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = ZoloApi.get(this);
        if (!api.hasSession()) {
            openLogin();
            return;
        }

        binding = ActivityAddFriendBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        renderOwnQr();

        binding.backButton.setOnClickListener(view -> finish());
        binding.addFriendTabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            boolean phone = checkedId == R.id.phoneTabButton;
            binding.phoneContent.setVisibility(phone ? View.VISIBLE : View.GONE);
            binding.qrContent.setVisibility(phone ? View.GONE : View.VISIBLE);
        });

        if (getIntent().getBooleanExtra(EXTRA_PHONE_TAB, false)) {
            binding.addFriendTabs.check(R.id.phoneTabButton);
        }

        binding.openScannerButton.setOnClickListener(view -> launchScanner());
        binding.shareQrButton.setOnClickListener(view -> shareProfile());
        binding.searchPhoneButton.setOnClickListener(view -> searchPhone());
        binding.sendFriendRequestButton.setOnClickListener(view -> sendSelectedRequest());
    }

    private void renderOwnQr() {
        SharedPreferences profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String name = profile.getString("name", "Người dùng Zolo");
        String username = profile.getString("username", "zolo.user");
        String url = "https://zolo.app/u/" + username;
        binding.profileQrName.setText("QR của " + name);
        binding.profileQrHandle.setText("@" + username);
        binding.qrCodeView.setContent(url);
        binding.qrCodeView.setContentDescription("Mã QR kết bạn của " + name);
    }

    private void launchScanner() {
        ScanOptions options = new ScanOptions();
        options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        options.setPrompt("Đặt mã QR Zolo vào giữa khung hình");
        options.setBeepEnabled(false);
        options.setOrientationLocked(false);
        qrScanner.launch(options);
    }

    private void shareProfile() {
        String username = getSharedPreferences("zolo_profile", MODE_PRIVATE)
                .getString("username", "zolo.user");
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT,
                "Kết bạn với tôi trên Zolo: https://zolo.app/u/" + username);
        startActivity(Intent.createChooser(share, "Chia sẻ QR Zolo"));
    }

    private void searchPhone() {
        String digits = UiUtils.text(binding.phoneSearchInput.getText())
                .replaceAll("[^0-9]", "");
        binding.phoneSearchLayout.setError(null);
        binding.phoneResultCard.setVisibility(View.GONE);
        selectedUser = null;
        if (digits.length() < 9) {
            binding.phoneSearchLayout.setError("Nhập ít nhất 9 chữ số");
            return;
        }
        String query;
        if (digits.startsWith("0")) query = digits;
        else if (digits.startsWith("84")) query = "+" + digits;
        else query = "+84" + digits;
        searchUser(query, "PHONE", false);
    }

    private void searchUser(String query, String source, boolean confirmImmediately) {
        if (busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.UserDto> results = api.searchUsers(query);
                ZoloApi.UserDto match = bestMatch(results, query);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    if (match == null) {
                        if (confirmImmediately) {
                            Toast.makeText(this, "Không tìm thấy tài khoản từ mã QR.",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            binding.phoneSearchLayout.setError(
                                    "Không tìm thấy tài khoản dùng số điện thoại này");
                        }
                        return;
                    }
                    selectedUser = match;
                    selectedSource = source;
                    if (confirmImmediately) showQrConfirmation(match);
                    else showPhoneResult(match);
                });
            } catch (ZoloApi.ApiException error) {
                showApiError(error);
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    Toast.makeText(this, R.string.backend_unavailable, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private ZoloApi.UserDto bestMatch(List<ZoloApi.UserDto> users, String query) {
        for (ZoloApi.UserDto user : users) {
            if (user.username != null && user.username.equalsIgnoreCase(query)) return user;
        }
        return users.isEmpty() ? null : users.get(0);
    }

    private void showPhoneResult(ZoloApi.UserDto user) {
        String name = displayName(user);
        binding.phoneResultAvatar.setText(ProfileFormatter.initials(name));
        binding.phoneResultName.setText(name);
        binding.phoneResultHandle.setText("@" + user.username);
        binding.sendFriendRequestButton.setText("Kết bạn");
        binding.sendFriendRequestButton.setEnabled(true);
        binding.phoneResultCard.setVisibility(View.VISIBLE);
    }

    private void showQrConfirmation(ZoloApi.UserDto user) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đã tìm thấy tài khoản")
                .setMessage("Mã QR thuộc về " + displayName(user) + " (@" + user.username
                        + "). Bạn muốn gửi lời mời kết bạn?")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Gửi lời mời", (dialog, which) -> sendSelectedRequest())
                .show();
    }

    private void sendSelectedRequest() {
        ZoloApi.UserDto target = selectedUser;
        if (target == null || busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                api.sendFriendRequest(target.id, selectedSource);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    binding.sendFriendRequestButton.setText("Đã gửi");
                    binding.sendFriendRequestButton.setEnabled(false);
                    Toast.makeText(this,
                            "Đã gửi lời mời tới " + displayName(target),
                            Toast.LENGTH_SHORT).show();
                });
            } catch (ZoloApi.ApiException error) {
                showApiError(error);
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    Toast.makeText(this, R.string.backend_unavailable, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showApiError(ZoloApi.ApiException error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            setBusy(false);
            if (error.status == 401 || !api.hasSession()) openLogin();
            else Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
        });
    }

    private void setBusy(boolean value) {
        busy = value;
        binding.searchPhoneButton.setEnabled(!value);
        binding.openScannerButton.setEnabled(!value);
        binding.sendFriendRequestButton.setEnabled(!value && selectedUser != null);
    }

    private String usernameFromQr(String content) {
        try {
            Uri uri = Uri.parse(content.trim());
            List<String> segments = uri.getPathSegments();
            if ("zolo.app".equalsIgnoreCase(uri.getHost())
                    && segments.size() >= 2 && "u".equalsIgnoreCase(segments.get(0))) {
                return segments.get(1);
            }
            if ("zolo".equalsIgnoreCase(uri.getScheme())
                    && "user".equalsIgnoreCase(uri.getHost()) && !segments.isEmpty()) {
                return segments.get(0);
            }
            if (content.matches("[a-zA-Z0-9._]{3,40}")) return content;
        } catch (Exception ignored) {
            // Nội dung không đúng định dạng URI Zolo.
        }
        return null;
    }

    private String displayName(ZoloApi.UserDto user) {
        return user.displayName == null || user.displayName.trim().isEmpty()
                ? user.username : user.displayName;
    }

    private void openLogin() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finishAffinity();
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
