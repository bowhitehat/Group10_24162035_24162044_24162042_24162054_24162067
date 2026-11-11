package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.util.Collections;
import java.util.List;

import vn.edu.course.helloworld.databinding.ActivityHomeBinding;

public class HomeActivity extends AppCompatActivity {

    private ActivityHomeBinding binding;
    private ZoloApi api;
    private FriendAdapter friendAdapter;
    private FriendRequestAdapter requestAdapter;
    private List<ZoloApi.UserDto> friends = Collections.emptyList();
    private List<ZoloApi.FriendRequestDto> requests = Collections.emptyList();
    private boolean contactsLoading;
    private boolean requestActionInProgress;
    private Runnable pendingNetworkAction;
    private final ActivityResultLauncher<String> localNetworkPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action = pendingNetworkAction;
                pendingNetworkAction = null;
                if (granted && action != null) {
                    action.run();
                } else if (!granted) {
                    Toast.makeText(this,
                            "Zolo cần quyền mạng cục bộ để đọc danh bạ từ backend.",
                            Toast.LENGTH_LONG).show();
                }
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        api = ZoloApi.get(this);
        if (!api.hasSession()) {
            openLogin();
            return;
        }

        binding = ActivityHomeBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        setupContactLists();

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
        binding.notificationButton.setOnClickListener(view -> showNotifications());

