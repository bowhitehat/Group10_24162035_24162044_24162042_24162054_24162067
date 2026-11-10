package vn.edu.course.helloworld;

import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import vn.edu.course.helloworld.databinding.ActivityHomeBinding;

public class HomeActivity extends AppCompatActivity {

    private static final String FRIENDS_PREFERENCES = "zolo_friends";
    private static final String KEY_HA_LINH_REQUEST = "ha_linh_request";
    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_ACCEPTED = "accepted";
    private static final String STATUS_DECLINED = "declined";

    private ActivityHomeBinding binding;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityHomeBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        binding.bottomNavigation.setOnItemSelectedListener(item -> {
            if (item.getItemId() == R.id.nav_collaboration) {
                startActivity(new Intent(this, CollaborationActivity.class));
                return false;
            }
            showSection(item.getItemId());
            return true;
        });
        binding.bottomNavigation.setSelectedItemId(R.id.nav_contacts);

        binding.openUniSpaceButton.setOnClickListener(view ->
                startActivity(new Intent(this, UniSpaceActivity.class)));
        binding.headerQrButton.setOnClickListener(view -> openAddFriend(false));
        binding.quickQrButton.setOnClickListener(view -> openAddFriend(false));
        binding.quickPhoneButton.setOnClickListener(view -> openAddFriend(true));
        binding.quickInviteButton.setOnClickListener(view -> shareInvite());

        binding.notificationButton.setOnClickListener(view ->
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Thông báo")
                        .setMessage("Hà Linh đã gửi lời mời kết bạn.\nĐăng nhập mới đã được xác minh bằng OTP.")
                        .setPositiveButton("Đã xem", null)
                        .show());

        binding.acceptRequestButton.setOnClickListener(view -> {
            saveHaLinhRequestStatus(STATUS_ACCEPTED);
            renderFriendState();
            Toast.makeText(this, "Bạn và Hà Linh đã là bạn bè", Toast.LENGTH_SHORT).show();
        });
        binding.declineRequestButton.setOnClickListener(view -> {
            saveHaLinhRequestStatus(STATUS_DECLINED);
            renderFriendState();
            Toast.makeText(this, "Đã bỏ qua lời mời", Toast.LENGTH_SHORT).show();
        });

        binding.contactSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s.toString().trim().toLowerCase();
                String searchableNames = isHaLinhAccepted()
                        ? "hà linh tuấn nam minh anh quang phúc"
                        : "tuấn nam minh anh quang phúc";
                boolean matches = query.isEmpty() || searchableNames.contains(query);
                binding.friendRows.setVisibility(matches ? View.VISIBLE : View.GONE);
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        binding.editProfileButton.setOnClickListener(view ->
                startActivity(new Intent(this, EditProfileActivity.class)));
        binding.privacyRow.setOnClickListener(view ->
                startActivity(new Intent(this, PrivacyActivity.class)));
        binding.securityRow.setOnClickListener(view ->
                startActivity(new Intent(this, SecurityActivity.class)));
        binding.profileQrRow.setOnClickListener(view -> openAddFriend(false));
        binding.logoutButton.setOnClickListener(view -> confirmLogout());
        renderFriendState();
    }

    private void saveHaLinhRequestStatus(String status) {
        getSharedPreferences(FRIENDS_PREFERENCES, MODE_PRIVATE)
                .edit()
                .putString(KEY_HA_LINH_REQUEST, status)
                .apply();
    }

    private String haLinhRequestStatus() {
        return getSharedPreferences(FRIENDS_PREFERENCES, MODE_PRIVATE)
                .getString(KEY_HA_LINH_REQUEST, STATUS_PENDING);
    }

    private boolean isHaLinhAccepted() {
        return STATUS_ACCEPTED.equals(haLinhRequestStatus());
    }

    private void renderFriendState() {
        String status = haLinhRequestStatus();
        boolean pending = STATUS_PENDING.equals(status);
        boolean accepted = STATUS_ACCEPTED.equals(status);

        binding.friendRequestCard.setVisibility(pending ? View.VISIBLE : View.GONE);
        binding.friendHaLinhRow.setVisibility(accepted ? View.VISIBLE : View.GONE);
        binding.friendHaLinhDivider.setVisibility(accepted ? View.VISIBLE : View.GONE);

        int friendCount = countVisibleRows(
                binding.friendHaLinhRow,
                binding.friendTuanNamRow,
                binding.friendMinhAnhRow,
                binding.friendQuangPhucRow);
        int onlineCount = countVisibleRows(
                binding.friendHaLinhRow,
                binding.friendTuanNamRow);
        int requestCount = pending ? 1 : 0;

        binding.friendCountText.setText(getString(R.string.friend_count, friendCount));
        binding.onlineFriendCountText.setText(getString(R.string.online_friend_count, onlineCount));
        binding.friendRequestCountText.setText(getString(R.string.friend_request_count, requestCount));
        binding.messageFriendSummaryText.setText(getString(R.string.friend_summary, friendCount));
        binding.profileFriendCountText.setText(String.valueOf(friendCount));
    }

    private int countVisibleRows(View... rows) {
        int count = 0;
        for (View row : rows) {
            if (row.getVisibility() == View.VISIBLE) {
                count++;
            }
        }
        return count;
    }

    private void showSection(int itemId) {
        binding.messagesContent.setVisibility(itemId == R.id.nav_messages ? View.VISIBLE : View.GONE);
        binding.contactsContent.setVisibility(itemId == R.id.nav_contacts ? View.VISIBLE : View.GONE);
        binding.profileContent.setVisibility(itemId == R.id.nav_profile ? View.VISIBLE : View.GONE);

        if (itemId == R.id.nav_messages) {
            binding.homeTitle.setText("zolo");
        } else if (itemId == R.id.nav_profile) {
            binding.homeTitle.setText("Cá nhân");
        } else {
            binding.homeTitle.setText("Danh bạ");
        }
    }

    private void openAddFriend(boolean phoneTab) {
        Intent intent = new Intent(this, AddFriendActivity.class);
        intent.putExtra(AddFriendActivity.EXTRA_PHONE_TAB, phoneTab);
        startActivity(intent);
    }

    private void shareInvite() {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT,
                "Kết bạn với Minh trên Zolo: https://zolo.app/u/minh.nguyen");
        startActivity(Intent.createChooser(share, "Mời bạn qua"));
    }

    private void confirmLogout() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đăng xuất khỏi Zolo?")
                .setMessage("Bạn vẫn có thể đăng nhập lại bằng số điện thoại hoặc email.")
                .setNegativeButton("Ở lại", null)
                .setPositiveButton("Đăng xuất", (dialog, which) -> {
                    UniSpaceApi.IO.execute(() -> {
                        try {
                            UniSpaceApi.INSTANCE.logout();
                        } catch (java.io.IOException | org.json.JSONException ignored) {
                            // The app session is cleared even when the backend is unavailable.
                        }
                    });
                    getSharedPreferences("zolo_session", MODE_PRIVATE).edit().clear().apply();
                    Intent intent = new Intent(this, MainActivity.class);
                    intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                    finishAffinity();
                })
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding == null) {
            return;
        }
        SharedPreferences profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String name = profile.getString("name", "Minh Nguyễn");
        String username = profile.getString("username", "minh.nguyen");
        binding.profileName.setText(name);
        binding.profileHandle.setText("@" + username + " • Đang hoạt động");
        binding.profileAvatar.setText(ProfileFormatter.initials(name));
    }
}
