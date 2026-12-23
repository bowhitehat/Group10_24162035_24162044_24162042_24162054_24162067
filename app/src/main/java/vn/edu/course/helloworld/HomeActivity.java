package vn.edu.course.helloworld;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.util.Collections;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;

import vn.edu.course.helloworld.databinding.ActivityHomeBinding;

public class HomeActivity extends AppCompatActivity {
    private static final String[] LABELS = {null, "Gia đình", "Bạn học", "Công việc"};
    private static final String STATE_SECTION = "home.selectedSection";

    private ActivityHomeBinding binding;
    private HomeUiViewModel uiState;
    private EditText friendAliasInput;
    private Spinner friendLabelInput;
    private CheckBox friendFavoriteInput;
    private ZoloApi api;
    private ChatCacheRepository chatCache;
    private Tv1OfflineCache tv1Cache;
    private FriendAdapter friendAdapter;
    private FriendRequestAdapter requestAdapter;
    private OutgoingFriendRequestAdapter outgoingAdapter;
    private SuggestedFriendAdapter suggestionAdapter;
    private List<ZoloApi.UserDto> friends = Collections.emptyList();
    private List<ZoloApi.FriendRequestDto> requests = Collections.emptyList();
    private List<ZoloApi.FriendRequestDto> outgoingRequests = Collections.emptyList();
    private List<ZoloApi.UserDto> suggestions = Collections.emptyList();
    private List<ZoloApi.NotificationDto> notifications = Collections.emptyList();
    private ZoloApi.UserDto myProfile;
    private boolean contactsLoading;
    private boolean requestActionInProgress;
    private Runnable pendingNetworkAction;
    private final ActivityResultLauncher<String> localNetworkPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                Runnable action = pendingNetworkAction;
                pendingNetworkAction = null;
                if (granted && action != null) action.run();
                else if (!granted) InAppNotice.makeText(this,
                        R.string.tv1_local_network_required, InAppNotice.LENGTH_LONG).show();
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CallActivity.listenForIncoming(this);
        uiState = new androidx.lifecycle.ViewModelProvider(this).get(HomeUiViewModel.class);
        api = ZoloApi.get(this);
        if (!api.hasSession()) {
            openLogin();
            return;
        }
        binding = ActivityHomeBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        chatCache = new ChatCacheRepository(this, api.getAccessToken());
        tv1Cache = new Tv1OfflineCache(this, api.getAccessToken());
        restoreOfflineDashboard();
        chatCache.observeOutgoingFriendRequests().observe(this, cached -> {
            if (!isUsable()) return;
            outgoingRequests = cached == null ? Collections.emptyList() : cached;
            renderDashboard();
        });
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        setupContactLists();
        ProfilePhotoViewer.bind(this, binding.profileAvatarImage, R.string.profile_photo_avatar);
        ProfilePhotoViewer.bind(this, binding.profileCoverImage, R.string.profile_photo_cover);
        setupNavigation(savedInstanceState);
        setupSearchAndFilters();
        setupPushNotifications();
        if (HistoryPinState.shouldPrompt(this, api.getAccessToken())) {
            HistoryPinState.markPrompted(this, api.getAccessToken());
            startActivity(new Intent(this, HistoryPinActivity.class));
        }