        binding.contactSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                friendAdapter.filter(s.toString());
                requestAdapter.filter(s.toString());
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
        renderContacts();
    }

    private void setupContactLists() {
        friendAdapter = new FriendAdapter(friend -> {
            String name = displayName(friend);
            Toast.makeText(this, "Mở tin nhắn với " + name, Toast.LENGTH_SHORT).show();
        });
        requestAdapter = new FriendRequestAdapter(this::respondToFriendRequest);
        binding.friendList.setLayoutManager(new LinearLayoutManager(this));
        binding.friendList.setAdapter(friendAdapter);
        binding.friendRequestList.setLayoutManager(new LinearLayoutManager(this));
        binding.friendRequestList.setAdapter(requestAdapter);
    }

    private void loadContacts() {
        if (contactsLoading || binding == null || !api.hasSession()) return;
        contactsLoading = true;
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.UserDto> loadedFriends = api.friends();
                List<ZoloApi.FriendRequestDto> loadedRequests = api.incomingRequests();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    contactsLoading = false;
                    friends = loadedFriends;
                    requests = loadedRequests;
                    renderContacts();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    contactsLoading = false;
                    if (error.status == 401 || !api.hasSession()) {
                        Toast.makeText(this, "Phiên đăng nhập đã hết hạn.", Toast.LENGTH_LONG).show();
                        openLogin();
                    } else {
                        Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    contactsLoading = false;
                    Toast.makeText(this, R.string.backend_unavailable, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void respondToFriendRequest(ZoloApi.FriendRequestDto request, boolean accept) {
        if (requestActionInProgress) return;
        requestActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            try {
                if (accept) api.acceptFriendRequest(request.id);
                else api.declineFriendRequest(request.id);
                List<ZoloApi.UserDto> loadedFriends = api.friends();
                List<ZoloApi.FriendRequestDto> loadedRequests = api.incomingRequests();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    friends = loadedFriends;
                    requests = loadedRequests;
                    renderContacts();
                    String name = request.requester == null
                            ? "người dùng" : displayName(request.requester);
                    Toast.makeText(this, accept
                                    ? "Bạn và " + name + " đã là bạn bè"
                                    : "Đã từ chối lời mời của " + name,
                            Toast.LENGTH_SHORT).show();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    if (error.status == 401 || !api.hasSession()) openLogin();
                    else Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    Toast.makeText(this, R.string.backend_unavailable, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void renderContacts() {
        if (binding == null) return;
        friendAdapter.submitAll(friends);
        requestAdapter.submitAll(requests);

        int onlineCount = 0;
        for (ZoloApi.UserDto friend : friends) {
            if (ZoloApi.isOnline(friend.lastSeenAt)) onlineCount++;
        }
        binding.friendCountText.setText(getString(R.string.friend_count, friends.size()));
        binding.onlineFriendCountText.setText(getString(R.string.online_friend_count, onlineCount));
        binding.friendRequestCountText.setText(
                getString(R.string.friend_request_count, requests.size()));
        binding.messageFriendSummaryText.setText(
                getString(R.string.friend_summary, friends.size()));
        binding.profileFriendCountText.setText(String.valueOf(friends.size()));

        binding.friendRequestList.setVisibility(requests.isEmpty() ? View.GONE : View.VISIBLE);
        binding.friendRequestsEmptyText.setVisibility(requests.isEmpty() ? View.VISIBLE : View.GONE);
        binding.friendList.setVisibility(friends.isEmpty() ? View.GONE : View.VISIBLE);
        binding.friendsEmptyText.setVisibility(friends.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void showNotifications() {
        String message;
        if (requests.isEmpty()) {
            message = getString(R.string.friend_requests_empty);
        } else {
            StringBuilder text = new StringBuilder();
            for (ZoloApi.FriendRequestDto request : requests) {
                if (text.length() > 0) text.append('\n');
                text.append("• ")
                        .append(request.requester == null
                                ? "Người dùng Zolo" : displayName(request.requester))
                        .append(" đã gửi lời mời kết bạn.");
            }
            message = text.toString();
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Thông báo")
                .setMessage(message)
                .setPositiveButton("Đã xem", null)
                .show();
    }

    private String displayName(ZoloApi.UserDto user) {
        if (user.displayName != null && !user.displayName.trim().isEmpty()) {
            return user.displayName;
        }
        if (user.username != null && !user.username.trim().isEmpty()) return user.username;
        return "Người dùng Zolo";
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
        SharedPreferences profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String username = profile.getString("username", "minh.nguyen");
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT,
                "Kết bạn với tôi trên Zolo: https://zolo.app/u/" + username);
        startActivity(Intent.createChooser(share, "Mời bạn qua"));
    }

    private void confirmLogout() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Đăng xuất khỏi Zolo?")
                .setMessage("Bạn vẫn có thể đăng nhập lại bằng số điện thoại hoặc email.")
                .setNegativeButton("Ở lại", null)
                .setPositiveButton("Đăng xuất", (dialog, which) -> {
                    binding.logoutButton.setEnabled(false);
                    UniSpaceApi.IO.execute(() -> {
                        try {
                            UniSpaceApi.INSTANCE.logout();
                        } catch (java.io.IOException | org.json.JSONException ignored) {
                            // Phiên cục bộ vẫn được xóa khi backend tạm thời không hoạt động.
                        }
                    });
                    ZoloApi.IO.execute(() -> {
                        try {
                            api.logout();
                        } catch (IOException ignored) {
                            api.clearSession();
                        }
                        runOnUiThread(() -> {
                            if (binding == null || isFinishing() || isDestroyed()) return;
                            getSharedPreferences("zolo_session", MODE_PRIVATE)
                                    .edit().clear().apply();
                            openLogin();
                        });
                    });
                })
                .show();
    }

    private void runWithLocalNetworkPermission(Runnable action) {
        if (UiUtils.requiresLocalNetworkPermission(getString(R.string.zolo_api_url))
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                != PackageManager.PERMISSION_GRANTED) {
            pendingNetworkAction = action;
            localNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
            return;
        }
        action.run();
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

    @Override
    protected void onResume() {
        super.onResume();
        if (binding == null) return;
        SharedPreferences profile = getSharedPreferences("zolo_profile", MODE_PRIVATE);
        String name = profile.getString("name", "Người dùng Zolo");
        String username = profile.getString("username", "zolo.user");
        binding.profileName.setText(name);
        binding.profileHandle.setText("@" + username + " • Đang hoạt động");
        binding.profileAvatar.setText(ProfileFormatter.initials(name));
        runWithLocalNetworkPermission(this::loadContacts);
    }
}
