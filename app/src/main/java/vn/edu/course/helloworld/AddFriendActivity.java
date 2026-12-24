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
    private FriendSearchViewModel uiState;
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
                    InAppNotice.makeText(this, getString(R.string.tv1_scanner_closed), InAppNotice.LENGTH_SHORT).show();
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
                    InAppNotice.makeText(this, getString(R.string.tv1_invalid_qr),
                            InAppNotice.LENGTH_LONG).show();
                    return;
                }
                searchUser(username, "QR", true);
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        uiState = new androidx.lifecycle.ViewModelProvider(this).get(FriendSearchViewModel.class);
        selectedUser = uiState.user;
        selectedSource = uiState.source;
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
            uiState.tab = checkedId;
            boolean qr = checkedId == R.id.qrTabButton;
            boolean phone = checkedId == R.id.phoneTabButton;
            binding.phoneContent.setVisibility(phone ? View.VISIBLE : View.GONE);
            binding.qrContent.setVisibility(qr ? View.VISIBLE : View.GONE);
            binding.usernameContent.setVisibility(
                    checkedId == R.id.usernameTabButton ? View.VISIBLE : View.GONE);
        });

        if (uiState.tab == 0 && getIntent().getBooleanExtra(EXTRA_PHONE_TAB, false)) {
            binding.addFriendTabs.check(R.id.phoneTabButton);
        }

        binding.openScannerButton.setOnClickListener(view -> launchScanner());
        binding.shareQrButton.setOnClickListener(view -> shareProfile());
        binding.rotateQrButton.setOnClickListener(view -> rotateProfileLink());
        binding.searchPhoneButton.setOnClickListener(view -> searchPhone());
        binding.pickContactButton.setOnClickListener(view -> pickContact());
        binding.searchUsernameButton.setOnClickListener(view -> searchUsername());
        binding.sendFriendRequestButton.setOnClickListener(view -> showRequestDialog());
        if (uiState.tab != 0) binding.addFriendTabs.check(uiState.tab);
        if (selectedUser != null) showPhoneResult(selectedUser);
    }

    @Override protected void onPostCreate(@Nullable Bundle state) {
        super.onPostCreate(state);
        String dialog = Tv1DialogState.get(this).key;
        if ("showRequestDialog".equals(dialog)) showRequestDialog();
        if ("rotateProfileLink".equals(dialog)) rotateProfileLink();
    }

    private void renderOwnQr() {
        SharedPreferences profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String name = profile.getString("name", getString(R.string.tv1_zolo_user));
        String username = profile.getString("username", "zolo.user");
        binding.profileQrName.setText(getString(R.string.tv1_qr_of, name));
        binding.profileQrHandle.setText(getString(R.string.tv1_handle, username));
        binding.shareQrButton.setEnabled(false);
        binding.rotateQrButton.setEnabled(false);
        binding.qrCodeView.clearContent();
        binding.qrCodeView.setContentDescription(getString(R.string.tv1_qr_description, name));
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.ProfileLinkDto link = api.profileLink();
                runOnUiThread(() -> bindProfileLink(link));
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (isUsable()) InAppNotice.makeText(this,
                            UiUtils.userMessage(this, error), InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void launchScanner() {
        ScanOptions options = new ScanOptions();
        options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        options.setPrompt(getString(R.string.tv1_scan_prompt));
        options.setBeepEnabled(false);
        options.setOrientationLocked(false);
        qrScanner.launch(options);
    }

    private void shareProfile() {
        if (currentProfileLink == null) {
            InAppNotice.makeText(this, getString(R.string.tv1_qr_pending), InAppNotice.LENGTH_SHORT).show();
            return;
        }
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT,
                getString(R.string.tv1_share_profile_text, currentProfileLink.url));
        startActivity(Intent.createChooser(share, getString(R.string.tv1_share_qr)));
    }

    private void rotateProfileLink() {
        Tv1DialogState.show(this, "rotateProfileLink", new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_renew_question))
                .setMessage(getString(R.string.tv1_renew_warning))
                .setNegativeButton(getString(R.string.tv1_cancel), null)
                .setPositiveButton(getString(R.string.tv1_renew_confirm), (dialog, which) -> {
                    setBusy(true);
                    ZoloApi.IO.execute(() -> {
                        try {
                            ZoloApi.ProfileLinkDto link = api.rotateProfileLink();
                            runOnUiThread(() -> {
                                if (!isUsable()) return;
                                setBusy(false);
                                bindProfileLink(link);
                                InAppNotice.makeText(this, getString(R.string.tv1_renew_done), InAppNotice.LENGTH_SHORT).show();
                            });
                        } catch (IOException error) {
                            showApiError(error instanceof ZoloApi.ApiException
                                    ? (ZoloApi.ApiException) error
                                    : new ZoloApi.ApiException(0, "NETWORK", getString(R.string.backend_unavailable)));
                        }
                    });
                }));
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
                    uiState.user = selectedUser;
                    selectedSource = "QR";
                    uiState.source = selectedSource;
                    showRequestDialog();
                });
            } catch (ZoloApi.ApiException error) {
                showApiError(error);
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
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
                    uiState.user = selectedUser;
        if (digits.length() < 9) {
            binding.phoneSearchLayout.setError(getString(R.string.tv1_phone_min_digits));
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
        boolean email = username.contains("@");
        boolean valid = email
                ? username.length() <= 100 && android.util.Patterns.EMAIL_ADDRESS.matcher(username).matches()
                : username.matches("[a-z0-9._]{3,40}");
        if (!valid) {
            binding.usernameSearchLayout.setError(getString(R.string.tv1_username_rules));
            return;
        }
        searchUser(username, email ? "EMAIL" : "USERNAME", true);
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
            InAppNotice.makeText(this, getString(R.string.tv1_contact_read_failed), InAppNotice.LENGTH_LONG).show();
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
                    uiState.user = selectedUser;
                        selectedSource = "CONTACT_SYNC";
                    uiState.source = selectedSource;
                        showPhoneResult(selectedUser);
                    }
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

    private void showInviteContactDialog(String name, String phone) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_contact_not_on_zolo, name))
                .setMessage(getString(R.string.tv1_invite_contact_note))
                .setNegativeButton(getString(R.string.tv1_later), null)
                .setPositiveButton(getString(R.string.tv1_invite_join), (dialog, which) -> {
                    Intent sms = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + phone));
                    sms.putExtra("sms_body", getString(R.string.tv1_sms_invite));
                    try {
                        startActivity(sms);
                    } catch (Exception ignored) {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("text/plain");
                        share.putExtra(Intent.EXTRA_TEXT,
                                getString(R.string.tv1_share_invite));
                        startActivity(Intent.createChooser(share,
                                getString(R.string.tv1_invite_title, name)));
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
                            InAppNotice.makeText(this, "QR".equals(source)
                                            ? getString(R.string.tv1_qr_not_found)
                                            : getString(R.string.tv1_username_not_found),
                                    InAppNotice.LENGTH_LONG).show();
                        } else {
                            binding.phoneSearchLayout.setError(
                                    getString(R.string.tv1_phone_not_found));
                        }
                        return;
                    }
                    selectedUser = match;
                    uiState.user = selectedUser;
                    selectedSource = source;
                    uiState.source = selectedSource;
                    if (confirmImmediately) showRequestDialog();
                    else showPhoneResult(match);
                });
            } catch (ZoloApi.ApiException error) {
                showApiError(error);
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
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
        uiState.user = user;
        uiState.source = selectedSource;
        String name = displayName(user);
        binding.phoneResultAvatar.setText(ProfileFormatter.initials(name));
        binding.phoneResultAvatarImage.setImageUrl(user.avatarUrl);
        binding.phoneResultName.setText(name);
        binding.phoneResultHandle.setText(getString(R.string.tv1_handle, user.username));
        binding.sendFriendRequestButton.setText(getString(R.string.tv1_add_friend));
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
        if (user.isFriend || user.isSelf) {
            startActivity(UserProfileActivity.newIntent(this, user.id));
            return;
        }
        EditText messageInput = new EditText(this);
        messageInput.setHint(getString(R.string.tv1_message_optional));
        messageInput.setMaxLines(3);
        messageInput.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        messageInput.setPadding(padding, padding / 2, padding, padding / 2);
        Tv1DialogState.show(this, "showRequestDialog", new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_add_with, displayName(user)))
                .setMessage(getString(R.string.tv1_request_note, user.username))
                .setView(messageInput)
                .setNegativeButton(getString(R.string.tv1_cancel), null)
                .setPositiveButton(getString(R.string.tv1_send_request), (dialog, which) ->
                        sendSelectedRequest(UiUtils.text(messageInput.getText())))
                );
    }

    private void sendSelectedRequest(String message) {
        ZoloApi.UserDto target = selectedUser;
        if (target == null || busy) return;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.FriendRequestDto sent = api.sendFriendRequest(target.id, selectedSource,
                        message.isEmpty() ? null : message);
                sent.addressee = target;
                new ChatCacheRepository(this, api.getAccessToken()).saveOutgoingFriendRequest(sent);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    binding.sendFriendRequestButton.setText(getString(R.string.tv1_sent));
                    binding.sendFriendRequestButton.setEnabled(false);
                    InAppNotice.makeText(this,
                            getString(R.string.tv1_request_sent_to, displayName(target)),
                            InAppNotice.LENGTH_SHORT).show();
                });
            } catch (ZoloApi.ApiException error) {
                showApiError(error);
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void showApiError(ZoloApi.ApiException error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            setBusy(false);
            if (error.status == 401 || !api.hasSession()) openLogin();
            else InAppNotice.makeText(this, UiUtils.userMessage(this, error), InAppNotice.LENGTH_LONG).show();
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