        binding.openUniSpaceButton.setOnClickListener(view ->
                startActivity(new Intent(this, UniSpaceActivity.class)));
        binding.openChatListButton.setOnClickListener(view ->
                startActivity(ConversationListActivity.newIntent(this)));
        binding.headerQrButton.setOnClickListener(view -> openAddFriend(false));
        binding.quickQrButton.setOnClickListener(view -> openAddFriend(false));
        binding.quickPhoneButton.setOnClickListener(view -> openAddFriend(true));
        binding.quickInviteButton.setOnClickListener(view -> shareInvite());
        binding.notificationButton.setOnClickListener(view -> {
            if (!ProfilePhotoViewer.justClosed(this)) showNotifications();
        });
        binding.headerSettingsButton.setOnClickListener(view ->
                startActivity(new Intent(this, SettingsActivity.class)));
        binding.editProfileButton.setOnClickListener(view ->
                startActivity(new Intent(this, EditProfileActivity.class)));
        binding.customStatusRow.setOnClickListener(view ->
                startActivity(new Intent(this, CustomStatusActivity.class)));
        binding.profileStatusText.setOnClickListener(view ->
                startActivity(new Intent(this, CustomStatusActivity.class)));
        binding.privacyRow.setOnClickListener(view ->
                startActivity(new Intent(this, PrivacyActivity.class)));
        binding.securityRow.setOnClickListener(view ->
                startActivity(new Intent(this, SecurityActivity.class)));
        binding.profileQrRow.setOnClickListener(view -> openAddFriend(false));
        binding.logoutButton.setOnClickListener(view -> confirmLogout());
        renderDashboard();
        openPendingProfileLink();
        if ("confirmLogout".equals(Tv1DialogState.get(this).key)) confirmLogout();
        if (uiState.editingFriend != null) showFriendPreferences(uiState.editingFriend);
    }

    private void openPendingProfileLink() {
        SharedPreferences links = getSharedPreferences("zolo_deep_links", MODE_PRIVATE);
        String invite = links.getString("pending_space_invite", null);
        if (invite != null) {
            links.edit().remove("pending_space_invite").apply();
            startActivity(new Intent(this, UniSpaceActivity.class).putExtra("invite_token", invite));
            return;
        }
        String token = links.getString("pending_profile_token", null);
        if (token == null) return;
        links.edit().remove("pending_profile_token").apply();
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto profile = api.resolveProfileLink(token);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Intent intent = new Intent(this, UserProfileActivity.class);
                    intent.putExtra(UserProfileActivity.EXTRA_USER_ID, profile.id);
                    startActivity(intent);
                });
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (isUsable()) InAppNotice.makeText(this,
                            UiUtils.userMessage(this, error), InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void setupPushNotifications() {
        if (PushNotificationRegistrar.isConfigured(this)) PushNotificationRegistrar.register(this);
        SharedPreferences prefs = getSharedPreferences("incoming_call_setup", MODE_PRIVATE);
        if (prefs.getBoolean("offered", false)) return;
        prefs.edit().putBoolean("offered", true).apply();
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.call_background_setup_title)
                .setMessage(R.string.call_background_setup_message)
                .setPositiveButton(R.string.call_background_enable, (dialog, which) -> {
                    if (android.os.Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7401);
                    } else offerFullScreenAccess();
                })
                .setNeutralButton(R.string.call_background_settings, (dialog, which) -> openAppSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @androidx.annotation.NonNull String[] permissions,
                                           @androidx.annotation.NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 7401 && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) offerFullScreenAccess();
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (android.content.ActivityNotFoundException ignored) { }
    }

    private void offerFullScreenAccess() {
        if (android.os.Build.VERSION.SDK_INT < 34) return;
        android.app.NotificationManager manager = getSystemService(android.app.NotificationManager.class);
        if (manager == null || manager.canUseFullScreenIntent()) return;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.call_fullscreen_title)
                .setMessage(R.string.call_fullscreen_message)
                .setPositiveButton(R.string.call_background_settings, (dialog, which) -> {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                android.net.Uri.parse("package:" + getPackageName())));
                    } catch (android.content.ActivityNotFoundException ignored) { openAppSettings(); }
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void setupNavigation(@Nullable Bundle savedInstanceState) {
        binding.bottomNavigation.setOnItemSelectedListener(item -> {
            if (item.getItemId() == R.id.nav_collaboration) {
                startActivity(new Intent(this, CollaborationActivity.class));
                return false;
            }
            uiState.section(item.getItemId());
            showSection(item.getItemId());
            return true;
        });
        int selected = savedInstanceState == null ? uiState.section()
                : savedInstanceState.getInt(STATE_SECTION, R.id.nav_contacts);
        if (savedInstanceState == null && getIntent().getBooleanExtra("open_contacts", false)) selected = R.id.nav_contacts;
        binding.bottomNavigation.setSelectedItemId(selected);
        showSection(selected);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        if (binding != null) {
            outState.putInt(STATE_SECTION, binding.bottomNavigation.getSelectedItemId());
        }
        if (uiState != null && uiState.editingFriend != null && friendAliasInput != null) {
            uiState.friendAlias = friendAliasInput.getText().toString();
            uiState.friendLabel = friendLabelInput.getSelectedItemPosition();
            uiState.friendFavorite = friendFavoriteInput.isChecked();
        }
        super.onSaveInstanceState(outState);
    }

    private void setupContactLists() {
        friendAdapter = new FriendAdapter(new FriendAdapter.Listener() {
            @Override public void onMessage(ZoloApi.UserDto friend) {
                ChatCacheRepository cache = new ChatCacheRepository(HomeActivity.this, api.getAccessToken());
                ChatCacheRepository.IO.execute(() -> {
                    ChatApi.ConversationDto stored = cache.directConversation(friend.id);
                    if (stored != null) {
                        runOnUiThread(() -> {
                            if (isUsable()) startActivity(ChatActivity.newIntent(HomeActivity.this,
                                    stored.id, displayName(friend), stored.spaceId, friend.id));
                        });
                        return;
                    }
                    ZoloApi.IO.execute(() -> {
                        try {
                            ChatApi chatApi = new ChatApi(UiUtils.apiUrl(HomeActivity.this), api);
                            ChatApi.ConversationDto conv = chatApi.getOrCreateDirect(friend.id);
                            cache.saveConversation(conv);
                            runOnUiThread(() -> {
                                if (!isUsable()) return;
                                startActivity(ChatActivity.newIntent(HomeActivity.this, conv.id,
                                        displayName(friend), conv.spaceId, friend.id));
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> {
                                if (!isUsable()) return;
                                InAppNotice.makeText(HomeActivity.this, getString(
                                        R.string.tv1_home_open_chat_failed,
                                        UiUtils.userMessage(HomeActivity.this, e)),
                                        InAppNotice.LENGTH_SHORT).show();
                            });
                        }
                    });
                });
            }

            @Override public void onProfile(ZoloApi.UserDto friend) {
                Intent intent = new Intent(HomeActivity.this, UserProfileActivity.class);
                intent.putExtra(UserProfileActivity.EXTRA_USER_ID, friend.id);
                startActivity(intent);
            }

            @Override public void onManage(ZoloApi.UserDto friend) {
                showFriendPreferences(friend);
            }
        });
        requestAdapter = new FriendRequestAdapter(this::respondToFriendRequest);
        outgoingAdapter = new OutgoingFriendRequestAdapter(this::confirmCancelRequest);
        suggestionAdapter = new SuggestedFriendAdapter(new SuggestedFriendAdapter.Listener() {
            @Override public void onAdd(ZoloApi.UserDto user) { sendSuggestionRequest(user); }
            @Override public void onProfile(ZoloApi.UserDto user) {
                Intent intent = new Intent(HomeActivity.this, UserProfileActivity.class);
                intent.putExtra(UserProfileActivity.EXTRA_USER_ID, user.id);
                startActivity(intent);
            }
        });
        binding.friendList.setLayoutManager(new LinearLayoutManager(this));
        binding.friendList.setAdapter(friendAdapter);
        binding.friendRequestList.setLayoutManager(new LinearLayoutManager(this));
        binding.friendRequestList.setAdapter(requestAdapter);
        binding.outgoingRequestList.setLayoutManager(new LinearLayoutManager(this));
        binding.outgoingRequestList.setAdapter(outgoingAdapter);
        binding.suggestionList.setLayoutManager(new LinearLayoutManager(this));
        binding.suggestionList.setAdapter(suggestionAdapter);
    }

    private void setupSearchAndFilters() {
        binding.contactSearchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                uiState.query(s.toString());
                friendAdapter.filter(s.toString());
                requestAdapter.filter(s.toString());
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        binding.friendLabelFilters.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            uiState.filter(id);
            String label = FriendAdapter.FILTER_ALL;
            if (id == R.id.filterFavorite) label = FriendAdapter.FILTER_FAVORITE;
            else if (id == R.id.filterFamily) label = "Gia đình";
            else if (id == R.id.filterSchool) label = "Bạn học";
            else if (id == R.id.filterWork) label = "Công việc";
            friendAdapter.filterLabel(label);
        });
        binding.contactSearchInput.setText(uiState.query());
        binding.friendLabelFilters.check(uiState.filter());
    }

    private void loadDashboard() {
        if (contactsLoading || binding == null || !api.hasSession()) return;
        contactsLoading = true;
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.UserDto> loadedFriends = api.friends();
                List<ZoloApi.FriendRequestDto> loadedRequests = api.incomingRequests();
                List<ZoloApi.FriendRequestDto> loadedOutgoing = api.outgoingRequests();
                chatCache.replaceOutgoingFriendRequests(loadedOutgoing);
                List<ZoloApi.UserDto> loadedSuggestions = api.friendSuggestions();
                List<ZoloApi.NotificationDto> loadedNotifications = api.notifications();
                ZoloApi.UserDto loadedProfile = api.me();
                tv1Cache.saveDashboard(loadedProfile, loadedFriends, loadedRequests);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    contactsLoading = false;
                    friends = loadedFriends;
                    requests = loadedRequests;
                    outgoingRequests = loadedOutgoing;
                    suggestions = loadedSuggestions;
                    notifications = loadedNotifications;
                    myProfile = loadedProfile;
                    renderDashboard();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> handleApiError(error));
            } catch (IOException error) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    contactsLoading = false;
                    InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
                });
            }
        });
    }

    private void sendSuggestionRequest(ZoloApi.UserDto user) {
        if (requestActionInProgress) return;
        requestActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.FriendRequestDto sent = api.sendFriendRequest(user.id, "USERNAME",
                        getString(R.string.tv1_home_suggestion_note));
                sent.addressee = user;
                chatCache.saveOutgoingFriendRequest(sent);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    InAppNotice.makeText(this, getString(R.string.tv1_request_sent_to, displayName(user)),
                            InAppNotice.LENGTH_SHORT).show();
                    loadDashboard();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> handleActionError(error));
            } catch (IOException error) {
                runOnUiThread(this::handleActionNetworkError);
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
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    String name = request.requester == null
                            ? getString(R.string.tv1_home_unknown_user) : displayName(request.requester);
                    InAppNotice.makeText(this, getString(accept
                                    ? R.string.tv1_home_friend_accepted
                                    : R.string.tv1_home_friend_declined, name),
                            InAppNotice.LENGTH_SHORT).show();
                    loadDashboard();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> handleActionError(error));
            } catch (IOException error) {
                runOnUiThread(() -> handleActionNetworkError());
            }
        });
    }

    private void confirmCancelRequest(ZoloApi.FriendRequestDto request) {
        String name = request.addressee == null ? getString(R.string.tv1_home_this_user)
                : displayName(request.addressee);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_home_revoke_title)
                .setMessage(getString(R.string.tv1_home_revoke_message, name))
                .setNegativeButton(R.string.tv1_home_keep, null)
                .setPositiveButton(R.string.tv1_home_revoke, (dialog, which) -> cancelRequest(request.id))
                .show();
    }

    private void cancelRequest(long requestId) {
        if (requestActionInProgress) return;
        requestActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            try {
                api.cancelFriendRequest(requestId);
                chatCache.removeOutgoingFriendRequest(requestId);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    InAppNotice.makeText(this, R.string.tv1_home_revoked, InAppNotice.LENGTH_SHORT).show();
                    loadDashboard();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> handleActionError(error));
            } catch (IOException error) {
                runOnUiThread(this::handleActionNetworkError);
            }
        });
    }

    private void showFriendPreferences(ZoloApi.UserDto friend) {
        boolean restoring = uiState.editingFriend != null && uiState.editingFriend.id == friend.id;
        uiState.editingFriend = friend;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, 0, padding, 0);

        EditText aliasInput = new EditText(this);
        aliasInput.setHint(R.string.tv1_home_alias_hint);
        aliasInput.setText(restoring ? uiState.friendAlias : friend.alias);
        friendAliasInput = aliasInput;
        content.addView(aliasInput, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        Spinner labelSpinner = new Spinner(this);
        labelSpinner.setAdapter(new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                getResources().getStringArray(R.array.tv1_friend_labels)));
        int selected = 0;
        for (int index = 1; index < LABELS.length; index++) {
            if (LABELS[index].equals(friend.label)) selected = index;
        }
        labelSpinner.setSelection(restoring ? uiState.friendLabel : selected);
        friendLabelInput = labelSpinner;
        content.addView(labelSpinner, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        CheckBox favorite = new CheckBox(this);
        favorite.setText(R.string.tv1_home_favorite);
        favorite.setChecked(restoring ? uiState.friendFavorite : friend.favorite);
        friendFavoriteInput = favorite;
        content.addView(favorite);

        androidx.appcompat.app.AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_home_manage_friend, displayName(friend)))
                .setView(content)
                .setNegativeButton(R.string.tv1_home_cancel, null)
                .setPositiveButton(R.string.tv1_home_save, (confirmedDialog, which) -> updateFriendPreferences(
                        friend.id, nullable(UiUtils.text(aliasInput.getText())),
                        LABELS[labelSpinner.getSelectedItemPosition()],
                        favorite.isChecked()))
                .create();
        dialog.setOnDismissListener(ignored -> {
            if (!isChangingConfigurations()) uiState.editingFriend = null;
        });
        dialog.show();
    }

    private void updateFriendPreferences(long friendId, String alias, String label,
                                         boolean favorite) {
        if (requestActionInProgress) return;
        requestActionInProgress = true;
        ZoloApi.IO.execute(() -> {
            try {
                api.updateFriendPreferences(friendId,
                        new ZoloApi.FriendPreferencesUpdate(alias, label, favorite));
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    requestActionInProgress = false;
                    InAppNotice.makeText(this, R.string.tv1_home_friend_saved, InAppNotice.LENGTH_SHORT).show();
                    loadDashboard();
                });
            } catch (ZoloApi.ApiException error) {
                runOnUiThread(() -> handleActionError(error));
            } catch (IOException error) {
                runOnUiThread(this::handleActionNetworkError);
            }
        });
    }

    private void renderDashboard() {
        if (binding == null) return;
        // Room and network callbacks may arrive separately. A confirmed friendship
        // takes precedence over a stale pending request from either source.
        Set<Long> friendIds = new HashSet<>();
        for (ZoloApi.UserDto friend : friends) friendIds.add(friend.id);
        List<ZoloApi.FriendRequestDto> visibleIncoming = new ArrayList<>();
        for (ZoloApi.FriendRequestDto request : requests) {
            if (request.requester == null || !friendIds.contains(request.requester.id)) visibleIncoming.add(request);
        }
        List<ZoloApi.FriendRequestDto> visibleOutgoing = new ArrayList<>();
        for (ZoloApi.FriendRequestDto request : outgoingRequests) {
            if (request.addressee == null || !friendIds.contains(request.addressee.id)) visibleOutgoing.add(request);
        }
        friendAdapter.submitAll(friends);
        requestAdapter.submitAll(visibleIncoming);
        outgoingAdapter.submitList(visibleOutgoing);
        suggestionAdapter.submitList(suggestions);
        int onlineCount = 0;
        for (ZoloApi.UserDto friend : friends) if (ZoloApi.isOnline(friend)) onlineCount++;
        binding.friendCountText.setText(getString(R.string.friend_count, friends.size()));
        binding.onlineFriendCountText.setText(getString(R.string.online_friend_count, onlineCount));
        binding.friendRequestCountText.setText(getString(R.string.friend_request_count, visibleIncoming.size()));
        binding.outgoingRequestCountText.setText(getString(R.string.home_pending_count,
                visibleOutgoing.size()));
        binding.messageFriendSummaryText.setText(getString(R.string.friend_summary, friends.size()));
        binding.profileFriendCountText.setText(String.valueOf(friends.size()));
        binding.friendRequestList.setVisibility(visibleIncoming.isEmpty() ? View.GONE : View.VISIBLE);
        binding.friendRequestsEmptyText.setVisibility(visibleIncoming.isEmpty() ? View.VISIBLE : View.GONE);
        binding.outgoingRequestList.setVisibility(visibleOutgoing.isEmpty() ? View.GONE : View.VISIBLE);
        binding.outgoingRequestsEmptyText.setVisibility(
                visibleOutgoing.isEmpty() ? View.VISIBLE : View.GONE);
        binding.suggestionList.setVisibility(suggestions.isEmpty() ? View.GONE : View.VISIBLE);
        binding.suggestionsEmptyText.setVisibility(suggestions.isEmpty() ? View.VISIBLE : View.GONE);
        binding.friendList.setVisibility(friends.isEmpty() ? View.GONE : View.VISIBLE);
        binding.friendsEmptyText.setVisibility(friends.isEmpty() ? View.VISIBLE : View.GONE);
        renderOwnProfile();
    }

    private void renderOwnProfile() {
        if (myProfile == null) return;
        binding.profileName.setText(myProfile.displayName);
        binding.profileHandle.setText(getString(R.string.tv1_home_handle_presence,
                myProfile.username, presenceLabel(myProfile)));
        binding.profileAvatar.setText(ProfileFormatter.initials(myProfile.displayName));
        binding.profileAvatarImage.setImageUrl(myProfile.avatarUrl);
        binding.profileCoverImage.setImageUrl(myProfile.coverUrl);
        binding.profileBioText.setText(myProfile.bio == null ? "" : myProfile.bio);
        binding.profileBioText.setVisibility(myProfile.bio == null || myProfile.bio.trim().isEmpty()
                ? View.GONE : View.VISIBLE);
        binding.messageGreetingText.setText(getString(R.string.home_greeting, myProfile.displayName));
        String status = myProfile.customStatusText;
        binding.profileStatusText.setText(status == null || status.isEmpty()
                ? getString(R.string.home_set_status)
                : (myProfile.customStatusEmoji == null ? "" : myProfile.customStatusEmoji + " ")
                + status);
    }

    private void showNotifications() {
        StringBuilder text = new StringBuilder();
        for (ZoloApi.NotificationDto notification : notifications) {
            if (text.length() > 0) text.append('\n');
            text.append(notification.readAt == null ? "● " : "• ")
                    .append(notification.title).append("\n   ").append(notification.body);
        }
        if (text.length() == 0) text.append(getString(R.string.tv1_home_no_notifications));
        if (getSupportFragmentManager().findFragmentByTag(HomeNotificationsDialog.TAG) == null) {
            HomeNotificationsDialog.create(text.toString()).show(
                    getSupportFragmentManager(), HomeNotificationsDialog.TAG);
        }
    }

    void markNotificationsRead() {
        ZoloApi.IO.execute(() -> {
            try {
                api.markNotificationsRead();
                notifications = api.notifications();
            } catch (IOException ignored) {
                // Thông báo vẫn được hiển thị; lần tải sau sẽ thử lại.
            }
        });
    }

    private void showSection(int itemId) {
        binding.homeRoot.post(binding.homeRoot::syncSelection);
        binding.messagesContent.setVisibility(itemId == R.id.nav_messages ? View.VISIBLE : View.GONE);
        binding.contactsContent.setVisibility(itemId == R.id.nav_contacts ? View.VISIBLE : View.GONE);
        binding.profileContent.setVisibility(itemId == R.id.nav_profile ? View.VISIBLE : View.GONE);
        binding.headerSettingsButton.setVisibility(itemId == R.id.nav_profile ? View.VISIBLE : View.GONE);
        if (itemId == R.id.nav_messages) {
            binding.homeTitle.setText(R.string.nav_messages);
            binding.homeSubtitle.setText(R.string.home_messages_subtitle);
        } else if (itemId == R.id.nav_profile) {
            binding.homeTitle.setText(R.string.nav_profile);
            binding.homeSubtitle.setText(R.string.home_profile_subtitle);
        } else {
            binding.homeTitle.setText(R.string.nav_contacts);
            binding.homeSubtitle.setText(R.string.home_connections);
        }
    }

    private void openAddFriend(boolean phoneTab) {
        Intent intent = new Intent(this, AddFriendActivity.class);
        intent.putExtra(AddFriendActivity.EXTRA_PHONE_TAB, phoneTab);
        startActivity(intent);
    }

    private void shareInvite() {
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.ProfileLinkDto link = api.profileLink();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType("text/plain");
                    share.putExtra(Intent.EXTRA_TEXT,
                            getString(R.string.tv1_share_profile_text, link.url));
                    startActivity(Intent.createChooser(share,
                            getString(R.string.tv1_home_share_invite)));
                });
            } catch (IOException error) {
                runOnUiThread(() -> InAppNotice.makeText(this,
                        R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show());
            }
        });
    }

    private void restoreOfflineDashboard() {
        if (tv1Cache == null) return;
        myProfile = tv1Cache.loadMyProfile();
        friends = tv1Cache.loadFriends();
        requests = tv1Cache.loadIncomingRequests();
    }

    private void cacheProfile(ZoloApi.UserDto profile) {
        Tv1OfflineCache.saveBasicProfilePrefs(this, profile);
    }

    private String displayName(ZoloApi.UserDto user) {
        if (user.alias != null && !user.alias.trim().isEmpty()) return user.alias;
        if (user.displayName != null && !user.displayName.trim().isEmpty()) return user.displayName;
        return user.username == null ? getString(R.string.tv1_zolo_user) : user.username;
    }

    private String presenceLabel(ZoloApi.UserDto user) {
        if ("INVISIBLE".equals(user.presenceStatus)) return getString(R.string.home_presence_invisible);
        if ("DO_NOT_DISTURB".equals(user.presenceStatus)) return getString(R.string.home_presence_dnd);
        if ("IDLE".equals(user.presenceStatus)) return getString(R.string.home_presence_idle);
        return getString(ZoloApi.isOnline(user) ? R.string.home_presence_online
                : R.string.home_presence_offline);
    }

    private String nullable(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private void handleApiError(ZoloApi.ApiException error) {
        if (!isUsable()) return;
        contactsLoading = false;
        if (error.status == 401 || !api.hasSession()) openLogin();
        else InAppNotice.makeText(this, UiUtils.userMessage(this, error), InAppNotice.LENGTH_LONG).show();
    }

    private void handleActionError(ZoloApi.ApiException error) {
        if (!isUsable()) return;
        requestActionInProgress = false;
        if (error.status == 401 || !api.hasSession()) openLogin();
        else InAppNotice.makeText(this, UiUtils.userMessage(this, error), InAppNotice.LENGTH_LONG).show();
    }

    private void handleActionNetworkError() {
        if (!isUsable()) return;
        requestActionInProgress = false;
        InAppNotice.makeText(this, R.string.backend_unavailable, InAppNotice.LENGTH_LONG).show();
    }

    private void confirmLogout() {
        Tv1DialogState.show(this, "confirmLogout", new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.tv1_home_logout_title)
                .setMessage(R.string.tv1_home_logout_message)
                .setNegativeButton(R.string.tv1_home_stay, null)
                .setPositiveButton(R.string.tv1_home_logout, (dialog, which) -> {
                    binding.logoutButton.setEnabled(false);
                    ZoloApi.IO.execute(() -> {
                        try { api.logout(); }
                        catch (IOException ignored) { api.clearSession(); }
                        runOnUiThread(() -> {
                            if (!isUsable()) return;
                            getSharedPreferences("zolo_session", MODE_PRIVATE).edit().clear().apply();
                            openLogin();
                        });
                    });
                }));
    }

    @SuppressLint("InlinedApi") // Runtime guard is inside requiresLocalNetworkPermission.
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
        if (binding != null) runWithLocalNetworkPermission(this::loadDashboard);
    }
}
