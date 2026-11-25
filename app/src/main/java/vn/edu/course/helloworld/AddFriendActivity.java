package vn.edu.course.helloworld;

import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.text.InputFilter;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
    private ZoloApi.ProfileLinkDto currentProfileLink;
    private String selectedSource = "PHONE";
    private boolean busy;

    private final ActivityResultLauncher<Intent> contactPicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() != RESULT_OK || result.getData() == null
                        || result.getData().getData() == null) return;
                readSelectedContact(result.getData().getData());
            });

    private final ActivityResultLauncher<ScanOptions> qrScanner =
            registerForActivityResult(new ScanContract(), result -> {
                if (result.getContents() == null) {
                    Toast.makeText(this, "Đã đóng trình quét", Toast.LENGTH_SHORT).show();
                    return;
                }
                String invite = SpaceInviteLink.tokenFrom(result.getContents());
                if (invite != null) {
                    startActivity(new Intent(this, UniSpaceActivity.class).putExtra("invite_token", invite));
                    return;
                }
                String username = usernameFromQr(result.getContents());
                String token = profileTokenFromQr(result.getContents());
                if (token != null) {
                    resolveProfileLink(token);
                    return;
                }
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
            boolean qr = checkedId == R.id.qrTabButton;
            boolean phone = checkedId == R.id.phoneTabButton;
            binding.phoneContent.setVisibility(phone ? View.VISIBLE : View.GONE);
            binding.qrContent.setVisibility(qr ? View.VISIBLE : View.GONE);
            binding.usernameContent.setVisibility(
                    checkedId == R.id.usernameTabButton ? View.VISIBLE : View.GONE);
        });

        if (getIntent().getBooleanExtra(EXTRA_PHONE_TAB, false)) {
            binding.addFriendTabs.check(R.id.phoneTabButton);
        }

        binding.openScannerButton.setOnClickListener(view -> launchScanner());
        binding.shareQrButton.setOnClickListener(view -> shareProfile());
        binding.rotateQrButton.setOnClickListener(view -> rotateProfileLink());
        binding.searchPhoneButton.setOnClickListener(view -> searchPhone());
        binding.pickContactButton.setOnClickListener(view -> pickContact());
        binding.searchUsernameButton.setOnClickListener(view -> searchUsername());
        binding.sendFriendRequestButton.setOnClickListener(view -> showRequestDialog());
    }

    private void renderOwnQr() {
        SharedPreferences profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String name = profile.getString("name", "Người dùng Zolo");
        String username = profile.getString("username", "zolo.user");
        binding.profileQrName.setText("QR của " + name);
        binding.profileQrHandle.setText("@" + username);
        binding.shareQrButton.setEnabled(false);
        binding.rotateQrButton.setEnabled(false);
        binding.qrCodeView.setContent("zolo://loading");
        binding.qrCodeView.setContentDescription("Mã QR kết bạn của " + name);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.ProfileLinkDto link = api.profileLink();
                runOnUiThread(() -> bindProfileLink(link));
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (isUsable()) Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                });
            }
        });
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
        if (currentProfileLink == null) {
            Toast.makeText(this, "QR đang được tạo, vui lòng thử lại", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT,
                "Kết bạn với tôi trên Zolo: " + currentProfileLink.url);
        startActivity(Intent.createChooser(share, "Chia sẻ QR Zolo"));
    }

    private void rotateProfileLink() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Tạo QR mới?")
                .setMessage("QR và liên kết cũ sẽ bị thu hồi ngay, không thể dùng để tìm hồ sơ nữa.")
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Thu hồi và tạo mới", (dialog, which) -> {
                    setBusy(true);
                    ZoloApi.IO.execute(() -> {
                        try {
                            ZoloApi.ProfileLinkDto link = api.rotateProfileLink();
                            runOnUiThread(() -> {
                                if (!isUsable()) return;
                                setBusy(false);
                                bindProfileLink(link);
                                Toast.makeText(this, "Đã thu hồi mã cũ", Toast.LENGTH_SHORT).show();
                            });
                        } catch (IOException error) {
                            showApiError(error instanceof ZoloApi.ApiException
                                    ? (ZoloApi.ApiException) error
                                    : new ZoloApi.ApiException(0, "NETWORK", getString(R.string.backend_unavailable)));
                        }
                    });
                }).show();
    }

    private void bindProfileLink(ZoloApi.ProfileLinkDto link) {
        if (!isUsable()) return;
        currentProfileLink = link;
        binding.qrCodeView.setContent(link.url);
        binding.shareQrButton.setEnabled(true);
        binding.rotateQrButton.setEnabled(true);
    }

    private void resolveProfileLink(String token) {
        if (busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto user = api.resolveProfileLink(token);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    selectedUser = user;
                    selectedSource = "QR";
                    showRequestDialog();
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

    private void searchUsername() {
        String username = UiUtils.text(binding.usernameSearchInput.getText())
                .replaceFirst("^@", "").toLowerCase(java.util.Locale.ROOT);
        binding.usernameSearchLayout.setError(null);
        if (!username.matches("[a-z0-9._]{3,40}")) {
            binding.usernameSearchLayout.setError("Username gồm 3–40 ký tự: chữ, số, dấu chấm hoặc gạch dưới");
            return;
        }
        searchUser(username, "USERNAME", true);
    }

    private void pickContact() {
        Intent intent = new Intent(Intent.ACTION_PICK,
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
        contactPicker.launch(intent);
    }

    private void readSelectedContact(Uri uri) {
        String[] projection = {
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
        };
        try (android.database.Cursor cursor = getContentResolver().query(
                uri, projection, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return;
            String name = cursor.getString(0);
            String phone = cursor.getString(1);
            findContactOrInvite(name, phone);
        } catch (Exception error) {
            Toast.makeText(this, "Không đọc được liên hệ đã chọn", Toast.LENGTH_LONG).show();
        }
    }

    private void findContactOrInvite(String contactName, String phone) {
        if (busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.UserDto> results = api.searchUsers(phone, "PHONE");
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    if (results.isEmpty()) showInviteContactDialog(contactName, phone);
                    else {
                        binding.addFriendTabs.check(R.id.phoneTabButton);
                        selectedUser = results.get(0);
                        selectedSource = "CONTACT_SYNC";
                        showPhoneResult(selectedUser);
                    }
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    Toast.makeText(this, R.string.backend_unavailable, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showInviteContactDialog(String name, String phone) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(name + " chưa dùng Zolo")
                .setMessage("Bạn có muốn gửi lời mời cài đặt ứng dụng qua SMS hoặc ứng dụng khác không?")
                .setNegativeButton("Để sau", null)
                .setPositiveButton("Mời tham gia", (dialog, which) -> {
                    Intent sms = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + phone));
                    sms.putExtra("sms_body", "Mời bạn tham gia Zolo để nhắn tin với mình: https://zolo.app/download");
                    try {
                        startActivity(sms);
                    } catch (Exception ignored) {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("text/plain");
                        share.putExtra(Intent.EXTRA_TEXT,
                                "Mời bạn tham gia Zolo: https://zolo.app/download");
                        startActivity(Intent.createChooser(share, "Mời " + name));
                    }
                }).show();
    }

    private void searchUser(String query, String source, boolean confirmImmediately) {
        if (busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.UserDto> results = api.searchUsers(query, source);
                ZoloApi.UserDto match = bestMatch(results, query);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    if (match == null) {
                        if (confirmImmediately) {
                            Toast.makeText(this, "QR".equals(source)
                                            ? "Không tìm thấy tài khoản từ mã QR."
                                            : "Không tìm thấy username này.",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            binding.phoneSearchLayout.setError(
                                    "Không tìm thấy tài khoản dùng số điện thoại này");
                        }
                        return;
                    }
                    selectedUser = match;
                    selectedSource = source;
                    if (confirmImmediately) showRequestDialog();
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
        binding.phoneResultAvatarImage.setImageUrl(user.avatarUrl);
        binding.phoneResultName.setText(name);
        binding.phoneResultHandle.setText("@" + user.username);
        binding.sendFriendRequestButton.setText("Kết bạn");
        binding.sendFriendRequestButton.setEnabled(true);
        binding.phoneResultCard.setOnClickListener(view -> {
            Intent intent = new Intent(this, UserProfileActivity.class);
            intent.putExtra(UserProfileActivity.EXTRA_USER_ID, user.id);
            startActivity(intent);
        });
        binding.phoneResultCard.setVisibility(View.VISIBLE);
    }

    private void showRequestDialog() {
        ZoloApi.UserDto user = selectedUser;
        if (user == null || busy) return;
        EditText messageInput = new EditText(this);
        messageInput.setHint("Lời nhắn (không bắt buộc)");
        messageInput.setMaxLines(3);
        messageInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        messageInput.setPadding(padding, padding / 2, padding, padding / 2);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Kết bạn với " + displayName(user))
                .setMessage("@" + user.username + " • Bạn có thể gửi kèm một lời nhắn.")
                .setView(messageInput)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Gửi lời mời", (dialog, which) ->
                        sendSelectedRequest(UiUtils.text(messageInput.getText())))
                .show();
    }

    private void sendSelectedRequest(String message) {
        ZoloApi.UserDto target = selectedUser;
        if (target == null || busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                api.sendFriendRequest(target.id, selectedSource,
                        message.isEmpty() ? null : message);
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
        binding.searchUsernameButton.setEnabled(!value);
        binding.pickContactButton.setEnabled(!value);
        binding.openScannerButton.setEnabled(!value);
        binding.rotateQrButton.setEnabled(!value && currentProfileLink != null);
        binding.shareQrButton.setEnabled(!value && currentProfileLink != null);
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

    private String profileTokenFromQr(String content) {
        try {
            Uri uri = Uri.parse(content.trim());
            List<String> segments = uri.getPathSegments();
            if ("zolo.app".equalsIgnoreCase(uri.getHost()) && segments.size() >= 2
                    && "p".equalsIgnoreCase(segments.get(0))
                    && segments.get(1).matches("[A-Za-z0-9_-]{43}")) {
                return segments.get(1);
            }
        } catch (Exception ignored) {
            // Không phải link profile có thể thu hồi.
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
