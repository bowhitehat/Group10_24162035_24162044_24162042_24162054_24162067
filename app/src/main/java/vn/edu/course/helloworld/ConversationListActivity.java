package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public class ConversationListActivity extends AppCompatActivity {
    private RecyclerView recyclerView;
    private SwipeRefreshLayout swipeRefresh;
    private TextView emptyText;
    private EditText searchInput;
    private ImageButton clearSearchButton;
    private ImageButton createGroupButton;
    private RecyclerView searchResultsRecycler;

    private ConvAdapter adapter;
    private long selectedConversationId;
    private UserSearchAdapter searchAdapter;
    private ChatApi chatApi;
    private ZoloApi zoloApi;
    private ChatCacheRepository chatCache;
    private SharedSocketManager socketManager;
    private long chatSessionGeneration;
    private volatile long conversationLoadVersion;
    private final Handler conversationRefreshHandler = new Handler(Looper.getMainLooper());
    private final Runnable conversationRefresh = this::loadConversations;

    private List<ChatApi.ConversationDto> allConversations = new ArrayList<>();
    private List<ZoloApi.UserDto> friendList = new ArrayList<>();
    private boolean restoreGroupDialog;
    private String restoredGroupName = "";
    private ArrayList<Long> restoredGroupMemberIds = new ArrayList<>();
    private EditText activeGroupNameInput;
    private Set<Long> activeGroupMemberIds;

    public static Intent newIntent(Context context) {
        return new Intent(context, ConversationListActivity.class);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            restoreGroupDialog = savedInstanceState.getBoolean("group.dialogOpen", false);
            restoredGroupName = savedInstanceState.getString("group.name", "");
            restoredGroupMemberIds = savedInstanceState.getLongArray("group.memberIds") == null
                    ? new ArrayList<>() : toLongList(savedInstanceState.getLongArray("group.memberIds"));
        }
        CallActivity.listenForIncoming(this);
        setContentView(R.layout.activity_conversation_list);
        UiUtils.applyEdgeToEdge(this, findViewById(R.id.convListRoot));

        zoloApi = ZoloApi.get(this);
        String baseUrl = UiUtils.apiUrl(this);
        chatApi = new ChatApi(baseUrl, zoloApi);
        chatCache = new ChatCacheRepository(this, zoloApi.getAccessToken());
        chatSessionGeneration = zoloApi.sessionGeneration();

        // Views
        ImageButton backButton = findViewById(R.id.convListBackButton);
        backButton.setOnClickListener(v -> finish());

        createGroupButton = findViewById(R.id.convListCreateGroupButton);
        createGroupButton.setOnClickListener(v -> showCreateGroupDialog());

        searchInput = findViewById(R.id.convListSearchInput);
        clearSearchButton = findViewById(R.id.convListClearSearch);
        searchResultsRecycler = findViewById(R.id.convListSearchResults);

        recyclerView = findViewById(R.id.convListRecycler);
        swipeRefresh = findViewById(R.id.convListSwipe);
        emptyText = findViewById(R.id.convListEmptyText);

        // Conversation adapter
        selectedConversationId = savedInstanceState == null ? 0 : savedInstanceState.getLong("adaptive.selectedConversation");
        adapter = new ConvAdapter(this::openChat);
        adapter.selectedId = selectedConversationId;
        adapter.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);
        if (chatCache.isAvailable()) {
            chatCache.observeConversations().observe(this, rows -> {
                List<ChatApi.ConversationDto> conversations = new ArrayList<>();
                if (rows != null) {
                    for (CachedConversation row : rows) conversations.add(row.toDto());
                }
                allConversations = conversations;
                filterConversations(searchInput.getText().toString().trim());
            });
        }

        // Search results adapter
        searchAdapter = new UserSearchAdapter(user -> openChatWithUser(user));
        searchResultsRecycler.setLayoutManager(new LinearLayoutManager(this));
        searchResultsRecycler.setAdapter(searchAdapter);

        swipeRefresh.setOnRefreshListener(this::loadConversations);

        // Search logic
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s.toString().trim();
                clearSearchButton.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                if (query.isEmpty()) {
                    hideSearchResults();
                    filterConversations("");
                } else {
                    filterConversations(query);
                    searchFriends(query);
                }
            }
        });

        clearSearchButton.setOnClickListener(v -> {
            searchInput.setText("");
            searchInput.clearFocus();
        });

        findViewById(R.id.historyPinButton).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryPinActivity.class)));
        HistoryPinState.changes.observe(this, ignored -> {
            if (!isCurrentSession()) { finish(); return; }
            findViewById(R.id.historyPinButton).setVisibility(
                    HistoryPinState.locked(this, zoloApi.getAccessToken()) ? View.VISIBLE : View.GONE);
            loadConversations();
        });
        loadConversations();
        loadFriends();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadConversations();
        socketManager = SharedSocketManager.get(this);
        socketManager.claimChat(this);
        socketManager.setConversationActivityListener(conversationId -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !isCurrentSession()
                    || !getLifecycle().getCurrentState().isAtLeast(
                    androidx.lifecycle.Lifecycle.State.RESUMED)) return;
            conversationRefreshHandler.removeCallbacks(conversationRefresh);
            conversationRefreshHandler.postDelayed(conversationRefresh, 250);
        }));
        socketManager.connect();
    }

    @Override
    protected void onDestroy() {
        conversationRefreshHandler.removeCallbacks(conversationRefresh);
        if (socketManager != null) socketManager.clearChatListeners(this);
        super.onDestroy();
    }

    // ─── Conversations ────────────────────────────────────────────────────────

    private boolean isCurrentSession() {
        return zoloApi != null && zoloApi.sessionGeneration() == chatSessionGeneration
                && chatCache.accountId() == ChatCacheRepository.accountIdFromToken(zoloApi.getAccessToken());
    }

    private void loadConversations() {
        if (!isCurrentSession()) { finish(); return; }
        long requestVersion = ++conversationLoadVersion;
        long accessChangeGeneration = ChatCacheRepository.accessChangeGeneration();
        swipeRefresh.setRefreshing(true);
        ZoloApi.IO.execute(() -> {
            try {
                if (!isCurrentSession() || requestVersion != conversationLoadVersion) return;
                List<ChatApi.ConversationDto> convs = chatApi.listConversations();
                if (!isCurrentSession() || requestVersion != conversationLoadVersion) return;
                chatCache.replaceConversations(convs, accessChangeGeneration);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || requestVersion != conversationLoadVersion) return;
                    // Render the fresh server order immediately. Room remains the
                    // offline source and will emit the same updated rows after its
                    // transaction commits.
                    allConversations = convs;
                    filterConversations(searchInput.getText().toString().trim());
                    emptyText.setText(R.string.conversation_empty);
                    swipeRefresh.setRefreshing(false);
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || requestVersion != conversationLoadVersion) return;
                    swipeRefresh.setRefreshing(false);
                    if (e instanceof CollaborationApi.ApiException || e instanceof ZoloApi.ApiException) {
                        InAppNotice.makeText(this, e.getMessage(), InAppNotice.LENGTH_LONG).show();
                    } else {
                        emptyText.setText(R.string.conversations_offline_empty);
                        InAppNotice.makeText(this, R.string.chat_offline_cached, InAppNotice.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void filterConversations(String query) {
        List<ChatApi.ConversationDto> visible = new ArrayList<>();
        for (ChatApi.ConversationDto conversation : allConversations) {
            visible.add(conversation);
        }
        // Keep newest activity first even when cached rows arrive before the
        // server refresh, or timestamps have identical millisecond values.
        visible.sort((left, right) -> {
            // Empty seeded/demo conversations can have a newer createdAt than
            // a real chat's last message. They must not bury conversations that
            // already contain messages in the inbox.
            int byMessagePresence = Boolean.compare(right.lastMessage != null, left.lastMessage != null);
            if (byMessagePresence != 0) return byMessagePresence;
            int byActivity = activityTimestamp(right).compareTo(activityTimestamp(left));
            return byActivity != 0 ? byActivity : Long.compare(right.id, left.id);
        });
        if (query.isEmpty()) {
            adapter.setData(visible);
            emptyText.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
            return;
        }
        String lower = query.toLowerCase();
        List<ChatApi.ConversationDto> filtered = new ArrayList<>();
        for (ChatApi.ConversationDto c : visible) {
            if (c.displayName().toLowerCase().contains(lower)) filtered.add(c);
        }
        adapter.setData(filtered);
        emptyText.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private static String activityTimestamp(ChatApi.ConversationDto conversation) {
        if (conversation.lastMessageAt != null && !conversation.lastMessageAt.isEmpty()) {
            return conversation.lastMessageAt;
        }
        return "";
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle state) {
        state.putLong("adaptive.selectedConversation", selectedConversationId);
        state.putBoolean("group.dialogOpen", activeGroupMemberIds != null);
        if (activeGroupMemberIds != null) {
            state.putString("group.name", activeGroupNameInput == null || activeGroupNameInput.getText() == null
                    ? "" : activeGroupNameInput.getText().toString());
            long[] memberIds = new long[activeGroupMemberIds.size()];
            int index = 0;
            for (long memberId : activeGroupMemberIds) memberIds[index++] = memberId;
            state.putLongArray("group.memberIds", memberIds);
        }
        super.onSaveInstanceState(state);
    }

    private static ArrayList<Long> toLongList(long[] values) {
        ArrayList<Long> result = new ArrayList<>(values.length);
        for (long value : values) result.add(value);
        return result;
    }

    private void openChat(ChatApi.ConversationDto conv) {
        selectedConversationId = conv.id;
        adapter.selectedId = conv.id;
        adapter.notifyDataSetChanged();
        long targetId = "DIRECT".equals(conv.type) && !conv.otherMembers.isEmpty() ? conv.otherMembers.get(0).id : 0;
        android.content.SharedPreferences sp = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE);
        String savedNick = sp.getString("nick_" + conv.id, null);
        if ((savedNick == null || savedNick.trim().isEmpty() || "null".equalsIgnoreCase(savedNick.trim())) && targetId > 0) {
            savedNick = sp.getString("nick_user_" + targetId, null);
        }
        String name = (savedNick != null && !savedNick.trim().isEmpty() && !"null".equalsIgnoreCase(savedNick.trim()))
                ? savedNick : conv.displayName();
        if (name == null || name.trim().isEmpty() || "null".equalsIgnoreCase(name.trim())) {
            name = conv.displayName();
        }
        startActivity(ChatActivity.newIntent(this, conv.id, name, conv.spaceId, targetId));
    }

    // ─── Friend Search ────────────────────────────────────────────────────────

    private void loadFriends() {
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.UserDto> friends = zoloApi.friends();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    friendList = friends;
                    if (restoreGroupDialog) {
                        restoreGroupDialog = false;
                        showCreateGroupDialog(restoredGroupName, restoredGroupMemberIds);
                    }
                });
            } catch (IOException ignored) {}
        });
    }

    private void searchFriends(String query) {
        String lower = query.toLowerCase();
        List<ZoloApi.UserDto> results = new ArrayList<>();
        for (ZoloApi.UserDto u : friendList) {
            String name = u.displayName != null ? u.displayName.toLowerCase() : "";
            String uname = u.username != null ? u.username.toLowerCase() : "";
            if (name.contains(lower) || uname.contains(lower)) results.add(u);
        }

        if (results.isEmpty()) {
            // Thử tìm qua API nếu không tìm thấy trong cache
            ZoloApi.IO.execute(() -> {
                try {
                    List<ZoloApi.UserDto> apiResults = zoloApi.searchUsers(query);
                    runOnUiThread(() -> showSearchResults(apiResults));
                } catch (IOException ignored) {
                    runOnUiThread(() -> hideSearchResults());
                }
            });
        } else {
            showSearchResults(results);
        }
    }

    private void showSearchResults(List<ZoloApi.UserDto> users) {
        if (users.isEmpty()) {
            searchResultsRecycler.setVisibility(View.GONE);
            return;
        }
        searchAdapter.setData(users);
        searchResultsRecycler.setVisibility(View.VISIBLE);
    }

    private void hideSearchResults() {
        searchResultsRecycler.setVisibility(View.GONE);
        searchAdapter.setData(new ArrayList<>());
    }

    private void openChatWithUser(ZoloApi.UserDto user) {
        searchInput.setText("");
        String name = user.displayName != null && !user.displayName.isEmpty()
                ? user.displayName : user.username;
        ChatCacheRepository.IO.execute(() -> {
            ChatApi.ConversationDto stored = chatCache.directConversation(user.id);
            if (stored != null) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        startActivity(ChatActivity.newIntent(this, stored.id, name,
                                stored.spaceId, user.id));
                    }
                });
                return;
            }
            ZoloApi.IO.execute(() -> {
                try {
                    ChatApi.ConversationDto conv = chatApi.getOrCreateDirect(user.id);
                    chatCache.saveConversation(conv);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        startActivity(ChatActivity.newIntent(this, conv.id, name,
                                conv.spaceId, user.id));
                    });
                } catch (IOException | JSONException e) {
                    runOnUiThread(() -> Toast.makeText(this,
                            getString(R.string.conversation_open_failed, e.getMessage()), Toast.LENGTH_SHORT).show());
                }
            });
        });
    }

    // ─── Create Group ─────────────────────────────────────────────────────────

    private void showCreateGroupDialog() {
        showCreateGroupDialog("", new ArrayList<>());
    }

    private void showCreateGroupDialog(String initialName, List<Long> initialMemberIds) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_create_group, null);
        EditText groupNameInput = dialogView.findViewById(R.id.createGroupNameInput);
        com.google.android.material.textfield.TextInputLayout groupNameLayout =
                dialogView.findViewById(R.id.createGroupNameLayout);
        TextView formError = dialogView.findViewById(R.id.createGroupFormError);
        TextView membersError = dialogView.findViewById(R.id.createGroupMembersError);
        ChipGroup chipGroup = dialogView.findViewById(R.id.createGroupSelectedChips);
        RecyclerView memberList = dialogView.findViewById(R.id.createGroupFriendList);

        List<ZoloApi.UserDto> friends = new ArrayList<>(friendList);
        Set<Long> availableIds = new HashSet<>();
        for (ZoloApi.UserDto friend : friends) availableIds.add(friend.id);
        Set<Long> selectedIds = new HashSet<>();
        for (Long memberId : initialMemberIds) {
            if (availableIds.contains(memberId)) selectedIds.add(memberId);
        }
        activeGroupNameInput = groupNameInput;
        activeGroupMemberIds = selectedIds;
        groupNameInput.setText(initialName);

        for (ZoloApi.UserDto selectedUser : friends) {
            if (!selectedIds.contains(selectedUser.id)) continue;
            Chip chip = new Chip(this);
            chip.setTag(selectedUser.id);
            chip.setText(selectedUser.displayName != null ? selectedUser.displayName : selectedUser.username);
            chip.setCloseIconVisible(true);
            chip.setOnCloseIconClickListener(v -> {
                chipGroup.removeView(chip);
                selectedIds.remove(selectedUser.id);
            });
            chipGroup.addView(chip);
        }

        GroupMemberAdapter memberAdapter = new GroupMemberAdapter(friends, selectedIds,
                (user, selected) -> {
                    if (selected) {
                        selectedIds.add(user.id);
                        // Thêm chip
                        Chip chip = new Chip(this);
                        chip.setTag(user.id);
                        String chipName = user.displayName != null ? user.displayName : user.username;
                        chip.setText(chipName);
                        chip.setCloseIconVisible(true);
                        chip.setOnCloseIconClickListener(v -> {
                            chipGroup.removeView(chip);
                            selectedIds.remove(user.id);
                        });
                        chipGroup.addView(chip);
                    } else {
                        selectedIds.remove(user.id);
                        // Xóa chip tương ứng
                        for (int i = 0; i < chipGroup.getChildCount(); i++) {
                            View child = chipGroup.getChildAt(i);
                            if (child instanceof Chip && user.id == (Long) child.getTag()) {
                                chipGroup.removeView(child);
                                break;
                            }
                        }
                    }
                });

        memberList.setLayoutManager(new LinearLayoutManager(this));
        memberList.setAdapter(memberAdapter);

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.group_create_title)
                .setView(dialogView)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_create, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String groupName = groupNameInput.getText() == null ? ""
                    : groupNameInput.getText().toString().trim();
            groupNameLayout.setError(null);
            formError.setVisibility(View.GONE);
            membersError.setVisibility(View.GONE);
            if (groupName.isEmpty()) {
                groupNameLayout.setError(getString(R.string.group_name_required));
                groupNameInput.requestFocus();
                return;
            }
            if (selectedIds.size() < 2) {
                membersError.setText(R.string.group_members_required);
                membersError.setVisibility(View.VISIBLE);
                memberList.requestFocus();
                return;
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            createGroup(groupName, new ArrayList<>(selectedIds), error -> {
                if (isFinishing() || isDestroyed() || !dialog.isShowing()) return;
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                formError.setText(getString(R.string.group_create_failed, error));
                formError.setVisibility(View.VISIBLE);
            }, () -> {
                if (isFinishing() || isDestroyed()) return;
                dialog.dismiss();
                loadConversations();
            });
        }));
        dialog.setOnDismissListener(ignored -> {
            activeGroupNameInput = null;
            activeGroupMemberIds = null;
        });
        dialog.show();
    }

    private void createGroup(String name, List<Long> memberIds,
                             java.util.function.Consumer<String> onError, Runnable onSuccess) {
        ZoloApi.IO.execute(() -> {
            try {
                ChatApi.ConversationDto conv = chatApi.createGroup(name, memberIds);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    onSuccess.run();
                    startActivity(UniSpaceActivity.newIntent(this, conv.spaceId));
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    String message = e.getMessage();
                    onError.accept(message == null || message.trim().isEmpty()
                            ? getString(R.string.us_error_generic) : message);
                });
            }
        });
    }

    // ─── Conversation Adapter ─────────────────────────────────────────────────

    static class ConvAdapter extends RecyclerView.Adapter<ConvAdapter.VH> {
        interface OnClick { void onClick(ChatApi.ConversationDto conv); }
        private final List<ChatApi.ConversationDto> items = new ArrayList<>();
        private final OnClick onClick;
        private long selectedId;

        ConvAdapter(OnClick onClick) { this.onClick = onClick; }

        void setData(List<ChatApi.ConversationDto> data) {
            items.clear();
            items.addAll(data);
            notifyDataSetChanged();
        }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_conversation, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            ChatApi.ConversationDto conv = items.get(pos);
            h.itemView.setActivated(conv.id == selectedId);
            h.itemView.setBackgroundResource(R.drawable.adaptive_conversation_background);
            long targetId = "DIRECT".equals(conv.type) && !conv.otherMembers.isEmpty() ? conv.otherMembers.get(0).id : 0;
            android.content.SharedPreferences sp = h.itemView.getContext()
                    .getSharedPreferences("zolo_chat_nicknames", Context.MODE_PRIVATE);
            String savedNick = sp.getString("nick_" + conv.id, null);
            if ((savedNick == null || savedNick.trim().isEmpty() || "null".equalsIgnoreCase(savedNick.trim())) && targetId > 0) {
                savedNick = sp.getString("nick_user_" + targetId, null);
            }
            String name = (savedNick != null && !savedNick.trim().isEmpty() && !"null".equalsIgnoreCase(savedNick.trim()))
                    ? savedNick : conv.displayName();
            if (name == null || name.trim().isEmpty() || "null".equalsIgnoreCase(name.trim())) {
                name = conv.displayName();
            }
            h.name.setText(name);

            // Direct chats load the other member's profile image. Keep initials visible as fallback.
            boolean direct = "DIRECT".equals(conv.type);
            h.avatarImage.setImageUrl(direct ? conv.avatarUrl() : null);

            // Avatar initial text — group shows icon 👥
            h.groupIcon.setVisibility("GROUP".equals(conv.type) ? View.VISIBLE : View.GONE);
            h.avatarText.setVisibility("GROUP".equals(conv.type) ? View.INVISIBLE : View.VISIBLE);
            if ("GROUP".equals(conv.type)) {
                h.avatarText.setText("👥");
            } else if (name != null && !name.isEmpty()) {
                h.avatarText.setText(String.valueOf(name.charAt(0)).toUpperCase());
            } else {
                h.avatarText.setText("?");
            }

            // Message preview
            String preview = "";
            if (conv.lastMessage != null && conv.lastMessage.content != null) {
                String sender = conv.lastMessage.senderName != null ? conv.lastMessage.senderName : "";
                if (!"GROUP".equals(conv.type) && targetId > 0 && conv.lastMessage.senderId == targetId
                        && savedNick != null && !savedNick.trim().isEmpty() && !"null".equalsIgnoreCase(savedNick.trim())) {
                    sender = savedNick.trim();
                }
                String msgType = conv.lastMessage.type != null ? conv.lastMessage.type : "";
                String content = conv.lastMessage.content;
                boolean isMediaPath = content.startsWith("/api/v1/media/files/") || content.startsWith("/uploads/");
                if ("STICKER".equals(msgType)) {
                    preview = sender.isEmpty() ? h.itemView.getContext().getString(R.string.message_preview_sticker)
                            : h.itemView.getContext().getString(R.string.message_preview_from_sticker, sender);
                } else if ("IMAGE".equals(msgType) || (isMediaPath && content.matches("(?i).*\\.(png|jpe?g|webp|gif|avif)$"))) {
                    preview = sender.isEmpty() ? h.itemView.getContext().getString(R.string.message_preview_image)
                            : h.itemView.getContext().getString(R.string.message_preview_from_image, sender);
                } else if ("AUDIO".equals(msgType) || (isMediaPath && content.matches("(?i).*\\.(m4a|mp3|wav|ogg|aac|webm)$"))) {
                    preview = sender.isEmpty() ? h.itemView.getContext().getString(R.string.message_preview_audio)
                            : h.itemView.getContext().getString(R.string.message_preview_from_audio, sender);
                } else if ("VIDEO".equals(msgType)) {
                    preview = sender.isEmpty() ? "[Video]" : sender + ": [Video]";
                } else if ("FILE".equals(msgType) || isMediaPath) {
                    preview = sender.isEmpty() ? "[Tệp đính kèm]" : sender + ": [Tệp đính kèm]";
                } else if ("CALL".equals(msgType)) {
                    preview = sender.isEmpty() ? "[Cuộc gọi]" : sender + ": [Cuộc gọi]";
                } else {
                    preview = sender.isEmpty() ? content : sender + ": " + content;
                }
            } else if (conv.lastMessage != null && conv.lastMessage.deleted) {
                preview = h.itemView.getContext().getString(R.string.message_deleted);
            } else {
                preview = h.itemView.getContext().getString(R.string.chat_no_messages);
            }
            h.preview.setText(ZaloEmojiRenderer.render(h.preview, preview));

            // Time preview
            if (conv.lastMessageAt != null && conv.lastMessageAt.length() >= 16) {
                try {
                    String timeStr = conv.lastMessageAt.replace("T", " ");
                    h.time.setText(timeStr.substring(11, 16));
                } catch (Exception e) {
                    h.time.setText("");
                }
            } else {
                h.time.setText("");
            }

            // Badge unread
            if (conv.unreadCount > 0) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(conv.unreadCount > 99 ? "99+" : String.valueOf(conv.unreadCount));
            } else {
                h.badge.setVisibility(View.GONE);
            }

            h.itemView.setOnClickListener(v -> onClick.onClick(conv));
        }

        @Override public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            TextView avatarText, name, preview, time, badge;
            NetworkImageView avatarImage;
            View groupIcon;
            VH(@NonNull View v) {
                super(v);
                avatarText = v.findViewById(R.id.convAvatarText);
                avatarImage = v.findViewById(R.id.convAvatarImage);
                groupIcon = v.findViewById(R.id.previewConversationGroupIcon);
                name = v.findViewById(R.id.convName);
                preview = v.findViewById(R.id.convPreview);
                time = v.findViewById(R.id.convTime);
                badge = v.findViewById(R.id.convBadge);
            }
        }
    }

    // ─── User Search Adapter ──────────────────────────────────────────────────

    static class UserSearchAdapter extends RecyclerView.Adapter<UserSearchAdapter.VH> {
        interface OnClick { void onClick(ZoloApi.UserDto user); }
        private final List<ZoloApi.UserDto> items = new ArrayList<>();
        private final OnClick onClick;

        UserSearchAdapter(OnClick onClick) { this.onClick = onClick; }

        void setData(List<ZoloApi.UserDto> data) {
            items.clear();
            items.addAll(data);
            notifyDataSetChanged();
        }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_user_search, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            ZoloApi.UserDto user = items.get(pos);
            String name = user.displayName != null && !user.displayName.isEmpty()
                    ? user.displayName : user.username;
            h.name.setText(name);
            h.username.setText("@" + (user.username != null ? user.username : ""));
            h.avatarText.setText(name != null && !name.isEmpty()
                    ? String.valueOf(name.charAt(0)).toUpperCase() : "?");
            h.chatButton.setOnClickListener(v -> onClick.onClick(user));
            h.itemView.setOnClickListener(v -> onClick.onClick(user));
        }

        @Override public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            TextView avatarText, name, username;
            ImageButton chatButton;
            VH(@NonNull View v) {
                super(v);
                avatarText = v.findViewById(R.id.searchUserAvatarText);
                name = v.findViewById(R.id.searchUserName);
                username = v.findViewById(R.id.searchUserUsername);
                chatButton = v.findViewById(R.id.searchUserChatButton);
            }
        }
    }

    // ─── Group Member Select Adapter ──────────────────────────────────────────

    static class GroupMemberAdapter extends RecyclerView.Adapter<GroupMemberAdapter.VH> {
        interface OnToggle { void onToggle(ZoloApi.UserDto user, boolean selected); }
        private final List<ZoloApi.UserDto> items;
        private final Set<Long> selectedIds;
        private final OnToggle onToggle;

        GroupMemberAdapter(List<ZoloApi.UserDto> items, Set<Long> selectedIds, OnToggle onToggle) {
            this.items = items;
            this.selectedIds = selectedIds;
            this.onToggle = onToggle;
        }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_group_member_select, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int pos) {
            ZoloApi.UserDto user = items.get(pos);
            String name = user.displayName != null && !user.displayName.isEmpty()
                    ? user.displayName : user.username;
            h.name.setText(name);
            h.username.setText("@" + (user.username != null ? user.username : ""));
            h.avatarText.setText(name != null && !name.isEmpty()
                    ? String.valueOf(name.charAt(0)).toUpperCase() : "?");
            h.checkbox.setChecked(selectedIds.contains(user.id));
            h.itemView.setOnClickListener(v -> {
                boolean nowSelected = !selectedIds.contains(user.id);
                h.checkbox.setChecked(nowSelected);
                onToggle.onToggle(user, nowSelected);
            });
        }

        @Override public int getItemCount() { return items.size(); }

        static class VH extends RecyclerView.ViewHolder {
            CheckBox checkbox;
            TextView avatarText, name, username;
            VH(@NonNull View v) {
                super(v);
                checkbox = v.findViewById(R.id.groupMemberCheckbox);
                avatarText = v.findViewById(R.id.groupMemberAvatarText);
                name = v.findViewById(R.id.groupMemberName);
                username = v.findViewById(R.id.groupMemberUsername);
            }
        }
    }
}
