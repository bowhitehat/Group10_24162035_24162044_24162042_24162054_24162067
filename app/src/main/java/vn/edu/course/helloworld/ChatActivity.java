package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Drawable;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.BaseInputConnection;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.bottomsheet.BottomSheetDialog;

import org.json.JSONException;
import org.json.JSONObject;

import android.util.LruCache;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChatActivity extends AppCompatActivity {
    private static final String EXTRA_CONV_ID = "zolo.chat.conv_id";
    private static final String EXTRA_CONV_NAME = "zolo.chat.conv_name";
    private static final String EXTRA_SOURCE_MESSAGE_ID = "zolo.chat.source_message_id";
    private static final String EXTRA_SPACE_ID = "zolo.chat.space_id";
    public static final String EXTRA_TARGET_USER_ID = "zolo.chat.target_user_id";
    private static final String STATE_DRAFT = "zolo.chat.draft";

    private static final ExecutorService MEDIA_EXECUTOR = Executors.newFixedThreadPool(4);
    private final FileCard files = new FileCard(this, MEDIA_EXECUTOR);
    private static final LruCache<String, Bitmap> BITMAP_CACHE = new LruCache<String, Bitmap>(
            (int) (Runtime.getRuntime().maxMemory() / 1024 / 8)) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount() / 1024;
        }
    };

    private long conversationId;
    private boolean previewMessagesLoaded;
    private boolean previewKeyboardVisible;
    private String convName;
    private String defaultConvName;
    private long spaceId;
    private long sourceMessageId;
    // Source navigation has priority over automatic bottom-following until the user
    // deliberately scrolls or sends a message. A Room emission is not a user action.
    private boolean sourceNavigationActive;
    private boolean followingLatest = true;
    private long restoredReadingMessageId;
    private int restoredReadingOffset;
    private boolean uiStateRestorePending;
    private boolean draftEditedDuringRestore;
    private List<ChatApi.MessageDto> pendingUiStateMessages;
    private boolean userScrolling;
    private long targetUserId = 0;
    private boolean isBlockedByMe = false;
    private boolean quickReplyPickerOpen;
    private boolean isBlockedByOther = false;
    private boolean isDirectConversation;
    private final java.util.Map<Long, Long> memberReadCursors = new java.util.HashMap<>();
    private int activeOtherMemberCount;
    private boolean restoreCreateGroupDialog;
    private boolean restoringCreateGroupSelection;
    private boolean createGroupDialogRequested;
    private String restoredCreateGroupName = "";
    private long[] restoredCreateGroupMemberIds = new long[0];
    private EditText activeCreateGroupNameInput;
    private java.util.Set<Long> activeCreateGroupMemberIds;
    private boolean restoreNicknameDialog;
    private String restoredNicknameDraft;
    private EditText activeNicknameInput;

    private View chatRoot;
    private RecyclerView recyclerView;
    private ImageView wallpaperView;
    private View wallpaperScrim;
    private MessageAdapter adapter;
    private EditText inputField;
    private ImageButton sendButton;
    private volatile boolean channelCanSend = true;
    private volatile boolean channelAccessKnown = true;
    private volatile boolean channelAccessLoadFailed;
    private long channelAccessRevision;
    private ImageButton attachButton;
    private ImageButton voiceButton;
    private ImageButton voiceCancelButton;
    private View audioCallButton;
    private ImageButton videoCallButton;
    private ImageButton moreButton;
    private ImageButton stickerButton;
    private LinearLayout stickerPanel;
    private RecyclerView stickerRecycler;
    private TextView tabStickers;
    private TextView tabEmojis;
    private View emojiContainer;
    private boolean isStickerPanelOpen = false;
    private boolean uploadingCustomSticker;
    private boolean isRecordingVoice;
    private boolean voicePaused;
    private final ActivityResultLauncher<String> voicePermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted && !isRecordingVoice) startVoiceRecording();
                else if (!granted) Toast.makeText(this, R.string.voice_permission_denied, Toast.LENGTH_LONG).show();
            });

    private final ActivityResultLauncher<Intent> stickerMaker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    refreshStickerList();
                    isStickerPanelOpen = true;
                    stickerPanel.setVisibility(View.VISIBLE);
                    tabStickers.performClick();
                    Toast.makeText(this, R.string.sticker_saved, Toast.LENGTH_LONG).show();
                }
            });
    private final ActivityResultLauncher<Intent> wallpaperPicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null && data.getData() != null) {
                    saveConversationWallpaper(data.getData());
                }
            });
    private final ActivityResultLauncher<Intent> attachmentPicker = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null && data.getData() != null) {
                    uploadAndSendAttachment(data.getData());
                }
            });


    private LinearLayout blockedBanner;
    private TextView blockedBannerText;
    private TextView unblockBannerBtn;

    private TextView typingIndicator;
    private TextView chatSubtitle;
    private ChatApi chatApi;
    private ChatCacheRepository chatCache;
    private SharedSocketManager socketManager;
    private ZoloApi zoloApi;
    private long myUserId;
    private boolean isLoadingMore = false;
    private Long oldestMessageId = null;
    private long chatAccountId;
    private long chatSessionGeneration;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    private VoiceNoteRecorder mediaRecorder = null;
    private File voiceFile = null;

    private final Runnable typingStopRunnable = () -> {
        if (socketManager != null) socketManager.sendTyping(conversationId, false);
    };

    public static Intent newIntent(Context context, long conversationId, String convName) {
        return newIntent(context, conversationId, convName, 0, 0);
    }

    public static Intent newIntent(Context context, long conversationId, String convName,
                                   long spaceId) {
        return newIntent(context, conversationId, convName, spaceId, 0);
    }

    public static Intent newIntent(Context context, long conversationId, String convName,
                                   long spaceId, long targetUserId) {
        return new Intent(context, ChatActivity.class)
                .putExtra(EXTRA_CONV_ID, conversationId)
                .putExtra(EXTRA_CONV_NAME, convName)
                .putExtra(EXTRA_SPACE_ID, spaceId)
                .putExtra(EXTRA_TARGET_USER_ID, targetUserId);
    }

    public static Intent forSourceMessage(Context context, long conversationId, String name,
                                          long spaceId, long messageId) {
        return newIntent(context, conversationId, name, spaceId)
                .putExtra(EXTRA_SOURCE_MESSAGE_ID, messageId);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CallActivity.listenForIncoming(this);
        setContentView(R.layout.activity_chat);

        EdgeToEdge.enable(this);
        chatRoot = findViewById(R.id.chatRoot);
        AdaptiveInsets.observe(this, chatRoot);
        ViewCompat.setOnApplyWindowInsetsListener(chatRoot, (v, windowInsets) -> {
            Insets insets = AdaptiveInsets.safe(chatRoot, windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()
                            | WindowInsetsCompat.Type.displayCutout()));
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            previewKeyboardVisible = windowInsets.isVisible(WindowInsetsCompat.Type.ime());
            updatePreviewEmptyState();
            return WindowInsetsCompat.CONSUMED;
        });

        conversationId = getIntent().getLongExtra(EXTRA_CONV_ID, 0);
        convName = getIntent().getStringExtra(EXTRA_CONV_NAME);
        if (convName != null && "null".equalsIgnoreCase(convName.trim())) convName = null;
        defaultConvName = convName != null && !convName.trim().isEmpty()
                ? convName.trim() : getString(R.string.chat_default_title);
        spaceId = getIntent().getLongExtra(EXTRA_SPACE_ID, 0);
        channelCanSend = spaceId <= 0;
        channelAccessKnown = spaceId <= 0;
        sourceMessageId = getIntent().getLongExtra(EXTRA_SOURCE_MESSAGE_ID, 0);
        sourceNavigationActive = sourceMessageId > 0;
        followingLatest = !sourceNavigationActive;
        if (savedInstanceState != null) {
            sourceNavigationActive = sourceMessageId > 0
                    && savedInstanceState.getBoolean("chat.sourceNavigationActive", true);
            followingLatest = !sourceNavigationActive
                    && savedInstanceState.getBoolean("chat.followingLatest", sourceMessageId <= 0);
            isStickerPanelOpen = savedInstanceState.getBoolean("chat.stickerPanelOpen", false);
            restoreCreateGroupDialog = savedInstanceState.getBoolean("chat.createGroupDialogOpen", false);
            restoringCreateGroupSelection = restoreCreateGroupDialog;
            restoreNicknameDialog = savedInstanceState.getBoolean("chat.nicknameDialogOpen", false);
            restoredNicknameDraft = savedInstanceState.getString("chat.nicknameDraft");
            restoredCreateGroupName = savedInstanceState.getString("chat.createGroupName", "");
            long[] restoredIds = savedInstanceState.getLongArray("chat.createGroupMemberIds");
            if (restoredIds != null) restoredCreateGroupMemberIds = restoredIds;
            if (!sourceNavigationActive && !followingLatest) {
                restoredReadingMessageId = savedInstanceState.getLong("chat.readingMessageId", 0);
                restoredReadingOffset = savedInstanceState.getInt("chat.readingOffset", 0);
            }
            activeOtherMemberCount = savedInstanceState.getInt("chat.activeOtherMemberCount", 0);
            long[] readMemberIds = savedInstanceState.getLongArray("chat.memberReadIds");
            long[] readCursors = savedInstanceState.getLongArray("chat.memberReadCursors");
            if (readMemberIds != null && readCursors != null) {
                int count = Math.min(readMemberIds.length, readCursors.length);
                for (int i = 0; i < count; i++) memberReadCursors.put(readMemberIds[i], readCursors[i]);
            }
        }
       uiStateRestorePending = savedInstanceState == null && !sourceNavigationActive;
        targetUserId = getIntent().getLongExtra(EXTRA_TARGET_USER_ID, 0);

        android.content.SharedPreferences sp = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE);
        String savedNick = sp.getString("nick_" + conversationId, null);
        if ((savedNick == null || savedNick.trim().isEmpty() || "null".equalsIgnoreCase(savedNick.trim())) && targetUserId > 0) {
            savedNick = sp.getString("nick_user_" + targetUserId, null);
        }
        if (savedNick != null && !savedNick.trim().isEmpty() && !"null".equalsIgnoreCase(savedNick.trim())) {
            convName = savedNick.trim();
        } else if (convName == null || convName.trim().isEmpty() || "null".equalsIgnoreCase(convName.trim())) {
            convName = defaultConvName != null && !defaultConvName.isEmpty() && !"null".equalsIgnoreCase(defaultConvName)
                    ? defaultConvName : getString(R.string.chat_default_title);
        }

        TextView title = findViewById(R.id.chatTitle);
        title.setText(convName != null && !convName.isEmpty() ? convName
                : getString(R.string.chat_default_title));
        chatSubtitle = findViewById(R.id.chatSubtitle);

        ImageButton backBtn = findViewById(R.id.chatBackButton);
        backBtn.setOnClickListener(v -> finish());

        moreButton = findViewById(R.id.chatMoreButton);
        if (moreButton != null) {
            moreButton.setOnClickListener(v -> showMoreOptionsBottomSheet());
        }

        blockedBanner = findViewById(R.id.chatBlockedBanner);
        blockedBannerText = findViewById(R.id.chatBlockedText);
        unblockBannerBtn = findViewById(R.id.chatUnblockBtn);
        if (unblockBannerBtn != null) {
            unblockBannerBtn.setOnClickListener(v -> unblockMessages());
        }

        typingIndicator = findViewById(R.id.chatTypingIndicator);
        recyclerView = findViewById(R.id.chatRecycler);
        wallpaperView = findViewById(R.id.chatWallpaper);
        wallpaperScrim = findViewById(R.id.chatWallpaperScrim);
        inputField = findViewById(R.id.chatInput);
        // Drafts are restored explicitly after checking the history session.
        inputField.setSaveEnabled(false);
        sendButton = findViewById(R.id.chatSendButton);
        attachButton = findViewById(R.id.chatAttachButton);
        voiceButton = findViewById(R.id.chatVoiceButton);
        voiceCancelButton = findViewById(R.id.chatVoiceCancelButton);
        stickerButton = findViewById(R.id.chatStickerButton);
        stickerPanel = findViewById(R.id.chatStickerPanel);
        stickerRecycler = findViewById(R.id.chatStickerRecycler);
        tabStickers = findViewById(R.id.tabStickers);
        tabEmojis = findViewById(R.id.tabEmojis);
        emojiContainer = findViewById(R.id.chatEmojiContainer);

        if (voiceCancelButton != null) voiceCancelButton.setOnClickListener(v -> cancelVoiceRecording());
        audioCallButton = findViewById(R.id.chatAudioCallButton);
        videoCallButton = findViewById(R.id.chatVideoCallButton);
        if (spaceId > 0 && videoCallButton != null) {
            videoCallButton.setContentDescription(getString(R.string.unispace_video_call));
        }

        // Set avatar initial from name
        TextView avatarView = findViewById(R.id.chatAvatarText);
        if (avatarView != null && convName != null && !convName.isEmpty()) {
            avatarView.setText(String.valueOf(convName.charAt(0)).toUpperCase());
        }

        zoloApi = ZoloApi.get(this);
        if (savedInstanceState != null && HistoryPinState.sessionKey(zoloApi.getAccessToken())
                .equals(savedInstanceState.getString("chat.historySession"))) {
            inputField.setText(savedInstanceState.getString(STATE_DRAFT, ""));
            int length = inputField.length();
            int cursorStart = Math.min(length, Math.max(0,
                    savedInstanceState.getInt("chat.draftCursorStart", length)));
            int cursorEnd = Math.min(length, Math.max(0,
                    savedInstanceState.getInt("chat.draftCursorEnd", cursorStart)));
            inputField.setSelection(Math.min(cursorStart, cursorEnd), Math.max(cursorStart, cursorEnd));
        }
        inputField.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (uiStateRestorePending) draftEditedDuringRestore = true;
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        String baseUrl = UiUtils.apiUrl(this);
        chatApi = new ChatApi(baseUrl, zoloApi);
        chatCache = new ChatCacheRepository(this, zoloApi.getAccessToken());
        chatAccountId = chatCache.accountId();
        chatSessionGeneration = zoloApi.sessionGeneration();
       if (uiStateRestorePending && chatCache.isAvailable()) restoreConversationUiState();
       else uiStateRestorePending = false;

        connectivityManager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(@NonNull Network network) { drainPendingMessages(); }
        };
        if (connectivityManager != null) connectivityManager.registerDefaultNetworkCallback(networkCallback);

        myUserId = extractUserIdFromToken(zoloApi.getAccessToken());

        adapter = new MessageAdapter(this, myUserId, baseUrl, message -> {
            if (spaceId <= 0 || message.id <= 0 || message.deleted || !"TEXT".equals(message.type)) return;
            new AlertDialog.Builder(this)
                    .setTitle(R.string.collab_message_actions)
                    .setItems(new String[]{getString(R.string.collab_create_task_from_message)}, (dialog, which) ->
                            startActivity(CollaborationActivity.forMessage(
                                    this, spaceId, message.id)))
                    .setNegativeButton(R.string.collab_close, null)
                    .show();
        }, this::deliverSticker, this::retryFailedOutbox);
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(sourceMessageId <= 0);
        recyclerView.setLayoutManager(layoutManager);
        adapter.setStateRestorationPolicy(RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY);
        recyclerView.setAdapter(adapter);
        if (chatCache.isAvailable()) {
            chatCache.observeMessages(conversationId).observe(this, this::renderCachedMessages);
        }
        findViewById(R.id.historyPinButton).setOnClickListener(v ->
                startActivity(new Intent(this, HistoryPinActivity.class)));
        HistoryPinState.changes.observe(this, ignored -> {
            if (!isCurrentChatSession()) { finish(); return; }
            findViewById(R.id.historyPinButton).setVisibility(
                    HistoryPinState.locked(this, zoloApi.getAccessToken()) ? View.VISIBLE : View.GONE);
            loadInitialMessages();
        });
        adapter.registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { updatePreviewEmptyState(); }
            @Override public void onItemRangeInserted(int start, int count) { updatePreviewEmptyState(); }
            @Override public void onItemRangeRemoved(int start, int count) { updatePreviewEmptyState(); }
        });

        recyclerView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (restoredReadingMessageId > 0 && !sourceNavigationActive && !followingLatest) {
                restoreReadingAnchor();
                return;
            }
            if (bottom - top < oldBottom - oldTop && adapter != null && adapter.getItemCount() > 0) {
                // Insets/keyboard changes can arrive after the Room observer requested a
                // source position. Recheck the current navigation mode in the posted work.
                recyclerView.post(() -> {
                    if (isFinishing() || isDestroyed() || userScrolling) return;
                    if (sourceNavigationActive) positionSourceMessage();
                    else if (followingLatest && adapter.getItemCount() > 0) {
                        recyclerView.scrollToPosition(adapter.getItemCount() - 1);
                    }
                });
            }
        });

        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    // Leave source mode only in response to a real user gesture, not
                    // a programmatic scroll or a layout/Room update.
                    sourceNavigationActive = false;
                    restoredReadingMessageId = 0;
                    userScrolling = true;
                    followingLatest = false;
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE && userScrolling) {
                    followingLatest = !rv.canScrollVertically(1);
                    userScrolling = false;
                    if (followingLatest) markReadIfActivelyViewing(adapter.newestServerMessageId());
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (userScrolling && dy != 0) followingLatest = !rv.canScrollVertically(1);
                if (dy < 0 && !sourceNavigationActive && !isLoadingMore && !rv.canScrollVertically(-1)) {
                    loadMoreMessages();
                }
            }
        });

        inputField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if ("/".contentEquals(s) && !quickReplyPickerOpen) {
                    inputField.post(ChatActivity.this::showQuickReplyPicker);
                }
                if (socketManager != null) {
                    if (s.length() > 0) {
                        socketManager.sendTyping(conversationId, true);
                        inputField.removeCallbacks(typingStopRunnable);
                        inputField.postDelayed(typingStopRunnable, 2500);
                    } else {
                        socketManager.sendTyping(conversationId, false);
                    }
                }
            }
        });

        sendButton.setOnClickListener(v -> sendMessage());
        inputField.setOnEditorActionListener((view, actionId, event) -> {
            if (!SettingsPreferences.get(this, SettingsPreferences.SEND_WITH_ENTER, false)) return false;
            // Vietnamese and other IMEs keep a composing span while they are still
            // resolving accents.  Never treat that intermediate state as Send.
            if (BaseInputConnection.getComposingSpanStart(inputField.getText()) >= 0) return false;
            // Do not consume hardware key events: Vietnamese keyboard layouts may
            // use them while committing an accented character. The on-screen IME
            // delivers its explicit Send action with a null KeyEvent.
            if (event == null && actionId == EditorInfo.IME_ACTION_SEND) {
                sendMessage();
                return true;
            }
            return false;
        });

        if (attachButton != null) {
            attachButton.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setItems(new String[]{getString(R.string.location_attach_file), getString(R.string.location_current)},
                            (dialog, which) -> { if (which == 0) pickAttachment(); else requestChatLocation(); })
                    .show());
        }

        if (voiceButton != null) {
            voiceButton.setOnClickListener(v -> toggleVoiceRecording());
        }

        setupStickerPicker();
        if (isStickerPanelOpen && stickerPanel != null) {
            stickerPanel.setVisibility(View.VISIBLE);
            boolean emojiPanelOpen = savedInstanceState != null
                    && savedInstanceState.getBoolean("chat.emojiPanelOpen", false);
            if (emojiPanelOpen && tabEmojis != null) tabEmojis.performClick();
            else if (tabStickers != null) tabStickers.performClick();
        }

        if (audioCallButton != null) {
            audioCallButton.setOnClickListener(v -> {
                if (!channelCanSend) { Toast.makeText(this, channelBlockedRes(), Toast.LENGTH_SHORT).show(); return; }
                if (isBlockedByMe || isBlockedByOther) {
                    Toast.makeText(this, R.string.chat_messages_blocked, Toast.LENGTH_SHORT).show();
                    return;
                }
                startActivity(CallActivity.newIntent(this, conversationId, 0, convName, "AUDIO", false, 0));
            });
        }

        if (videoCallButton != null) {
            videoCallButton.setOnClickListener(v -> {
                if (!channelCanSend) { Toast.makeText(this, channelBlockedRes(), Toast.LENGTH_SHORT).show(); return; }
                if (isBlockedByMe || isBlockedByOther) {
                    Toast.makeText(this, R.string.chat_messages_blocked, Toast.LENGTH_SHORT).show();
                    return;
                }
                startActivity(CallActivity.newIntent(this, conversationId, 0, convName, "VIDEO", false, 0));
            });
        }

        loadInitialMessages();
        fetchConversationDetails();
        applySavedBackground();
        if (restoreCreateGroupDialog) {
            restoreCreateGroupDialog = false;
            createGroupDialogRequested = true;
            showCreateGroupWithPersonDialog();
        }
        if (restoreNicknameDialog) {
            restoreNicknameDialog = false;
            showChangeNicknameDialog(restoredNicknameDraft);
        }
    }

    private void setupStickerPicker() {
        if (stickerButton == null || stickerPanel == null) return;
        stickerButton.setOnClickListener(v -> {
            isStickerPanelOpen = !isStickerPanelOpen;
            stickerPanel.setVisibility(isStickerPanelOpen ? View.VISIBLE : View.GONE);
        });

        if (tabStickers != null && tabEmojis != null) {
            tabStickers.setOnClickListener(v -> {
                if (stickerRecycler != null) stickerRecycler.setVisibility(View.VISIBLE);
                if (emojiContainer != null) emojiContainer.setVisibility(View.GONE);
                tabStickers.setTextColor(ContextCompat.getColor(this, R.color.zolo_primary));
                tabEmojis.setTextColor(ContextCompat.getColor(this, R.color.zolo_text_secondary));
            });
            tabEmojis.setOnClickListener(v -> {
                if (stickerRecycler != null) stickerRecycler.setVisibility(View.GONE);
                if (emojiContainer != null) emojiContainer.setVisibility(View.VISIBLE);
                tabEmojis.setTextColor(ContextCompat.getColor(this, R.color.zolo_primary));
                tabStickers.setTextColor(ContextCompat.getColor(this, R.color.zolo_text_secondary));
            });
        }

        findViewById(R.id.createStickerButton).setOnClickListener(view -> {
            if (myUserId > 0 && myUserId == LocalStickerStore.currentOwner(this)) {
                stickerMaker.launch(StickerMakerActivity.newIntent(this, myUserId));
            } else Toast.makeText(this, R.string.sticker_session_changed, Toast.LENGTH_LONG).show();
        });
        refreshStickerList();

        RecyclerView emojiGrid = findViewById(R.id.quickEmojiGrid);
        com.google.android.material.chip.ChipGroup filters = findViewById(R.id.quickEmojiFilters);
        TextView status = findViewById(R.id.quickEmojiStatus);
        try {
            ZaloEmojiCatalog catalog = ZaloEmojiCatalog.get(this);
            ZaloEmojiPickerAdapter emojiAdapter = new ZaloEmojiPickerAdapter(catalog,
                    entry -> ZaloEmojiRenderer.insert(inputField, entry));
            int widthDp = (int) (getResources().getDisplayMetrics().widthPixels
                    / getResources().getDisplayMetrics().density);
            emojiGrid.setLayoutManager(new GridLayoutManager(this, Math.max(4, (widthDp - 16) / 48)));
            emojiGrid.setAdapter(emojiAdapter);
            status.setText(getString(R.string.quick_emoji_count, catalog.entries("all").size()));
            filters.setOnCheckedStateChangeListener((group, ids) -> {
                if (ids.isEmpty()) return;
                int id = ids.get(0);
                String category = id == R.id.quickEmojiFaces ? "faces"
                        : id == R.id.quickEmojiHands ? "hands"
                        : id == R.id.quickEmojiObjects ? "objects" : "all";
                emojiAdapter.showGroup(category);
                emojiGrid.scrollToPosition(0);
                status.setText(getString(R.string.quick_emoji_count, emojiAdapter.getItemCount()));
            });
        } catch (IOException unavailable) {
            status.setText(R.string.quick_emoji_unavailable);
        }
    }

    private void refreshStickerList() {
        if (stickerRecycler == null) return;
        stickerRecycler.setLayoutManager(new GridLayoutManager(this, 4));
        List<String> files = new ArrayList<>();
        try {
            if (myUserId > 0 && myUserId == LocalStickerStore.currentOwner(this)) {
                for (String id : new LocalStickerStore(this, myUserId).list()) files.add("custom:" + id);
            }
            String[] bundled = getAssets().list("stickers");
            if (bundled != null) for (String name : bundled) {
                if (name.endsWith(".png") || name.endsWith(".webp")) files.add(name);
            }
        } catch (IOException unavailable) {
            Toast.makeText(this, R.string.sticker_save_failed, Toast.LENGTH_SHORT).show();
        }
        stickerRecycler.setAdapter(new StickerAdapter(this, files, name -> {
            if (name.startsWith("custom:")) uploadAndSendCustomSticker(name.substring(7));
            else sendSticker(name);
            isStickerPanelOpen = false;
            stickerPanel.setVisibility(View.GONE);
        }, myUserId, id -> new AlertDialog.Builder(this)
                .setTitle(R.string.sticker_remove).setMessage(R.string.sticker_remove_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.sticker_remove, (dialog, which) -> {
                    try {
                        if (myUserId != LocalStickerStore.currentOwner(this)) return;
                        new LocalStickerStore(this, myUserId).delete(id);
                        refreshStickerList();
                    } catch (IOException error) { Toast.makeText(this, R.string.sticker_save_failed, Toast.LENGTH_SHORT).show(); }
                }).show()));
    }

    private void uploadAndSendCustomSticker(String id) {
        if (!channelCanSend) { Toast.makeText(this, channelBlockedRes(), Toast.LENGTH_SHORT).show(); return; }
        if (uploadingCustomSticker) { Toast.makeText(this, R.string.sticker_send_wait, Toast.LENGTH_SHORT).show(); return; }
        if (myUserId != LocalStickerStore.currentOwner(this)) return;
        uploadingCustomSticker = true;
        Toast.makeText(this, R.string.sticker_send_wait, Toast.LENGTH_SHORT).show();
        MEDIA_EXECUTOR.execute(() -> {
            try {
                // Reuse TV1's authenticated request to refresh an expired session before multipart upload.
                zoloApi.me();
                if (myUserId != LocalStickerStore.currentOwner(this)) throw new IOException("Session changed");
                File file = new LocalStickerStore(this, myUserId).file(id);
                JSONObject upload = chatApi.uploadMedia(file, "IMAGE");
                String publicUrl = upload.getString("publicUrl");
                long attachmentId = upload.getLong("id");
                Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
                runOnUiThread(() -> {
                    uploadingCustomSticker = false;
                    if (isFinishing() || isDestroyed() || myUserId != LocalStickerStore.currentOwner(this)) return;
                    if (bitmap != null && adapter.attachmentHeaders(adapter.resolveUrl(publicUrl)).isEmpty()) {
                        BITMAP_CACHE.put(adapter.resolveUrl(publicUrl), bitmap);
                    }
                    ChatApi.MessageDto message = new ChatApi.MessageDto();
                    message.id = -System.currentTimeMillis(); message.conversationId = conversationId;
                    message.senderId = myUserId; message.senderName = getString(R.string.chat_me); message.type = "STICKER";
                    message.content = publicUrl; message.attachmentId = attachmentId;
                    message.clientMessageId = UUID.randomUUID().toString();
                    message.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());
                    deliverSticker(message);
                    scrollToLatestAfterSend();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    uploadingCustomSticker = false;
                    if (!isFinishing() && !isDestroyed()) Toast.makeText(this, R.string.sticker_send_failed, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void sendSticker(String stickerFileName) {
        String stickerUrl = "/uploads/stickers/" + stickerFileName;
        String clientId = UUID.randomUUID().toString();

        ChatApi.MessageDto opt = new ChatApi.MessageDto();
        opt.id = -System.currentTimeMillis();
        opt.conversationId = conversationId;
        opt.senderId = myUserId;
        opt.senderName = getString(R.string.chat_me);
        opt.content = stickerUrl;
        opt.type = "STICKER";
        opt.clientMessageId = clientId;
        opt.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());

        deliverSticker(opt);
        scrollToLatestAfterSend();
    }

    private void deliverSticker(ChatApi.MessageDto pending) {
        if (!isCurrentChatSession() || !channelCanSend
                || myUserId != LocalStickerStore.currentOwner(this)) {
            Toast.makeText(this, R.string.chat_sticker_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        ZoloApi.Session sendSession = zoloApi.sessionFor(chatAccountId, chatSessionGeneration);
        if (sendSession == null) return;
        if ("pending".equals(pending.deliveryState)) return;
        pending.deliveryState = "pending";
        int attempt = ++pending.deliveryAttempt;
        adapter.addMessage(pending);
        Consumer<JSONObject> result = reply -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !isCurrentChatSession()
                    || attempt != pending.deliveryAttempt) return;
            try {
                if (reply.optBoolean("success")) {
                    ChatApi.MessageDto confirmed = ChatApi.MessageDto.from(
                            reply.getJSONObject("data").getJSONObject("message"));
                    ChatCacheRepository.IO.execute(() -> persistConfirmedMessage(confirmed));
                    return;
                }
            } catch (JSONException ignored) {
                // An invalid confirmation keeps the same retry ID.
            }
            pending.deliveryState = "failed";
            adapter.addMessage(pending);
        });
        if (socketManager != null && socketManager.isConnected()) {
            try {
                JSONObject payload = new JSONObject().put("conversationId", conversationId).put("content", pending.content)
                        .put("clientMessageId", pending.clientMessageId).put("type", "STICKER");
                if (pending.attachmentId != null) payload.put("attachmentId", pending.attachmentId);
                socketManager.sendMessageConfirmed(payload, result);
            } catch (JSONException error) {
                pending.deliveryState = "failed";
                adapter.addMessage(pending);
            }
        } else {
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    ChatApi.MessageDto confirmed = chatApi.sendMessage(sendSession, conversationId,
                            pending.content, pending.clientMessageId, null, "STICKER", pending.attachmentId);
                    if (!zoloApi.isSessionCurrent(sendSession)) return;
                    persistConfirmedMessage(confirmed);
                } catch (Exception error) {
                    result.accept(new JSONObject());
                }
            });
        }
    }
    private void showMoreOptionsBottomSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_chat_more, null);
        dialog.setContentView(view);

        TextView avatarText = view.findViewById(R.id.dialogChatAvatar);
        TextView titleText = view.findViewById(R.id.dialogChatTitle);
        String validTitle = convName != null && !convName.isEmpty() && !"null".equalsIgnoreCase(convName) ? convName : getString(R.string.chat_default_conversation);
        titleText.setText(validTitle);
        avatarText.setText(String.valueOf(validTitle.charAt(0)).toUpperCase());

        View profileAction = view.findViewById(R.id.chatActionProfile);
        View nicknameAction = view.findViewById(R.id.chatActionNickname);
        View createGroupAction = view.findViewById(R.id.chatActionCreateGroup);
        View bgAction = view.findViewById(R.id.chatActionBackground);
        View bubbleAction = view.findViewById(R.id.chatActionBubble);
        bubbleAction.setVisibility(Build.VERSION.SDK_INT >= 29 ? View.VISIBLE : View.GONE);
        bubbleAction.setOnClickListener(v -> {
            dialog.dismiss();
            if (!SettingsPreferences.get(this, SettingsPreferences.BUBBLE_CHAT, true)) {
                Toast.makeText(this, R.string.chat_bubble_disabled, Toast.LENGTH_LONG).show();
                return;
            }
            ChatBubbleManager.show(this, conversationId, convName, spaceId, targetUserId,
                    myUserId, isDirectConversation);
        });
        View blockMsgAction = view.findViewById(R.id.chatActionBlockMessages);
        TextView blockMsgText = view.findViewById(R.id.chatBlockMessagesText);
        ImageView blockMsgIcon = view.findViewById(R.id.chatBlockMessagesIcon);
        View blockUserAction = view.findViewById(R.id.chatActionBlockUser);
        blockMsgAction.setVisibility(isDirectConversation ? View.VISIBLE : View.GONE);
        blockUserAction.setVisibility(isDirectConversation ? View.VISIBLE : View.GONE);
        if (createGroupAction != null) {
            createGroupAction.setVisibility(isDirectConversation && targetUserId > 0 ? View.VISIBLE : View.GONE);
            createGroupAction.setOnClickListener(v -> {
                dialog.dismiss();
                showCreateGroupWithPersonDialog();
            });
        }

        if (isBlockedByMe) {
            blockMsgText.setText(R.string.chat_unblock_messages);
            blockMsgText.setTextColor(ContextCompat.getColor(this, R.color.zolo_primary));
            blockMsgIcon.setColorFilter(ContextCompat.getColor(this, R.color.zolo_primary));
        } else {
            blockMsgText.setText(R.string.chat_block_messages);
            blockMsgText.setTextColor(getColor(R.color.zolo_warning_text));
            blockMsgIcon.setColorFilter(getColor(R.color.zolo_warning_text));
        }

        profileAction.setOnClickListener(v -> {
            dialog.dismiss();
            if (targetUserId > 0) {
                startActivity(UserProfileActivity.newIntent(this, targetUserId));
            } else {
                Toast.makeText(this, R.string.chat_user_unknown, Toast.LENGTH_SHORT).show();
            }
        });

        if (nicknameAction != null) {
            nicknameAction.setOnClickListener(v -> {
                dialog.dismiss();
                showChangeNicknameDialog();
            });
        }

        bgAction.setOnClickListener(v -> {
            dialog.dismiss();
            showThemePickerDialog();
        });

        blockMsgAction.setOnClickListener(v -> {
            dialog.dismiss();
            if (targetUserId <= 0) {
                Toast.makeText(this, R.string.chat_block_target_missing, Toast.LENGTH_SHORT).show();
                return;
            }
            if (isBlockedByMe) {
                unblockMessages();
            } else {
                showBlockMessagesConfirmDialog();
            }
        });

        blockUserAction.setOnClickListener(v -> {
            dialog.dismiss();
            if (targetUserId <= 0) {
                Toast.makeText(this, R.string.chat_block_target_missing, Toast.LENGTH_SHORT).show();
                return;
            }
            showBlockUserConfirmDialog();
        });

        dialog.show();
    }

    private void showChangeNicknameDialog() {
        showChangeNicknameDialog(null);
    }

    private void showChangeNicknameDialog(String restoredDraft) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint(R.string.chat_nickname_hint);
        String current = convName != null ? convName : "";
        input.setText(restoredDraft == null ? current : restoredDraft);
        input.setSelection(input.getText().length());
        activeNicknameInput = input;

        FrameLayout container = new FrameLayout(this);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int margin = (int) (22 * getResources().getDisplayMetrics().density);
        params.leftMargin = margin;
        params.rightMargin = margin;
        params.topMargin = margin / 3;
        params.bottomMargin = margin / 3;
        input.setLayoutParams(params);
        container.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.chat_nickname_title)
                .setMessage(R.string.chat_nickname_message)
                .setView(container)
                .setPositiveButton(R.string.action_save, (d, which) -> {
                    String newNick = input.getText().toString().trim();
                    if (newNick.isEmpty() || newNick.equalsIgnoreCase(defaultConvName)) {
                        resetNickname();
                    } else {
                        convName = newNick;
                        updateChatTitleAndAvatar(convName);
                        if (adapter != null && isDirectConversation) {
                            adapter.setDirectNickname(targetUserId, newNick);
                        }

                        android.content.SharedPreferences.Editor editor = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE).edit();
                        editor.putString("nick_" + conversationId, newNick);
                        if (targetUserId > 0) editor.putString("nick_user_" + targetUserId, newNick);
                        editor.apply();

                        if (targetUserId > 0) {
                            ZoloApi.IO.execute(() -> {
                                try {
                                    zoloApi.updateFriendPreferences(targetUserId,
                                            new ZoloApi.FriendPreferencesUpdate(newNick, null, false));
                                } catch (Exception ignored) {}
                            });
                        }
                        String targetLabel = (defaultConvName != null && !defaultConvName.trim().isEmpty())
                                ? defaultConvName.trim() : getString(R.string.chat_member);
                        sendNicknameNotice("Đã đặt biệt danh cho " + targetLabel + " thành \"" + newNick + "\"");
                        Toast.makeText(this, R.string.chat_nickname_saved, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton(R.string.chat_nickname_clear, (d, which) -> resetNickname())
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.setOnDismissListener(ignored -> {
            activeNicknameInput = null;
            restoredNicknameDraft = null;
        });
        dialog.show();
    }

    private void resetNickname() {
        android.content.SharedPreferences.Editor editor = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE).edit();
        editor.remove("nick_" + conversationId);
        if (targetUserId > 0) editor.remove("nick_user_" + targetUserId);
        editor.apply();

        if (defaultConvName != null && !defaultConvName.trim().isEmpty() && !"null".equalsIgnoreCase(defaultConvName.trim())) {
            convName = defaultConvName;
        } else {
            convName = getString(R.string.chat_default_title);
        }
        updateChatTitleAndAvatar(convName);
        if (adapter != null && isDirectConversation) {
            adapter.setDirectNickname(targetUserId, null);
        }

        if (targetUserId > 0) {
            ZoloApi.IO.execute(() -> {
                try {
                    zoloApi.updateFriendPreferences(targetUserId,
                            new ZoloApi.FriendPreferencesUpdate(null, null, false));
                    ChatApi chatApi = new ChatApi(UiUtils.apiUrl(this), zoloApi);
                    ChatApi.ConversationDto conv = chatApi.getConversation(conversationId);
                    if (conv != null && !conv.otherMembers.isEmpty()) {
                        String realName = conv.otherMembers.get(0).displayName;
                        if (realName != null && !realName.trim().isEmpty() && !"null".equalsIgnoreCase(realName.trim())) {
                            defaultConvName = realName.trim();
                            convName = realName.trim();
                            runOnUiThread(() -> updateChatTitleAndAvatar(realName.trim()));
                        }
                    }
                } catch (Exception ignored) {}
            });
        }
        String targetLabel = (defaultConvName != null && !defaultConvName.trim().isEmpty())
                ? defaultConvName.trim() : getString(R.string.chat_member);
        sendNicknameNotice("Đã xóa biệt danh của " + targetLabel);
        Toast.makeText(this, R.string.chat_nickname_reset, Toast.LENGTH_SHORT).show();
    }

    private void sendNicknameNotice(String text) {
        if (!channelCanSend || isBlockedByMe || isBlockedByOther || conversationId <= 0) return;
        String clientId = UUID.randomUUID().toString();
        ChatApi.MessageDto opt = new ChatApi.MessageDto();
        opt.id = -System.currentTimeMillis();
        opt.conversationId = conversationId;
        opt.senderId = myUserId;
        opt.senderName = getSharedPreferences("zolo_profile", MODE_PRIVATE).getString("name", getString(R.string.chat_user));
        opt.content = text;
        opt.type = "TEXT";
        opt.clientMessageId = clientId;
        opt.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());
        opt.deliveryState = "pending";
        if (adapter != null) {
            adapter.addMessage(opt);
            recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
        }
        if (socketManager != null && socketManager.isConnected()) {
            socketManager.sendMessage(conversationId, text, clientId, null, "TEXT", null);
        } else {
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    ChatApi.MessageDto msg = chatApi.sendMessage(conversationId, text, clientId, null, "TEXT", null);
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed() && adapter != null) adapter.addMessage(msg);
                    });
                } catch (Exception ignored) {}
            });
        }
    }

    private void updateChatTitleAndAvatar(String name) {
        if (name == null || name.trim().isEmpty() || "null".equalsIgnoreCase(name.trim())) {
            name = defaultConvName != null && !defaultConvName.trim().isEmpty() && !"null".equalsIgnoreCase(defaultConvName.trim())
                    ? defaultConvName : getString(R.string.chat_default_title);
        }
        TextView title = findViewById(R.id.chatTitle);
        if (title != null) title.setText(name);
        TextView avatar = findViewById(R.id.chatAvatarText);
        if (avatar != null && name != null && !name.isEmpty()) {
            avatar.setText(String.valueOf(name.charAt(0)).toUpperCase());
        }
    }

    private void showCreateGroupWithPersonDialog() {
        if (targetUserId <= 0) {
            Toast.makeText(this, R.string.chat_member_unknown, Toast.LENGTH_SHORT).show();
            return;
        }
        createGroupDialogRequested = true;

        ZoloApi.IO.execute(() -> {
            try {
                java.util.List<ZoloApi.UserDto> friends = zoloApi.friends();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    openCreateGroupDialogWithFriends(friends);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, R.string.chat_friends_load_failed, Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void openCreateGroupDialogWithFriends(java.util.List<ZoloApi.UserDto> friends) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_create_group, null);
        EditText groupNameInput = dialogView.findViewById(R.id.createGroupNameInput);
        com.google.android.material.textfield.TextInputLayout groupNameLayout =
                dialogView.findViewById(R.id.createGroupNameLayout);
        TextView formError = dialogView.findViewById(R.id.createGroupFormError);
        TextView membersError = dialogView.findViewById(R.id.createGroupMembersError);
        com.google.android.material.chip.ChipGroup chipGroup = dialogView.findViewById(R.id.createGroupSelectedChips);
        RecyclerView memberList = dialogView.findViewById(R.id.createGroupFriendList);

        java.util.Set<Long> selectedIds = new java.util.HashSet<>();
        if (restoringCreateGroupSelection) {
            java.util.Set<Long> restoredIds = new java.util.HashSet<>();
            for (long memberId : restoredCreateGroupMemberIds) restoredIds.add(memberId);
            if (restoredIds.contains(targetUserId)) selectedIds.add(targetUserId);
            for (ZoloApi.UserDto user : friends) {
                if (restoredIds.contains(user.id)) selectedIds.add(user.id);
            }
        } else {
            selectedIds.add(targetUserId);
        }
        restoringCreateGroupSelection = false;
        activeCreateGroupNameInput = groupNameInput;
        activeCreateGroupMemberIds = selectedIds;
        groupNameInput.setText(restoredCreateGroupName);

        String targetName = convName != null && !convName.isEmpty() && !"null".equalsIgnoreCase(convName) ? convName : getString(R.string.chat_member);
        if (selectedIds.contains(targetUserId)) {
            com.google.android.material.chip.Chip currentPersonChip = new com.google.android.material.chip.Chip(this);
            currentPersonChip.setTag(targetUserId);
            currentPersonChip.setText(targetName);
            currentPersonChip.setCloseIconVisible(true);
            currentPersonChip.setOnCloseIconClickListener(v -> {
                chipGroup.removeView(currentPersonChip);
                selectedIds.remove(targetUserId);
            });
            chipGroup.addView(currentPersonChip);
        }

        for (ZoloApi.UserDto user : friends) {
            if (user.id == targetUserId || !selectedIds.contains(user.id)) continue;
            com.google.android.material.chip.Chip chip = new com.google.android.material.chip.Chip(this);
            chip.setTag(user.id);
            chip.setText(user.displayName != null && !user.displayName.isEmpty() ? user.displayName : user.username);
            chip.setCloseIconVisible(true);
            chip.setOnCloseIconClickListener(v -> {
                chipGroup.removeView(chip);
                selectedIds.remove(user.id);
            });
            chipGroup.addView(chip);
        }

        ConversationListActivity.GroupMemberAdapter memberAdapter =
                new ConversationListActivity.GroupMemberAdapter(friends, selectedIds,
                        (user, selected) -> {
                            if (selected) {
                                selectedIds.add(user.id);
                                com.google.android.material.chip.Chip chip = new com.google.android.material.chip.Chip(this);
                                chip.setTag(user.id);
                                String chipName = user.displayName != null && !user.displayName.isEmpty() ? user.displayName : user.username;
                                chip.setText(chipName);
                                chip.setCloseIconVisible(true);
                                chip.setOnCloseIconClickListener(v -> {
                                    chipGroup.removeView(chip);
                                    selectedIds.remove(user.id);
                                });
                                chipGroup.addView(chip);
                            } else {
                                selectedIds.remove(user.id);
                                for (int i = 0; i < chipGroup.getChildCount(); i++) {
                                    View child = chipGroup.getChildAt(i);
                                    if (child instanceof com.google.android.material.chip.Chip && user.id == (Long) child.getTag()) {
                                        chipGroup.removeView(child);
                                        break;
                                    }
                                }
                            }
                        });

        memberList.setLayoutManager(new LinearLayoutManager(this));
        memberList.setAdapter(memberAdapter);

        AlertDialog dialog = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.chat_create_group_with, targetName))
                .setView(dialogView)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.chat_create_group, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String groupName = groupNameInput.getText() == null ? "" : groupNameInput.getText().toString().trim();
            groupNameLayout.setError(null);
            formError.setVisibility(View.GONE);
            membersError.setVisibility(View.GONE);
            if (groupName.isEmpty()) {
                groupNameLayout.setError(getString(R.string.group_name_required));
                groupNameInput.requestFocus();
                return;
            }
            if (selectedIds.size() < 2) {
                membersError.setText(R.string.chat_group_extra_member_required);
                membersError.setVisibility(View.VISIBLE);
                memberList.requestFocus();
                return;
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            createGroupFromChat(groupName, new java.util.ArrayList<>(selectedIds), error -> {
                if (isFinishing() || isDestroyed() || !dialog.isShowing()) return;
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                formError.setText(getString(R.string.group_create_failed, error));
                formError.setVisibility(View.VISIBLE);
            }, () -> {
                if (isFinishing() || isDestroyed()) return;
                dialog.dismiss();
                finish();
            });
        }));
        dialog.setOnDismissListener(ignored -> {
            activeCreateGroupNameInput = null;
            activeCreateGroupMemberIds = null;
            createGroupDialogRequested = false;
            restoredCreateGroupName = "";
            restoredCreateGroupMemberIds = new long[0];
        });
        dialog.show();
    }

    private void createGroupFromChat(String groupName, java.util.List<Long> memberIds,
                                     java.util.function.Consumer<String> onError, Runnable onSuccess) {
        ZoloApi.IO.execute(() -> {
            try {
                ChatApi chatApi = new ChatApi(UiUtils.apiUrl(this), zoloApi);
                ChatApi.ConversationDto conv = chatApi.createGroup(groupName, memberIds);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    startActivity(UniSpaceActivity.newIntent(this, conv.spaceId));
                    onSuccess.run();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    String message = e.getMessage();
                    onError.accept(message == null || message.trim().isEmpty()
                            ? getString(R.string.us_error_generic) : message);
                });
            }
        });
    }

    static final class ChatTheme {
        final int nameRes;
        final int bgColor;
        final int bubbleColor;
        ChatTheme(int nameRes, int bgColor, int bubbleColor) {
            this.nameRes = nameRes;
            this.bgColor = bgColor;
            this.bubbleColor = bubbleColor;
        }
    }

    private static final ChatTheme[] CHAT_THEMES = new ChatTheme[]{
            new ChatTheme(R.string.chat_theme_default, 0, Color.parseColor("#4F46E5")),
            new ChatTheme(R.string.chat_theme_pink, Color.parseColor("#FCE4EC"), Color.parseColor("#E91E63")),
            new ChatTheme(R.string.chat_theme_blue, Color.parseColor("#E1F5FE"), Color.parseColor("#0288D1")),
            new ChatTheme(R.string.chat_theme_purple, Color.parseColor("#F3E5F5"), Color.parseColor("#7E57C2")),
            new ChatTheme(R.string.chat_theme_mint, Color.parseColor("#E8F5E9"), Color.parseColor("#2E7D32")),
            new ChatTheme(R.string.chat_theme_orange, Color.parseColor("#FFF3E0"), Color.parseColor("#FF6F00")),
            new ChatTheme(R.string.chat_theme_black, Color.parseColor("#181A20"), Color.parseColor("#374151")),
    };

    private void showThemePickerDialog() {
        String[] titles = new String[CHAT_THEMES.length + 2];
        for (int i = 0; i < CHAT_THEMES.length; i++) titles[i] = getString(CHAT_THEMES[i].nameRes);
        titles[CHAT_THEMES.length] = getString(R.string.chat_wallpaper_choose);
        titles[CHAT_THEMES.length + 1] = getString(R.string.chat_wallpaper_reset);

        new AlertDialog.Builder(this)
                .setTitle(R.string.chat_theme_title)
                .setItems(titles, (dialog, which) -> {
                    if (which == CHAT_THEMES.length) {
                        pickConversationWallpaper();
                        return;
                    }
                    if (which == CHAT_THEMES.length + 1) {
                        clearConversationWallpaper();
                        return;
                    }
                    ChatTheme selected = CHAT_THEMES[which];
                    getSharedPreferences("zolo_chat_theme", MODE_PRIVATE)
                            .edit()
                            .putInt("chat_bg_" + conversationId, selected.bgColor)
                            .putInt("chat_bubble_" + conversationId, selected.bubbleColor)
                            .remove("chat_wallpaper_" + conversationId)
                            .apply();
                    applyTheme(selected.bgColor, selected.bubbleColor);
                    syncThemeToServer(selected.bgColor, selected.bubbleColor, null);
                    Toast.makeText(this, R.string.chat_theme_changed, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.action_close, null)
                .show();
    }

    private void applySavedBackground() {
        android.content.SharedPreferences sp = getSharedPreferences("zolo_chat_theme", MODE_PRIVATE);
        int bgColor = sp.getInt("chat_bg_" + conversationId, 0);
        int bubbleColor = sp.getInt("chat_bubble_" + conversationId, Color.parseColor("#4F46E5"));
        applyTheme(bgColor, bubbleColor);
        String wallpaper = sp.getString("chat_wallpaper_" + conversationId, null);
        if (wallpaper != null && !wallpaper.isEmpty()) {
            if (wallpaper.startsWith("/api/v1/") || wallpaper.startsWith("/uploads/")
                    || wallpaper.startsWith("http://") || wallpaper.startsWith("https://")) {
                loadRemoteConversationWallpaper(wallpaper);
            } else {
                loadConversationWallpaper(Uri.parse(wallpaper));
            }
        }
    }

    private void syncThemeToServer(Integer bgColor, Integer bubbleColor, String wallpaperUrl) {
        if (chatApi == null || conversationId <= 0) return;
        ZoloApi.IO.execute(() -> {
            try {
                chatApi.updateConversationTheme(conversationId, bgColor, bubbleColor, wallpaperUrl);
            } catch (Exception ignored) {}
        });
    }

    private void applyTheme(int bgColor, int bubbleColor) {
        hideConversationWallpaper();
        if (chatRoot != null) {
            if (bgColor == 0) {
                chatRoot.setBackgroundResource(R.drawable.preview_chat_canvas);
            } else {
                chatRoot.setBackgroundColor(bgColor);
            }
        }
        if (sendButton != null && sendButton.getBackground() != null) {
            Drawable bg = sendButton.getBackground().mutate();
            if (bg instanceof android.graphics.drawable.GradientDrawable) {
                ((android.graphics.drawable.GradientDrawable) bg).setColor(bubbleColor);
            } else {
                androidx.core.graphics.drawable.DrawableCompat.setTint(bg, bubbleColor);
            }
            sendButton.setBackground(bg);
        }
        TextView avatarView = findViewById(R.id.chatAvatarText);
        if (avatarView != null && avatarView.getBackground() != null) {
            Drawable bg = avatarView.getBackground().mutate();
            if (bg instanceof android.graphics.drawable.GradientDrawable) {
                ((android.graphics.drawable.GradientDrawable) bg).setColor(bubbleColor);
            } else {
                androidx.core.graphics.drawable.DrawableCompat.setTint(bg, bubbleColor);
            }
            avatarView.setBackground(bg);
        }
        if (adapter != null) {
            adapter.setThemeColor(bubbleColor);
        }
    }

    private void pickConversationWallpaper() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        wallpaperPicker.launch(intent);
    }

    private void saveConversationWallpaper(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
            // Some gallery providers keep document access without exposing persistable flags.
        }
        getSharedPreferences("zolo_chat_theme", MODE_PRIVATE).edit()
                .putString("chat_wallpaper_" + conversationId, uri.toString())
                .apply();
        loadConversationWallpaper(uri);
        Toast.makeText(this, R.string.chat_wallpaper_set, Toast.LENGTH_SHORT).show();
        MEDIA_EXECUTOR.execute(() -> {
            File tempFile = null;
            try {
                String fileName = getFileName(uri);
                if (fileName == null || fileName.trim().isEmpty()) fileName = "wallpaper.jpg";
                tempFile = new File(getCacheDir(), "wallpaper_" + System.currentTimeMillis() + "_" + fileName);
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tempFile)) {
                    if (in == null) return;
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                }
                JSONObject res = chatApi.uploadMedia(tempFile, "IMAGE");
                String publicUrl = res.optString("publicUrl", null);
                if (publicUrl != null && !publicUrl.trim().isEmpty()) {
                    getSharedPreferences("zolo_chat_theme", MODE_PRIVATE).edit()
                            .putString("chat_wallpaper_" + conversationId, publicUrl)
                            .apply();
                    chatApi.updateConversationTheme(conversationId, null, null, publicUrl);
                }
            } catch (Exception ignored) {
            } finally {
                if (tempFile != null && tempFile.exists()) tempFile.delete();
            }
        });
    }

    private void clearConversationWallpaper() {
        getSharedPreferences("zolo_chat_theme", MODE_PRIVATE).edit()
                .remove("chat_wallpaper_" + conversationId)
                .remove("chat_bg_" + conversationId)
                .putInt("chat_bubble_" + conversationId, Color.parseColor("#4F46E5"))
                .apply();
        applyTheme(0, Color.parseColor("#4F46E5"));
        syncThemeToServer(0, Color.parseColor("#4F46E5"), null);
        Toast.makeText(this, R.string.chat_wallpaper_reset, Toast.LENGTH_SHORT).show();
    }

    private void applyRemoteThemeUpdate(Integer bgColor, Integer bubbleColor, String wallpaperUrl) {
        android.content.SharedPreferences.Editor editor =
                getSharedPreferences("zolo_chat_theme", MODE_PRIVATE).edit();
        if (wallpaperUrl != null && !wallpaperUrl.trim().isEmpty()) {
            editor.putString("chat_wallpaper_" + conversationId, wallpaperUrl.trim()).apply();
            loadRemoteConversationWallpaper(wallpaperUrl.trim());
        } else if (bgColor != null || bubbleColor != null) {
            int bg = bgColor != null ? bgColor : 0;
            int bubble = bubbleColor != null ? bubbleColor : Color.parseColor("#4F46E5");
            editor.putInt("chat_bg_" + conversationId, bg)
                    .putInt("chat_bubble_" + conversationId, bubble)
                    .remove("chat_wallpaper_" + conversationId)
                    .apply();
            applyTheme(bg, bubble);
        }
    }

    private void loadRemoteConversationWallpaper(String path) {
        if (wallpaperView == null || path == null || path.trim().isEmpty()) return;
        String base = UiUtils.apiUrl(this).replaceAll("/api/v1.*$", "");
        String fullUrl = (path.startsWith("http://") || path.startsWith("https://"))
                ? path : base + (path.startsWith("/") ? path : "/" + path);
        MEDIA_EXECUTOR.execute(() -> {
            try {
                URL url = new URL(fullUrl);
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(10000);
                String token = zoloApi != null ? zoloApi.getAccessToken() : null;
                if (token != null && !token.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                }
                conn.setDoInput(true);
                conn.connect();
                try (InputStream input = conn.getInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(input);
                    if (bitmap != null) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed() || wallpaperView == null) return;
                            wallpaperView.setImageBitmap(bitmap);
                            wallpaperView.setVisibility(View.VISIBLE);
                            if (wallpaperScrim != null) wallpaperScrim.setVisibility(View.VISIBLE);
                        });
                    }
                } finally {
                    conn.disconnect();
                }
            } catch (Exception ignored) {}
        });
    }

    private void loadConversationWallpaper(Uri uri) {
        if (wallpaperView == null) return;
        MEDIA_EXECUTOR.execute(() -> {
            try {
                Bitmap bitmap;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
                    int width = Math.max(getResources().getDisplayMetrics().widthPixels, 720);
                    int height = Math.max(getResources().getDisplayMetrics().heightPixels, 1280);
                    bitmap = ImageDecoder.decodeBitmap(source, (decoder, info, source1) -> {
                        int sourceWidth = info.getSize().getWidth();
                        int sourceHeight = info.getSize().getHeight();
                        float scale = Math.min(1f, Math.min((float) width / sourceWidth,
                                (float) height / sourceHeight));
                        decoder.setTargetSize(Math.max(1, Math.round(sourceWidth * scale)),
                                Math.max(1, Math.round(sourceHeight * scale)));
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    });
                } else {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        BitmapFactory.decodeStream(input, null, bounds);
                    }
                    int sample = 1;
                    while (bounds.outWidth / sample > 1440 || bounds.outHeight / sample > 2560) sample *= 2;
                    BitmapFactory.Options options = new BitmapFactory.Options();
                    options.inSampleSize = sample;
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        bitmap = BitmapFactory.decodeStream(input, null, options);
                    }
                }
                if (bitmap == null) throw new IOException(getString(R.string.chat_wallpaper_read_failed));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || wallpaperView == null) return;
                    wallpaperView.setImageBitmap(bitmap);
                    wallpaperView.setVisibility(View.VISIBLE);
                    if (wallpaperScrim != null) wallpaperScrim.setVisibility(View.VISIBLE);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    getSharedPreferences("zolo_chat_theme", MODE_PRIVATE).edit()
                            .remove("chat_wallpaper_" + conversationId).apply();
                    hideConversationWallpaper();
                    Toast.makeText(this, R.string.chat_wallpaper_open_failed, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void hideConversationWallpaper() {
        if (wallpaperView != null) {
            wallpaperView.setImageDrawable(null);
            wallpaperView.setVisibility(View.GONE);
        }
        if (wallpaperScrim != null) wallpaperScrim.setVisibility(View.GONE);
    }

    private void fetchConversationDetails() {
        if (!channelAccessKnown) {
            channelAccessLoadFailed = false;
            updateBlockUi();
        }
        long requestedAccessRevision = channelAccessRevision;
        long requestedCacheAccessRevision = chatCache.conversationAccessRevision(conversationId);
        ZoloApi.IO.execute(() -> {
            try {
                ChatApi.ConversationDto conv = chatApi.getConversation(conversationId);
                if (conv != null) {
                    if (chatCache.isAvailable()) {
                        if (!chatCache.confirmConversationAccess(conversationId, requestedCacheAccessRevision)) return;
                        chatCache.saveConversation(conv);
                    }
                    if (spaceId <= 0 && conv.spaceId > 0) spaceId = conv.spaceId;
                    isDirectConversation = "DIRECT".equals(conv.type) && conv.spaceId == 0;
                    runOnUiThread(() -> {
                        if (audioCallButton != null) audioCallButton.setVisibility(View.VISIBLE);
                        if (videoCallButton != null) videoCallButton.setVisibility(View.VISIBLE);
                    });
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        memberReadCursors.clear();
                        activeOtherMemberCount = 0;
                        for (ChatApi.MemberDto member : conv.members) {
                            if (member.id == myUserId) continue;
                            activeOtherMemberCount++;
                            memberReadCursors.put(member.id, member.lastReadMessageId);
                        }
                        adapter.refreshGroupReadReceipts(this::allOtherMembersReadThrough);
                        ChatCacheRepository.IO.execute(() -> chatCache.reconcileGroupReadState(
                                conversationId, myUserId, minimumOtherMemberReadCursor()));
                    });
                    if (isDirectConversation && targetUserId <= 0 && !conv.otherMembers.isEmpty()) {
                        targetUserId = conv.otherMembers.get(0).id;
                    }
                    if (conv.name != null && !conv.name.trim().isEmpty() && !"null".equalsIgnoreCase(conv.name.trim())) {
                        defaultConvName = conv.name.trim();
                    } else if (!conv.otherMembers.isEmpty()) {
                        String memberName = conv.otherMembers.get(0).displayName;
                        if (memberName != null && !memberName.trim().isEmpty() && !"null".equalsIgnoreCase(memberName.trim())) {
                            defaultConvName = memberName.trim();
                        } else if (conv.otherMembers.get(0).username != null) {
                            defaultConvName = conv.otherMembers.get(0).username.trim();
                        }
                    }
                    android.content.SharedPreferences nickSp = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE);
                    String nick = nickSp.getString("nick_" + conversationId, null);
                    if ((nick == null || nick.trim().isEmpty() || "null".equalsIgnoreCase(nick.trim())) && targetUserId > 0) {
                        nick = nickSp.getString("nick_user_" + targetUserId, null);
                    }
                    if (nick != null && !nick.trim().isEmpty() && !"null".equalsIgnoreCase(nick.trim())) {
                        convName = nick.trim();
                    } else if (defaultConvName != null && !defaultConvName.trim().isEmpty() && !"null".equalsIgnoreCase(defaultConvName.trim())) {
                        convName = defaultConvName;
                    } else if (convName == null || convName.trim().isEmpty() || "null".equalsIgnoreCase(convName.trim())) {
                        convName = getString(R.string.chat_default_title);
                    }
                    runOnUiThread(() -> {
                        updateChatTitleAndAvatar(convName);
                        if (adapter != null && isDirectConversation) {
                            String activeNick = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE)
                                    .getString("nick_" + conversationId, null);
                            if ((activeNick == null || activeNick.trim().isEmpty()) && targetUserId > 0) {
                                activeNick = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE)
                                        .getString("nick_user_" + targetUserId, null);
                            }
                            if (activeNick != null && !activeNick.trim().isEmpty() && !"null".equalsIgnoreCase(activeNick.trim())) {
                                adapter.setDirectNickname(targetUserId, activeNick.trim());
                            } else {
                                adapter.setDirectNickname(targetUserId, null);
                            }
                        }
                        if (conv.wallpaperUrl != null || conv.themeBgColor != null || conv.themeBubbleColor != null) {
                            applyRemoteThemeUpdate(conv.themeBgColor, conv.themeBubbleColor, conv.wallpaperUrl);
                        }
                    });
                    isBlockedByMe = isDirectConversation && conv.isBlockedByMe;
                    isBlockedByOther = isDirectConversation && conv.isBlockedByOther;
                    boolean showAddFriend = false;
                    if (isDirectConversation && targetUserId > 0) {
                        try {
                            boolean alreadyFriends = false;
                            for (ZoloApi.UserDto friend : zoloApi.friends()) {
                                if (friend.id == targetUserId) {
                                    alreadyFriends = true;
                                    break;
                                }
                            }
                            // A pending outgoing request is neither a friend nor an action the
                            // user can repeat. Keep the Room copy in sync for offline screens.
                            List<ZoloApi.FriendRequestDto> outgoing = zoloApi.outgoingRequests();
                            chatCache.replaceOutgoingFriendRequests(outgoing);
                            boolean requestPending = false;
                            for (ZoloApi.FriendRequestDto request : outgoing) {
                                if (request.addressee != null && request.addressee.id == targetUserId) {
                                    requestPending = true;
                                    break;
                                }
                            }
                            showAddFriend = !alreadyFriends && !requestPending;
                        } catch (Exception ignored) {
                            // Keep the subtitle hidden when the relationship cannot be verified.
                        }
                    }
                    final boolean shouldShowAddFriend = showAddFriend;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || !isCurrentChatSession()) return;
                        if (channelAccessRevision == requestedAccessRevision) {
                            channelCanSend = conv.canSend;
                            channelAccessKnown = true;
                            channelAccessLoadFailed = false;
                        }
                        updateAddFriendSubtitle(shouldShowAddFriend);
                        updateBlockUi();
                    });
                }
            } catch (Exception error) {
                if ((error instanceof ZoloApi.ApiException
                        && (((ZoloApi.ApiException) error).status == 403
                        || ((ZoloApi.ApiException) error).status == 404))
                        || (error instanceof CollaborationApi.ApiException
                        && (((CollaborationApi.ApiException) error).status == 403
                        || ((CollaborationApi.ApiException) error).status == 404))) {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || !isCurrentChatSession()
                                || channelAccessRevision != requestedAccessRevision) return;
                        channelCanSend = false;
                        long revision = chatCache.markConversationRevoked(conversationId);
                        ChatCacheRepository.IO.execute(() -> chatCache.clearRevokedConversation(
                                conversationId, revision));
                        Toast.makeText(this, R.string.chat_channel_permission_revoked, Toast.LENGTH_LONG).show();
                        finish();
                    });
                } else {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || !isCurrentChatSession()
                                || channelAccessRevision != requestedAccessRevision) return;
                        channelAccessLoadFailed = true;
                        updateBlockUi();
                    });
                }
            }
        });
    }

    private void updateAddFriendSubtitle(boolean show) {
        if (chatSubtitle == null) return;
        if (!show || !isDirectConversation || targetUserId <= 0) {
            chatSubtitle.setVisibility(View.GONE);
            chatSubtitle.setOnClickListener(null);
            return;
        }
        chatSubtitle.setText(R.string.action_add_friend);
        chatSubtitle.setTextColor(ContextCompat.getColor(this, R.color.zolo_primary));
        chatSubtitle.setVisibility(View.VISIBLE);
        chatSubtitle.setEnabled(true);
        chatSubtitle.setOnClickListener(v -> sendFriendRequestFromChat());
    }

    private void sendFriendRequestFromChat() {
        if (!isDirectConversation || targetUserId <= 0 || chatSubtitle == null || !chatSubtitle.isEnabled()) return;
        chatSubtitle.setEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.FriendRequestDto request = zoloApi.sendFriendRequest(targetUserId, "USERNAME", null);
                // The create response intentionally contains only the request metadata. Add
                // the known direct-chat recipient so the new request is immediately usable
                // by the account-scoped Room cache while offline.
                request.addressee = new ZoloApi.UserDto();
                request.addressee.id = targetUserId;
                request.addressee.displayName = convName;
                chatCache.saveOutgoingFriendRequest(request);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || chatSubtitle == null) return;
                    chatSubtitle.setText(R.string.tv1_sent);
                    chatSubtitle.setOnClickListener(null);
                    Toast.makeText(this, getString(R.string.tv1_request_sent_to, convName), Toast.LENGTH_SHORT).show();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || chatSubtitle == null) return;
                    chatSubtitle.setEnabled(true);
                    Toast.makeText(this, error instanceof ZoloApi.ApiException
                                    ? error.getMessage() : getString(R.string.backend_unavailable),
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    private void updateBlockUi() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (blockedBanner == null) return;
            if (audioCallButton != null) {
                boolean canCall = channelCanSend && !isBlockedByMe && !isBlockedByOther;
                audioCallButton.setEnabled(canCall);
                audioCallButton.setAlpha(canCall ? 1.0f : 0.4f);
            }
            if (videoCallButton != null) {
                boolean canCall = channelCanSend && !isBlockedByMe && !isBlockedByOther;
                videoCallButton.setEnabled(canCall);
                videoCallButton.setAlpha(canCall ? 1.0f : 0.4f);
            }
            if (!channelCanSend) {
                blockedBanner.setVisibility(View.VISIBLE);
                blockedBannerText.setText(channelAccessKnown ? R.string.chat_read_only_banner
                        : channelAccessLoadFailed ? R.string.chat_access_retry : R.string.chat_access_checking);
                blockedBanner.setOnClickListener(!channelAccessKnown && channelAccessLoadFailed
                        ? view -> fetchConversationDetails() : null);
                unblockBannerBtn.setVisibility(View.GONE);
                inputField.setEnabled(false);
                inputField.setHint(channelBlockedRes());
                sendButton.setEnabled(false);
                if (attachButton != null) attachButton.setEnabled(false);
                if (stickerButton != null) stickerButton.setEnabled(false);
                if (voiceButton != null) voiceButton.setEnabled(false);
            } else if (isBlockedByMe) {
                blockedBanner.setVisibility(View.VISIBLE);
                blockedBannerText.setText(R.string.chat_blocked_by_me);
                unblockBannerBtn.setVisibility(View.VISIBLE);
                inputField.setEnabled(false);
                inputField.setHint(R.string.chat_messages_blocked);
                sendButton.setEnabled(false);
                if (attachButton != null) attachButton.setEnabled(false);
                if (stickerButton != null) stickerButton.setEnabled(false);
                if (voiceButton != null) voiceButton.setEnabled(false);
            } else if (isBlockedByOther) {
                blockedBanner.setVisibility(View.VISIBLE);
                blockedBannerText.setText(R.string.chat_blocked_by_other);
                unblockBannerBtn.setVisibility(View.GONE);
                inputField.setEnabled(false);
                inputField.setHint(R.string.chat_messages_unavailable);
                sendButton.setEnabled(false);
                if (attachButton != null) attachButton.setEnabled(false);
                if (stickerButton != null) stickerButton.setEnabled(false);
                if (voiceButton != null) voiceButton.setEnabled(false);
            } else {
                blockedBanner.setVisibility(View.GONE);
                inputField.setEnabled(true);
                inputField.setHint(R.string.chat_input_hint);
                sendButton.setEnabled(true);
                if (attachButton != null) attachButton.setEnabled(true);
                if (stickerButton != null) stickerButton.setEnabled(true);
                if (voiceButton != null) voiceButton.setEnabled(true);
            }
        });
    }

    private void showBlockMessagesConfirmDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.chat_block_messages_title)
                .setMessage(R.string.chat_block_messages_confirm)
                .setPositiveButton(R.string.chat_block_messages, (d, which) -> blockMessages())
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void blockMessages() {
        if (!isDirectConversation || targetUserId <= 0) return;
        ZoloApi.IO.execute(() -> {
            try {
                chatApi.blockMessages(targetUserId);
                isBlockedByMe = true;
                updateBlockUi();
                runOnUiThread(() -> Toast.makeText(this, R.string.chat_messages_blocked_success, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.chat_messages_block_failed, e.getMessage()), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void unblockMessages() {
        if (!isDirectConversation || targetUserId <= 0) return;
        ZoloApi.IO.execute(() -> {
            try {
                chatApi.unblockMessages(targetUserId);
                isBlockedByMe = false;
                updateBlockUi();
                runOnUiThread(() -> Toast.makeText(this, R.string.chat_messages_unblocked_success, Toast.LENGTH_SHORT).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, getString(R.string.chat_messages_unblock_failed, e.getMessage()), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void showBlockUserConfirmDialog() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.chat_block_profile_title)
                .setMessage(R.string.chat_block_profile_confirm)
                .setPositiveButton(R.string.chat_block_profile, (d, which) -> {
                    ZoloApi.IO.execute(() -> {
                        try {
                            zoloApi.blockUser(targetUserId, getString(R.string.chat_block_profile_reason));
                            runOnUiThread(() -> {
                                Toast.makeText(this, R.string.chat_profile_blocked_success, Toast.LENGTH_SHORT).show();
                                finish();
                            });
                        } catch (Exception e) {
                            runOnUiThread(() -> Toast.makeText(this, getString(R.string.chat_profile_block_failed, e.getMessage()), Toast.LENGTH_SHORT).show());
                        }
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (inputField != null) {
            boolean sendWithEnter = SettingsPreferences.get(this,
                    SettingsPreferences.SEND_WITH_ENTER, false);
            inputField.setSingleLine(sendWithEnter);
            inputField.setMaxLines(sendWithEnter ? 1 : 5);
            inputField.setImeOptions(sendWithEnter
                    ? EditorInfo.IME_ACTION_SEND : EditorInfo.IME_FLAG_NO_ENTER_ACTION);
        }
        if (chatApi != null && conversationId > 0) fetchConversationDetails();
        // A source-message Chat can temporarily own the shared Chat callbacks.
        // Reclaim them when returning to this Activity without replacing the socket.
        setupSocket();
        drainPendingMessages();
        if (adapter != null) markReadIfActivelyViewing(adapter.newestServerMessageId());
    }

    private void showQuickReplyPicker() {
        if (quickReplyPickerOpen || inputField == null
                || !"/".contentEquals(inputField.getText())) return;
        List<SettingsPreferences.QuickReply> replies = SettingsPreferences.quickReplies(this);
        if (replies.isEmpty()) return;
        quickReplyPickerOpen = true;
        String[] titles = new String[replies.size()];
        for (int i = 0; i < replies.size(); i++) {
            titles[i] = "/" + replies.get(i).shortcut + "  ·  " + replies.get(i).message;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.chat_quick_replies)
                .setItems(titles, (dialog, which) -> {
                    inputField.setText(replies.get(which).message);
                    inputField.setSelection(inputField.length());
                })
                .setNegativeButton(R.string.action_cancel, null)
                .setOnDismissListener(dialog -> quickReplyPickerOpen = false)
                .show();
    }

    private void setupSocket() {
        socketManager = SharedSocketManager.get(this);
        socketManager.claimChat(this);
        socketManager.setAccessListener((changedId, revoked, canSend) -> runOnUiThread(() -> {
            if (changedId != conversationId || isFinishing() || isDestroyed() || !isCurrentChatSession()) return;
            channelAccessRevision++;
            channelCanSend = !revoked && canSend;
            channelAccessKnown = true;
            channelAccessLoadFailed = false;
            if (revoked) {
                Toast.makeText(this, R.string.chat_channel_permission_revoked, Toast.LENGTH_LONG).show();
                finish();
            } else {
                updateBlockUi();
                fetchConversationDetails();
            }
        }));

        socketManager.setMessageListener(msg -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (msg.conversationId == conversationId) {
                ChatCacheRepository.IO.execute(() -> persistConfirmedMessage(msg));
                if (msg.senderId != myUserId) {
                    socketManager.markDelivered(conversationId, msg.id);
                    markReadIfActivelyViewing(msg.id);
                }
            }
        }));

        socketManager.setDeliveryListener((readConversationId, userId, lastDeliveredMessageId) ->
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || readConversationId != conversationId
                            || userId == myUserId) return;
                    adapter.markDeliveredThrough(lastDeliveredMessageId);
                    ChatCacheRepository.IO.execute(() -> chatCache.updateDeliveryStateThrough(
                            readConversationId, myUserId, lastDeliveredMessageId, "DELIVERED"));
                }));

        socketManager.setReadListener((readConversationId, userId, lastReadMessageId) ->
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || readConversationId != conversationId
                            || userId == myUserId) return;
                    if (isDirectConversation) {
                        adapter.markReadThrough(lastReadMessageId);
                        ChatCacheRepository.IO.execute(() -> chatCache.updateDeliveryStateThrough(
                                readConversationId, myUserId, lastReadMessageId, "READ"));
                    } else {
                        memberReadCursors.merge(userId, lastReadMessageId, Math::max);
                        adapter.refreshGroupReadReceipts(this::allOtherMembersReadThrough);
                        long minimumReadCursor = minimumOtherMemberReadCursor();
                        ChatCacheRepository.IO.execute(() -> chatCache.reconcileGroupReadState(
                                readConversationId, myUserId, minimumReadCursor));
                    }
                }));

        socketManager.setTypingListener((userId, isTyping) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (userId != myUserId) {
                typingIndicator.setVisibility(isTyping ? View.VISIBLE : View.GONE);
            }
        }));

        socketManager.setThemeListener((changedConvId, bgColor, bubbleColor, wallpaperUrl) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || changedConvId != conversationId) return;
            applyRemoteThemeUpdate(bgColor, bubbleColor, wallpaperUrl);
        }));

        socketManager.setBlockListener((blockerId, blockedUserId, blocked) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || !isDirectConversation || targetUserId <= 0) return;
            if (blockerId == myUserId && blockedUserId == targetUserId) {
                isBlockedByMe = blocked;
                updateBlockUi();
            } else if (blockerId == targetUserId && blockedUserId == myUserId) {
                isBlockedByOther = blocked;
                updateBlockUi();
            }
        }));

        socketManager.connect();
        socketManager.joinConversation(this, conversationId);
    }

    private void pickAttachment() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*", "audio/*", "application/*"});
        attachmentPicker.launch(intent);
    }

    private final ActivityResultLauncher<String[]> locationPermission = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), grants -> {
                if (Boolean.TRUE.equals(grants.get(android.Manifest.permission.ACCESS_COARSE_LOCATION))
                        || Boolean.TRUE.equals(grants.get(android.Manifest.permission.ACCESS_FINE_LOCATION))) readChatLocation();
                else new AlertDialog.Builder(this).setMessage(R.string.location_denied)
                        .setPositiveButton(android.R.string.ok, null).show();
            });
    private androidx.core.os.CancellationSignal locationRequest;
    private final android.os.Handler locationHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable locationTimeout;

    private void requestChatLocation() {
        if (!isCurrentChatSession() || !channelCanSend) return;
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_COARSE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            readChatLocation();
        } else new AlertDialog.Builder(this).setMessage(R.string.location_permission_reason)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.media_allow, (d, w) -> locationPermission.launch(new String[]{
                        android.Manifest.permission.ACCESS_COARSE_LOCATION, android.Manifest.permission.ACCESS_FINE_LOCATION}))
                .show();
    }

    private void cancelChatLocation() {
        if (locationRequest != null) locationRequest.cancel();
        locationRequest = null;
        if (locationTimeout != null) locationHandler.removeCallbacks(locationTimeout);
        locationTimeout = null;
    }

    private void readChatLocation() {
        cancelChatLocation();
        android.location.LocationManager manager = (android.location.LocationManager) getSystemService(LOCATION_SERVICE);
        try {
            boolean precise = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
            String provider = manager != null && manager.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
                    ? android.location.LocationManager.NETWORK_PROVIDER
                    : precise && manager != null && manager.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
                    ? android.location.LocationManager.GPS_PROVIDER : null;
            if (provider == null) {
                new AlertDialog.Builder(this).setMessage(R.string.location_enable)
                        .setNegativeButton(R.string.action_cancel, null)
                        .setPositiveButton(R.string.location_settings, (d, w) ->
                                startActivity(new Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS))).show();
                return;
            }
            androidx.core.os.CancellationSignal request = new androidx.core.os.CancellationSignal();
            locationRequest = request;
            locationTimeout = () -> {
                cancelChatLocation();
                Toast.makeText(this, R.string.location_unavailable, Toast.LENGTH_LONG).show();
            };
            locationHandler.postDelayed(locationTimeout, 25000);
            Toast.makeText(this, R.string.location_loading, Toast.LENGTH_SHORT).show();
            androidx.core.location.LocationManagerCompat.getCurrentLocation(manager, provider, request,
                    ContextCompat.getMainExecutor(this), location -> {
                        if (locationRequest != request || isFinishing() || isDestroyed()) return;
                        cancelChatLocation();
                        if (!isCurrentChatSession() || !channelCanSend) return;
                        if (location == null) {
                            Toast.makeText(this, R.string.location_unavailable, Toast.LENGTH_LONG).show();
                            return;
                        }
                        String link = LocationMessage.mapLink(location.getLatitude(), location.getLongitude());
                        new AlertDialog.Builder(this).setTitle(R.string.location_current)
                                .setMessage(getString(R.string.location_preview, link, Math.round(location.getAccuracy())))
                                .setNegativeButton(R.string.action_cancel, null)
                                .setPositiveButton(R.string.location_insert, (d, w) -> {
                                    if (inputField == null || isFinishing() || !isCurrentChatSession() || !channelCanSend) return;
                                    String draft = inputField.getText().toString();
                                    inputField.setText(draft + (draft.isEmpty() ? "" : "\n") + link);
                                    inputField.setSelection(inputField.length());
                                }).show();
                    });
        } catch (SecurityException | IllegalArgumentException unavailable) {
            cancelChatLocation();
            Toast.makeText(this, R.string.location_unavailable, Toast.LENGTH_LONG).show();
        }
    }

    private void uploadAndSendAttachment(Uri uri) {
        Toast.makeText(this, R.string.chat_attachment_loading, Toast.LENGTH_SHORT).show();
        MEDIA_EXECUTOR.execute(() -> {
            try {
                String fileName = getFileName(uri);
                File tempFile = newOutboxFile("upload_" + System.currentTimeMillis() + "_" + fileName);
                try (InputStream in = getContentResolver().openInputStream(uri);
                     FileOutputStream out = new FileOutputStream(tempFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = in.read(buf)) > 0) out.write(buf, 0, len);
                }

                String mime = getContentResolver().getType(uri);
                String type = "FILE";
                if (mime != null) {
                    if (mime.startsWith("image/")) type = "IMAGE";
                    else if (mime.startsWith("video/")) type = "VIDEO";
                    else if (mime.startsWith("audio/")) type = "AUDIO";
                }
                final String queuedType = type;

                if ("IMAGE".equals(queuedType)) {
                    try {
                        Bitmap localBmp = BitmapFactory.decodeFile(tempFile.getAbsolutePath());
                        if (localBmp != null) {
                            BITMAP_CACHE.put(tempFile.getAbsolutePath(), localBmp);
                        }
                    } catch (Throwable ignored) {}
                }

                String clientId = UUID.randomUUID().toString();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    // Keep our private copy; upload happens later from the Room queue.
                    queueMessage(clientId, queuedType, null, tempFile.getAbsolutePath());
                    Toast.makeText(this, R.string.chat_attachment_queued, Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, getString(R.string.chat_attachment_failed, e.getMessage()), Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private String getFileName(Uri uri) {
        String result = "file";
        if ("content".equals(uri.getScheme())) {
            try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) result = cursor.getString(idx);
                }
            } catch (Exception ignored) {}
        }
        return result;
    }

    /** Pending attachments must survive cache eviction and are scoped to the signed-in account. */
    private File newOutboxFile(String requestedName) throws IOException {
        long accountId = chatCache == null ? 0 : chatCache.accountId();
        if (accountId <= 0) throw new IOException(getString(R.string.chat_invalid_session));
        File directory = new File(new File(getFilesDir(), "outbox"), String.valueOf(accountId));
        if (!directory.exists() && !directory.mkdirs()) throw new IOException(getString(R.string.chat_outbox_directory_failed));
        String safeName = requestedName.replaceAll("[^\\p{L}\\p{M}0-9 ._()-]", "_");
        return new File(directory, safeName);
    }

    private void toggleVoiceRecording() {
        if (isRecordingVoice) {
            try {
                if (voicePaused) mediaRecorder.resume();
                else mediaRecorder.pause();
                voicePaused = !voicePaused;
                if (voiceButton != null) voiceButton.setImageResource(
                        voicePaused ? R.drawable.ic_mic : R.drawable.ic_pause);
                if (voiceButton != null) voiceButton.setContentDescription(getString(
                        voicePaused ? R.string.voice_resume_recording : R.string.voice_pause_recording));
                if (inputField != null) inputField.setHint(voicePaused
                        ? R.string.chat_recording_paused_hint : R.string.chat_recording_hint);
            } catch (IOException | RuntimeException e) {
                cancelVoiceRecording();
                Toast.makeText(this, R.string.chat_voice_recording_failed, Toast.LENGTH_SHORT).show();
            }
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)) {
                    new AlertDialog.Builder(this)
                            .setMessage(R.string.voice_permission_rationale)
                            .setPositiveButton(R.string.media_allow,
                                    (dialog, which) -> voicePermission.launch(Manifest.permission.RECORD_AUDIO))
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                } else {
                    voicePermission.launch(Manifest.permission.RECORD_AUDIO);
                }
                return;
            }
            startVoiceRecording();
        }
    }

    private void startVoiceRecording() {
        try {
            voiceFile = newOutboxFile("voice_" + System.currentTimeMillis() + ".wav");
            mediaRecorder = new VoiceNoteRecorder(voiceFile);
            mediaRecorder.start();
            isRecordingVoice = true;
            voicePaused = false;
            if (voiceButton != null) voiceButton.setImageResource(R.drawable.ic_pause);
            if (voiceButton != null) voiceButton.setContentDescription(getString(R.string.voice_pause_recording));
            if (voiceCancelButton != null) voiceCancelButton.setVisibility(View.VISIBLE);
            if (inputField != null) inputField.setHint(R.string.chat_recording_hint);
            Toast.makeText(this, R.string.chat_recording_toast, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            if (mediaRecorder != null) {
                try { mediaRecorder.pause(); } catch (IOException | RuntimeException ignored) { }
            }
            mediaRecorder = null;
            if (voiceFile != null) voiceFile.delete();
            voiceFile = null;
            Toast.makeText(this, getString(R.string.chat_microphone_failed, e.getMessage()), Toast.LENGTH_SHORT).show();
        }
    }

    private void cancelVoiceRecording() {
        try {
            if (mediaRecorder != null) mediaRecorder.pause();
        } catch (IOException | RuntimeException ignored) { }
        mediaRecorder = null;
        if (voiceFile != null && voiceFile.exists()) {
            voiceFile.delete();
            voiceFile = null;
        }
        isRecordingVoice = false;
        voicePaused = false;
        if (voiceButton != null) voiceButton.setImageResource(R.drawable.ic_mic);
        if (voiceButton != null) voiceButton.setContentDescription(getString(R.string.chat_record));
        if (voiceCancelButton != null) voiceCancelButton.setVisibility(View.GONE);
        if (inputField != null) inputField.setHint(R.string.chat_input_hint);
        Toast.makeText(this, R.string.chat_recording_cancelled, Toast.LENGTH_SHORT).show();
    }

    private void stopAndSendVoice() {
        boolean finalized = false;
        try {
            if (mediaRecorder != null) {
                mediaRecorder.finish();
                finalized = true;
            }
        } catch (IOException | RuntimeException ignored) {
        } finally {
            mediaRecorder = null;
        }
        isRecordingVoice = false;
        voicePaused = false;
        if (voiceButton != null) voiceButton.setImageResource(R.drawable.ic_mic);
        if (voiceButton != null) voiceButton.setContentDescription(getString(R.string.chat_record));
        if (voiceCancelButton != null) voiceCancelButton.setVisibility(View.GONE);
        if (inputField != null) inputField.setHint(R.string.chat_input_hint);

        if (finalized && voiceFile != null && voiceFile.exists() && voiceFile.length() > 0) {
            File toUpload = voiceFile;
            voiceFile = null;
            Toast.makeText(this, R.string.chat_voice_sending, Toast.LENGTH_SHORT).show();
            // The recording is already a durable app-private file; queue it before any upload.
            queueMessage(UUID.randomUUID().toString(), "AUDIO", null, toUpload.getAbsolutePath());
        } else {
            if (voiceFile != null) voiceFile.delete();
            voiceFile = null;
            Toast.makeText(this, R.string.chat_voice_recording_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void updatePreviewEmptyState() {
        View empty = findViewById(R.id.previewChatEmptyState);
        if (empty != null) {
            empty.setVisibility(previewMessagesLoaded && !previewKeyboardVisible
                    && adapter != null && adapter.getItemCount() == 0
                    ? View.VISIBLE : View.GONE);
        }
    }

    private void persistConfirmedMessage(ChatApi.MessageDto message) {
        if (!isCurrentChatSession()) return;
        if (chatCache.isAvailable()) {
            chatCache.saveMessages(conversationId,
                    java.util.Collections.singletonList(message));
            if (message.clientMessageId != null) chatCache.removePending(message.clientMessageId);
        } else {
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed()) adapter.addMessage(message);
            });
        }
    }

   private void restoreConversationUiState() {
       ChatCacheRepository.IO.execute(() -> {
           ConversationUiState state = chatCache.conversationUiState(conversationId);
           runOnUiThread(() -> {
               if (isFinishing() || isDestroyed()) return;
               if (state != null && !sourceNavigationActive) {
                   followingLatest = state.atBottom;
                   if (!state.atBottom) {
                       restoredReadingMessageId = state.anchorMessageId;
                       restoredReadingOffset = state.anchorOffset;
                   }
                   if (inputField != null && !draftEditedDuringRestore) {
                       inputField.setText(state.draftText == null ? "" : state.draftText);
                       int length = inputField.length();
                       int start = Math.min(length, Math.max(0, state.cursorStart));
                       int end = Math.min(length, Math.max(0, state.cursorEnd));
                       inputField.setSelection(Math.min(start, end), Math.max(start, end));
                   }
               }
               uiStateRestorePending = false;
               List<ChatApi.MessageDto> cached = pendingUiStateMessages;
               pendingUiStateMessages = null;
               if (cached != null) renderCachedMessages(cached);
           });
       });
   }

   private void renderCachedMessages(List<ChatApi.MessageDto> cached) {
       if (uiStateRestorePending) {
           pendingUiStateMessages = cached;
           return;
       }
        if (isFinishing() || isDestroyed()) return;
        LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
        int first = manager.findFirstVisibleItemPosition();
        long anchor = adapter.messageIdAt(first);
        View anchorView = manager.findViewByPosition(first);
        int offset = anchorView == null ? 0 : anchorView.getTop() - recyclerView.getPaddingTop();
        boolean followBottom = followingLatest && !sourceNavigationActive;

        adapter.setCachedMessages(cached);
        if (!isDirectConversation && activeOtherMemberCount > 0) {
            adapter.refreshGroupReadReceipts(this::allOtherMembersReadThrough);
            long minimumReadCursor = minimumOtherMemberReadCursor();
            ChatCacheRepository.IO.execute(() -> chatCache.reconcileGroupReadState(
                    conversationId, myUserId, minimumReadCursor));
        }
        oldestMessageId = adapter.oldestServerMessageId();
        previewMessagesLoaded = true;
        updatePreviewEmptyState();

        if (sourceNavigationActive) {
            // Re-resolve the message ID on every emission; adapter positions and
            // visible children may still describe the previous Room snapshot.
            positionSourceMessage();
            return;
        }
        if (restoreReadingAnchor()) return;
        if (followBottom && adapter.getItemCount() > 0) {
            recyclerView.scrollToPosition(adapter.getItemCount() - 1);
        } else if (anchor > 0) {
            int position = adapter.positionOfMessage(anchor);
            if (position >= 0) manager.scrollToPositionWithOffset(position, offset);
        }
    }

    private boolean restoreReadingAnchor() {
        if (restoredReadingMessageId <= 0 || sourceNavigationActive || followingLatest) return false;
        long messageId = restoredReadingMessageId;
        if (adapter.positionOfMessage(messageId) < 0) return false;
        // RecyclerView's saved position is an adapter index and stackFromEnd may
        // anchor the bottom edge. Restore the reading ID after view restoration,
        // once Room has supplied the account-bound messages for this conversation.
        recyclerView.post(() -> {
            if (isFinishing() || isDestroyed() || sourceNavigationActive || followingLatest
                    || restoredReadingMessageId != messageId) return;
            int position = adapter.positionOfMessage(messageId);
            if (position < 0) return;
            ((LinearLayoutManager) recyclerView.getLayoutManager())
                    .scrollToPositionWithOffset(position, restoredReadingOffset);
            // Keep the reading ID through subsequent pane layouts and Room emissions.
            // A real user drag clears it; automatic layout is not a reading action.
        });
        return true;
    }

    private void positionSourceMessage() {
        if (!sourceNavigationActive || adapter == null) return;
        int position = adapter.positionOfMessage(sourceMessageId);
        if (position < 0) return; // Wait for the context to reach Room.
        if (adapter.highlightedMessageId != sourceMessageId) {
            adapter.highlightMessage(sourceMessageId);
        }
        LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
        // Source screens use a start-aligned layout. Do not mark navigation complete
        // on scheduling the scroll: later Room/layout updates must still honor it.
        manager.scrollToPositionWithOffset(position, 0);
    }

    private void scrollToLatestAfterSend() {
        sourceNavigationActive = false;
        followingLatest = true;
        userScrolling = false;
        if (adapter.getItemCount() > 0) {
            recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
        }
    }

    private void loadInitialMessages() {
        if (!isCurrentChatSession()) return;
        ZoloApi.IO.execute(() -> {
            if (!isCurrentChatSession()) return;
            try {
                List<ChatApi.MessageDto> msgs = sourceMessageId > 0
                        ? chatApi.getMessageContext(conversationId, sourceMessageId)
                        : chatApi.getMessages(conversationId, null, 30);
                if (!isCurrentChatSession()) return;
                if (chatCache.isAvailable()) {
                    if (sourceMessageId == 0 && msgs.isEmpty() && chatCache.minimumMessageId() == 0) chatCache.clearMessages(conversationId);
                    else chatCache.saveMessages(conversationId, msgs);
                }
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!chatCache.isAvailable()) {
                        adapter.setMessages(msgs);
                        oldestMessageId = msgs.isEmpty() ? null : msgs.get(0).id;
                        previewMessagesLoaded = true;
                        updatePreviewEmptyState();
                        if (sourceNavigationActive) positionSourceMessage();
                        else if (!restoreReadingAnchor() && followingLatest && adapter.getItemCount() > 0) {
                            recyclerView.scrollToPosition(adapter.getItemCount() - 1);
                        }
                    }
                    if (!msgs.isEmpty()) {
                        ChatApi.MessageDto last = msgs.get(msgs.size() - 1);
                        markReadIfActivelyViewing(last.id);
                    }
                });
            } catch (IOException | JSONException error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (adapter.getItemCount() == 0) {
                        if (error instanceof CollaborationApi.ApiException || error instanceof ZoloApi.ApiException) {
                            InAppNotice.makeText(this, error.getMessage(), InAppNotice.LENGTH_LONG).show();
                        } else {
                            InAppNotice.makeText(this, HistoryPinState.locked(this, zoloApi.getAccessToken())
                                    ? R.string.chat_offline_pin_locked : R.string.chat_offline_no_cache,
                                    InAppNotice.LENGTH_LONG).show();
                        }
                    }
                });
            }
        });
    }

    private void loadMoreMessages() {
        if (!isCurrentChatSession() || oldestMessageId == null || oldestMessageId <= 1) return;
        isLoadingMore = true;
        ZoloApi.IO.execute(() -> {
            try {
                List<ChatApi.MessageDto> msgs = chatApi.getMessages(conversationId, oldestMessageId, 30);
                if (!isCurrentChatSession()) return;
                if (chatCache.isAvailable()) chatCache.saveMessages(conversationId, msgs);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !isCurrentChatSession()) return;
                    isLoadingMore = false;
                    if (!chatCache.isAvailable() && !msgs.isEmpty()) {
                        oldestMessageId = msgs.get(0).id;
                        adapter.prependMessages(msgs);
                    }
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && isCurrentChatSession()) isLoadingMore = false;
                });
            }
        });
    }

    private int channelBlockedRes() {
        return channelAccessKnown ? R.string.chat_read_only
                : channelAccessLoadFailed ? R.string.chat_access_retry : R.string.chat_access_checking;
    }

    private void sendMessage() {
        if (!channelCanSend) { Toast.makeText(this, channelBlockedRes(), Toast.LENGTH_SHORT).show(); return; }
        if (isRecordingVoice) {
            stopAndSendVoice();
            return;
        }
        String text = inputField.getText().toString().trim();
        if (text.isEmpty()) return;
        inputField.setText("");
        String clientId = UUID.randomUUID().toString();

        queueMessage(clientId, "TEXT", text, null);
    }

    /** Queue first so a process death or a lost connection never loses outgoing text. */
    private void queueMessage(String clientId, String type, String content, String localFilePath) {
        if (!isCurrentChatSession()) {
            Toast.makeText(this, R.string.chat_session_changed, Toast.LENGTH_SHORT).show();
            return;
        }
        // A send is an explicit navigation decision: leave Smart Action source mode now.
        scrollToLatestAfterSend();
        PendingMessage pending = new PendingMessage();
        pending.accountId = chatAccountId;
        pending.clientMessageId = clientId;
        pending.conversationId = conversationId;
        pending.senderId = myUserId;
        pending.senderName = getString(R.string.chat_me);
        pending.type = type;
        pending.content = content;
        pending.localFilePath = localFilePath;
        pending.createdAtEpoch = System.currentTimeMillis();
        pending.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());
        ChatCacheRepository.IO.execute(() -> {
            if (!isCurrentChatSession()) return;
            chatCache.enqueue(pending);
            ChatOutboxManager.request(getApplicationContext(), chatCache, zoloApi, chatSessionGeneration);
        });
    }

    private boolean isCurrentChatSession() {
        return chatCache != null && chatAccountId > 0 && chatCache.accountId() == chatAccountId
                && zoloApi != null && zoloApi.sessionGeneration() == chatSessionGeneration
                && extractUserIdFromToken(zoloApi.getAccessToken()) == chatAccountId;
    }

    private boolean allOtherMembersReadThrough(long messageId) {
        if (activeOtherMemberCount <= 0) return false;
        int readCount = 0;
        for (long cursor : memberReadCursors.values()) if (cursor >= messageId) readCount++;
        return readCount >= activeOtherMemberCount;
    }

    private long minimumOtherMemberReadCursor() {
        if (activeOtherMemberCount <= 0 || memberReadCursors.size() < activeOtherMemberCount) return 0;
        long minimum = Long.MAX_VALUE;
        for (long cursor : memberReadCursors.values()) minimum = Math.min(minimum, cursor);
        return minimum == Long.MAX_VALUE ? 0 : minimum;
    }

    private void drainPendingMessages() {
        ChatOutboxManager.request(getApplicationContext(), chatCache, zoloApi, chatSessionGeneration);
    }

    /** A socket callback only means data arrived; it is not proof that the user read it. */
    private void markReadIfActivelyViewing(long messageId) {
        if (messageId <= 0 || socketManager == null || recyclerView == null
                || sourceNavigationActive || !followingLatest || !hasWindowFocus()
                || !getLifecycle().getCurrentState().isAtLeast(
                        androidx.lifecycle.Lifecycle.State.RESUMED)) return;
        socketManager.markRead(conversationId, messageId);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && adapter != null) markReadIfActivelyViewing(adapter.newestServerMessageId());
    }

    /** A user retry preserves the original clientMessageId for server-side idempotency. */
    private void retryFailedOutbox(ChatApi.MessageDto message) {
        if (message == null || message.clientMessageId == null
                || !PendingMessage.STATE_FAILED.equalsIgnoreCase(message.deliveryState)) return;
        Toast.makeText(this, R.string.chat_retrying, Toast.LENGTH_SHORT).show();
        ChatOutboxManager.retry(getApplicationContext(), chatCache, zoloApi,
                chatSessionGeneration, message.clientMessageId);
    }

    private static long extractUserIdFromToken(String token) {
        if (token == null) return 0;
        try {
            String[] parts = token.split("\\.");
            if (parts.length >= 2) {
                String payload = new String(Base64.decode(parts[1], Base64.URL_SAFE));
                JSONObject json = new JSONObject(payload);
                return json.optLong("sub", 0);
            }
        } catch (Exception ignored) {}
        return 0;
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        outState.putBoolean("chat.sourceNavigationActive", sourceNavigationActive);
        outState.putBoolean("chat.followingLatest", followingLatest);
        outState.putBoolean("chat.stickerPanelOpen", isStickerPanelOpen);
        outState.putBoolean("chat.emojiPanelOpen", emojiContainer != null
                && emojiContainer.getVisibility() == View.VISIBLE);
        boolean groupDialogOpen = createGroupDialogRequested || activeCreateGroupMemberIds != null;
        outState.putBoolean("chat.createGroupDialogOpen", groupDialogOpen);
        if (groupDialogOpen) {
            outState.putString("chat.createGroupName", activeCreateGroupNameInput == null
                    || activeCreateGroupNameInput.getText() == null
                    ? restoredCreateGroupName : activeCreateGroupNameInput.getText().toString());
            java.util.Set<Long> selected = activeCreateGroupMemberIds;
            if (selected == null) {
                selected = new java.util.HashSet<>();
                if (!restoringCreateGroupSelection) selected.add(targetUserId);
                for (long memberId : restoredCreateGroupMemberIds) selected.add(memberId);
            }
            long[] memberIds = new long[selected.size()];
            int index = 0;
            for (long memberId : selected) memberIds[index++] = memberId;
            outState.putLongArray("chat.createGroupMemberIds", memberIds);
        }
        boolean nicknameDialogOpen = activeNicknameInput != null;
        outState.putBoolean("chat.nicknameDialogOpen", nicknameDialogOpen);
        if (nicknameDialogOpen) {
            outState.putString("chat.nicknameDraft", activeNicknameInput.getText() == null
                    ? "" : activeNicknameInput.getText().toString());
        }
        if (inputField != null) {
            outState.putString(STATE_DRAFT, inputField.getText().toString());
            outState.putInt("chat.draftCursorStart", Math.max(0, inputField.getSelectionStart()));
            outState.putInt("chat.draftCursorEnd", Math.max(0, inputField.getSelectionEnd()));
        }
        outState.putInt("chat.activeOtherMemberCount", activeOtherMemberCount);
        long[] readMemberIds = new long[memberReadCursors.size()];
        long[] readCursors = new long[memberReadCursors.size()];
        int cursorIndex = 0;
        for (java.util.Map.Entry<Long, Long> entry : memberReadCursors.entrySet()) {
            readMemberIds[cursorIndex] = entry.getKey();
            readCursors[cursorIndex] = entry.getValue();
            cursorIndex++;
        }
        outState.putLongArray("chat.memberReadIds", readMemberIds);
        outState.putLongArray("chat.memberReadCursors", readCursors);
        if (zoloApi != null) outState.putString("chat.historySession",
                HistoryPinState.sessionKey(zoloApi.getAccessToken()));
        if (!sourceNavigationActive && !followingLatest && recyclerView != null && adapter != null) {
            long messageId = restoredReadingMessageId;
            int offset = restoredReadingOffset;
            if (messageId <= 0) {
                LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
                int first = manager.findFirstVisibleItemPosition();
                View row = manager.findViewByPosition(first);
                messageId = adapter.messageIdAt(first);
                offset = row == null ? 0 : row.getTop() - recyclerView.getPaddingTop();
            }
            outState.putLong("chat.readingMessageId", messageId);
            outState.putInt("chat.readingOffset", offset);
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onStop() {
       persistConversationUiState();
        cancelChatLocation();
        if (adapter != null) adapter.voicePlayer.release();
        super.onStop();
    }

   private void persistConversationUiState() {
       if (chatCache == null || !chatCache.isAvailable() || conversationId <= 0
               || inputField == null || sourceNavigationActive || uiStateRestorePending) return;
       String draft = inputField.getText() == null ? "" : inputField.getText().toString();
       int cursorStart = Math.max(0, inputField.getSelectionStart());
       int cursorEnd = Math.max(0, inputField.getSelectionEnd());
       long anchorMessageId = 0;
       int anchorOffset = 0;
       if (!followingLatest && recyclerView != null && adapter != null) {
           if (restoredReadingMessageId > 0) {
               anchorMessageId = restoredReadingMessageId;
               anchorOffset = restoredReadingOffset;
           } else if (recyclerView.getLayoutManager() instanceof LinearLayoutManager) {
               LinearLayoutManager manager = (LinearLayoutManager) recyclerView.getLayoutManager();
               int first = manager.findFirstVisibleItemPosition();
               View row = manager.findViewByPosition(first);
               if (first >= 0) {
                   anchorMessageId = adapter.messageIdAt(first);
                   anchorOffset = row == null ? 0 : row.getTop() - recyclerView.getPaddingTop();
               }
           }
       }
       final long savedAnchor = anchorMessageId;
       final int savedOffset = anchorOffset;
       final boolean atBottom = followingLatest;
       ChatCacheRepository.IO.execute(() -> chatCache.saveConversationUiState(conversationId,
               draft, cursorStart, cursorEnd, savedAnchor, savedOffset, atBottom));
   }

    @Override
    protected void onDestroy() {
        if (isRecordingVoice) cancelVoiceRecording();
        super.onDestroy();
        if (adapter != null) adapter.voicePlayer.release();
        if (socketManager != null) {
            socketManager.leaveConversation(this, conversationId);
            socketManager.clearChatListeners(this);
        }
        if (connectivityManager != null && networkCallback != null) {
            try { connectivityManager.unregisterNetworkCallback(networkCallback); } catch (Exception ignored) {}
        }
    }

    // --- MessageAdapter ---
    static class MessageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_SENT = 1;
        private static final int TYPE_RECEIVED = 2;
        private final Context context;
        private final VoiceMessagePlayer voicePlayer = new VoiceMessagePlayer();
        private final List<ChatApi.MessageDto> messages = new ArrayList<>();
        private final long myUserId;
        private final String apiBaseUrl;
        private final OnMessageAction onMessageAction;
        private final Consumer<ChatApi.MessageDto> retrySticker;
        private final Consumer<ChatApi.MessageDto> retryOutbox;
        private int themeColor = 0;
        private long highlightedMessageId;
        private long directTargetId;
        private String directNickname;

        void setDirectNickname(long targetId, @Nullable String nickname) {
            this.directTargetId = targetId;
            this.directNickname = (nickname != null && !nickname.trim().isEmpty()) ? nickname.trim() : null;
            notifyDataSetChanged();
        }

        int highlightMessage(long id) {
            highlightedMessageId = id;
            for (int i = 0; i < messages.size(); i++) {
                if (messages.get(i).id == id) {
                    notifyItemChanged(i);
                    return i;
                }
            }
            return 0;
        }

        interface OnMessageAction { void onLongPress(ChatApi.MessageDto message); }

        // Kept for existing UI tests and callers that do not expose the Room outbox retry action.
        MessageAdapter(Context context, long myUserId, String apiBaseUrl, OnMessageAction onMessageAction,
                       Consumer<ChatApi.MessageDto> retrySticker) {
            this(context, myUserId, apiBaseUrl, onMessageAction, retrySticker, message -> { });
        }

        MessageAdapter(Context context, long myUserId, String apiBaseUrl, OnMessageAction onMessageAction,
                       Consumer<ChatApi.MessageDto> retrySticker,
                       Consumer<ChatApi.MessageDto> retryOutbox) {
            this.context = context;
            this.myUserId = myUserId;
            this.apiBaseUrl = apiBaseUrl.replaceAll("/api/v1.*$", "");
            this.onMessageAction = onMessageAction;
            this.retrySticker = retrySticker;
            this.retryOutbox = retryOutbox;
        }

        private void applySentBubbleBackground(View container) {
            if (container == null) return;
            Drawable bg = ContextCompat.getDrawable(context, R.drawable.bg_chat_bubble_sent);
            if (bg != null) {
                bg = bg.mutate();
                // Keep Anti's gradient for the default indigo theme; custom themes retain their color.
                if (themeColor != 0 && themeColor != Color.rgb(79, 70, 229)) {
                    if (bg instanceof android.graphics.drawable.GradientDrawable) {
                        ((android.graphics.drawable.GradientDrawable) bg).setColor(themeColor);
                    } else {
                        androidx.core.graphics.drawable.DrawableCompat.setTint(bg, themeColor);
                    }
                }
                container.setBackground(bg);
            }
        }

        void setThemeColor(int color) {
            this.themeColor = color;
            notifyDataSetChanged();
        }

        void setMessages(List<ChatApi.MessageDto> msgs) {
            messages.clear();
            messages.addAll(msgs);
            notifyDataSetChanged();
        }

        void setCachedMessages(List<ChatApi.MessageDto> cached) {
            List<ChatApi.MessageDto> pending = new ArrayList<>();
            for (ChatApi.MessageDto message : messages) {
                if (message.id > 0) continue;
                boolean confirmed = false;
                for (ChatApi.MessageDto stored : cached) {
                    if (message.clientMessageId != null
                            && message.clientMessageId.equals(stored.clientMessageId)) {
                        confirmed = true;
                        break;
                    }
                }
                if (!confirmed) pending.add(message);
            }
            messages.clear();
            messages.addAll(cached);
            messages.addAll(pending);
            notifyDataSetChanged();
        }

        long messageIdAt(int position) {
            return position >= 0 && position < messages.size() ? messages.get(position).id : 0;
        }

        int positionOfMessage(long id) {
            for (int i = 0; i < messages.size(); i++) {
                if (messages.get(i).id == id) return i;
            }
            return -1;
        }

        Long oldestServerMessageId() {
            for (ChatApi.MessageDto message : messages) {
                if (message.id > 0) return message.id;
            }
            return null;
        }

        void addMessage(ChatApi.MessageDto msg) {
            for (int i = 0; i < messages.size(); i++) {
                ChatApi.MessageDto m = messages.get(i);
                if (m.id > 0 && m.id == msg.id) return;
                if (msg.clientMessageId != null && msg.clientMessageId.equals(m.clientMessageId)) {
                    if (m.id > 0 && msg.id <= 0) return;
                    messages.set(i, msg);
                    notifyItemChanged(i);
                    return;
                }
            }
            messages.add(msg);
            notifyItemInserted(messages.size() - 1);
        }

        void prependMessages(List<ChatApi.MessageDto> msgs) {
            messages.addAll(0, msgs);
            notifyItemRangeInserted(0, msgs.size());
        }

        @Override
        public int getItemViewType(int position) {
            return messages.get(position).senderId == myUserId ? TYPE_SENT : TYPE_RECEIVED;
        }

        @NonNull @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            LayoutInflater inflater = LayoutInflater.from(parent.getContext());
            if (viewType == TYPE_SENT) {
                return new SentVH(inflater.inflate(R.layout.item_message_sent, parent, false));
            } else {
                return new ReceivedVH(inflater.inflate(R.layout.item_message_received, parent, false));
            }
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            voicePlayer.unbind(holder.itemView.findViewById(R.id.msgAudioContainer));
            ChatApi.MessageDto msg = messages.get(position);
            holder.itemView.setActivated(msg.id == highlightedMessageId);
            holder.itemView.setBackgroundColor(msg.id == highlightedMessageId
                    ? android.graphics.Color.argb(40, 91, 80, 230) : android.graphics.Color.TRANSPARENT);
            String timeStr = formatTime(msg.createdAt);
            boolean isImage = "IMAGE".equalsIgnoreCase(msg.type);
            boolean isAudio = "AUDIO".equalsIgnoreCase(msg.type);
            boolean isSticker = "STICKER".equalsIgnoreCase(msg.type);
            boolean isCall = !msg.deleted && "TEXT".equalsIgnoreCase(msg.type)
                    && msg.content != null && msg.content.startsWith("Cuộc gọi ") && msg.content.contains(" · Thời lượng ");
            boolean isFile = !msg.deleted && ("FILE".equals(msg.type) || "VIDEO".equals(msg.type));
            View card = holder.itemView.findViewById(R.id.fileCard);
            card.setVisibility(isFile ? View.VISIBLE : View.GONE);
            card.setTag(null);
            holder.itemView.findViewById(R.id.msgCallContainer).setVisibility(View.GONE);
            if (isFile || isCall) {
                View bubble = holder.itemView.findViewById(R.id.msgBubbleContainer);
                bubble.setBackgroundColor(Color.TRANSPARENT);
                bubble.setPadding(0,0,0,0);
                if (isFile) {
                    String url = resolveUrl(msg.content);
                    if (context instanceof ChatActivity) {
                        ChatActivity chat = (ChatActivity) context;
                        chat.files.bind(card, msg.content, attachmentHeaders(url).isEmpty() ? null : url,
                                chat.zoloApi.sessionFor(chat.chatAccountId, chat.chatSessionGeneration));
                    }
                }
            }
            boolean failed = PendingMessage.STATE_FAILED.equalsIgnoreCase(msg.deliveryState)
                    || "failed".equalsIgnoreCase(msg.deliveryState);
            boolean failedSticker = isSticker && failed;
            holder.itemView.setOnClickListener(failed ? view -> {
                if (isSticker) retrySticker.accept(msg); else retryOutbox.accept(msg);
            } : null);
            float density = context.getResources().getDisplayMetrics().density;

            holder.itemView.setOnLongClickListener(view -> {
                if (msg.deleted || msg.id <= 0) return false;
                onMessageAction.onLongPress(msg);
                return true;
            });

            if (holder instanceof SentVH) {
                SentVH h = (SentVH) holder;
                h.time.setText(timeStr);
                h.deliveryStatus.setText(deliveryLabel(h.itemView.getContext(), msg, failed));
                h.deliveryStatus.setVisibility(shouldShowDeliveryStatus(position, msg, failed)
                        ? View.VISIBLE : View.GONE);
                h.deliveryStatus.setTextColor(ContextCompat.getColor(context,
                        failed ? R.color.zolo_error : R.color.preview_text_muted));

                if (isSticker) {
                    if (h.bubbleContainer != null) {
                        h.bubbleContainer.setBackgroundColor(Color.TRANSPARENT);
                        h.bubbleContainer.setPadding(0, 0, 0, 0);
                    }
                    h.image.setVisibility(View.VISIBLE);
                    int size = (int) (120 * density);
                    h.image.getLayoutParams().width = size;
                    h.image.getLayoutParams().height = size;
                    h.image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.VISIBLE);
                    h.image.setOnClickListener(null);
                    bindSticker(h.image, msg.content);
                } else if (isImage) {
                    if (h.bubbleContainer != null) {
                        applySentBubbleBackground(h.bubbleContainer);
                        h.bubbleContainer.setPadding((int)(12 * density), (int)(8 * density), (int)(12 * density), (int)(6 * density));
                    }
                    h.image.setVisibility(View.VISIBLE);
                    h.image.getLayoutParams().width = (int) (220 * density);
                    h.image.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    h.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.VISIBLE);
                    bindImage(h.image, msg.content);
                    h.image.setOnClickListener(v -> showFullScreenImage(msg.content));
                } else if (isAudio) {
                    if (h.bubbleContainer != null) {
                        applySentBubbleBackground(h.bubbleContainer);
                        h.bubbleContainer.setPadding((int)(12 * density), (int)(8 * density), (int)(12 * density), (int)(6 * density));
                    }
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.VISIBLE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.VISIBLE);
                    String audio = resolveUrl(msg.content);
                    voicePlayer.bind(h.audioContainer, audio, attachmentHeaders(audio));
                } else if (isCall || isFile) {
                    if (isCall) bindCallHistory(h.callContainer, h.callIcon, h.callTitle, h.callDetails, msg.content);
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.GONE);
                } else {
                    if (h.bubbleContainer != null) {
                        applySentBubbleBackground(h.bubbleContainer);
                        h.bubbleContainer.setPadding((int)(12 * density), (int)(8 * density), (int)(12 * density), (int)(6 * density));
                    }
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.VISIBLE);
                    h.time.setVisibility(View.VISIBLE);
                    h.content.setText(msg.deleted ? h.itemView.getContext().getString(R.string.message_deleted) : ZaloEmojiRenderer.render(h.content, msg.content));
                    h.content.setAlpha(msg.deleted ? 0.6f : 1.0f);
                }
            } else if (holder instanceof ReceivedVH) {
                ReceivedVH h = (ReceivedVH) holder;
                String sName = msg.senderName != null && !msg.senderName.isEmpty() ? msg.senderName : h.itemView.getContext().getString(R.string.chat_user);
                if (directNickname != null && directTargetId > 0 && msg.senderId == directTargetId) {
                    sName = directNickname;
                }
                h.senderName.setText(sName);
                h.time.setText(timeStr);
                if (h.avatar != null) {
                    h.avatar.setText(sName.length() > 0 ? String.valueOf(sName.charAt(0)).toUpperCase() : "?");
                }

                if (isSticker) {
                    if (h.bubbleContainer != null) {
                        h.bubbleContainer.setBackgroundColor(Color.TRANSPARENT);
                        h.bubbleContainer.setPadding(0, 0, 0, 0);
                    }
                    h.senderName.setVisibility(View.GONE);
                    h.image.setVisibility(View.VISIBLE);
                    int size = (int) (120 * density);
                    h.image.getLayoutParams().width = size;
                    h.image.getLayoutParams().height = size;
                    h.image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.GONE);
                    h.image.setOnClickListener(null);
                    bindSticker(h.image, msg.content);
                } else if (isImage) {
                    if (h.bubbleContainer != null) {
                        h.bubbleContainer.setBackgroundResource(R.drawable.bg_chat_bubble_received);
                        h.bubbleContainer.setPadding((int)(12 * density), (int)(6 * density), (int)(12 * density), (int)(6 * density));
                    }
                    h.senderName.setVisibility(View.VISIBLE);
                    h.image.setVisibility(View.VISIBLE);
                    h.image.getLayoutParams().width = (int) (220 * density);
                    h.image.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    h.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.VISIBLE);
                    bindImage(h.image, msg.content);
                    h.image.setOnClickListener(v -> showFullScreenImage(msg.content));
                } else if (isAudio) {
                    if (h.bubbleContainer != null) {
                        h.bubbleContainer.setBackgroundResource(R.drawable.bg_chat_bubble_received);
                        h.bubbleContainer.setPadding((int)(12 * density), (int)(6 * density), (int)(12 * density), (int)(6 * density));
                    }
                    h.senderName.setVisibility(View.VISIBLE);
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.VISIBLE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.VISIBLE);
                    String audio = resolveUrl(msg.content);
                    voicePlayer.bind(h.audioContainer, audio, attachmentHeaders(audio));
                } else if (isCall || isFile) {
                    if (isCall) bindCallHistory(h.callContainer, h.callIcon, h.callTitle, h.callDetails, msg.content);
                    h.senderName.setVisibility(View.VISIBLE);
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    h.time.setVisibility(View.VISIBLE);
                } else {
                    if (h.bubbleContainer != null) {
                        h.bubbleContainer.setBackgroundResource(R.drawable.bg_chat_bubble_received);
                        h.bubbleContainer.setPadding((int)(12 * density), (int)(6 * density), (int)(12 * density), (int)(6 * density));
                    }
                    h.senderName.setVisibility(View.VISIBLE);
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.VISIBLE);
                    h.time.setVisibility(View.VISIBLE);
                    h.content.setText(msg.deleted ? h.itemView.getContext().getString(R.string.message_deleted) : ZaloEmojiRenderer.render(h.content, msg.content));
                    h.content.setAlpha(msg.deleted ? 0.6f : 1.0f);
                }
            }
        }

        private String deliveryLabel(Context context, ChatApi.MessageDto msg, boolean failed) {
            if (failed) return context.getString(R.string.chat_send_failed_retry);
            if ("pending".equalsIgnoreCase(msg.deliveryState)
                    || PendingMessage.STATE_SENDING.equalsIgnoreCase(msg.deliveryState)) {
                return context.getString(R.string.chat_sending);
            }
            if ("READ".equalsIgnoreCase(msg.deliveryState)) return context.getString(R.string.chat_read);
            if ("DELIVERED".equalsIgnoreCase(msg.deliveryState)) return context.getString(R.string.chat_delivered);
            return context.getString(R.string.chat_sent);
        }

        private boolean shouldShowDeliveryStatus(int position, ChatApi.MessageDto message, boolean failed) {
            if (failed) return true;
            if (message.senderId != myUserId) return false;
            int latestConfirmedOutgoing = -1;
            int latestPendingOutgoing = -1;
            for (int i = messages.size() - 1; i >= 0; i--) {
                ChatApi.MessageDto candidate = messages.get(i);
                if (candidate.senderId != myUserId) continue;
                if (latestConfirmedOutgoing < 0 && candidate.id > 0) latestConfirmedOutgoing = i;
                if (latestPendingOutgoing < 0 && candidate.id <= 0
                        && ("pending".equalsIgnoreCase(candidate.deliveryState)
                        || PendingMessage.STATE_SENDING.equalsIgnoreCase(candidate.deliveryState))) {
                    latestPendingOutgoing = i;
                }
                if (latestConfirmedOutgoing >= 0 && latestPendingOutgoing >= 0) break;
            }
            if (position == latestPendingOutgoing) return true;
            return position == latestConfirmedOutgoing;
        }

        void markDeliveredThrough(long lastDeliveredMessageId) {
            updateReceiptThrough(lastDeliveredMessageId, "DELIVERED");
        }

        void markReadThrough(long lastReadMessageId) {
            updateReceiptThrough(lastReadMessageId, "READ");
        }

        void refreshGroupReadReceipts(java.util.function.LongPredicate allMembersRead) {
            for (int i = 0; i < messages.size(); i++) {
                ChatApi.MessageDto message = messages.get(i);
                if (message.senderId != myUserId || message.id <= 0) continue;
                String state = message.deliveryState == null ? "" : message.deliveryState;
                // READ is durable and monotonic for this message; temporary loss of
                // member cursors during activity recreation must never downgrade it.
                String expected = allMembersRead.test(message.id) ? "READ" : state;
                if (!expected.equalsIgnoreCase(state)) {
                    message.deliveryState = expected.isEmpty() ? null : expected;
                    notifyItemChanged(i);
                }
            }
        }

        long newestServerMessageId() {
            long newest = 0;
            for (ChatApi.MessageDto message : messages) if (message.id > newest) newest = message.id;
            return newest;
        }

        private void updateReceiptThrough(long lastMessageId, String state) {
            for (int i = 0; i < messages.size(); i++) {
                ChatApi.MessageDto message = messages.get(i);
                if (message.senderId != myUserId || message.id <= 0 || message.id > lastMessageId) continue;
                if ("READ".equalsIgnoreCase(message.deliveryState)) continue;
                message.deliveryState = state;
                notifyItemChanged(i);
            }
        }


        private void bindCallHistory(View container, ImageView icon, TextView title,
                                     TextView details, String content) {
            String[] parts = content.split(" · ");
            title.setText(parts.length > 0 ? parts[0] : "Cuộc gọi");
            StringBuilder detail = new StringBuilder();
            for (int i = 1; i < parts.length; i++) {
                if (detail.length() > 0) detail.append(" · ");
                detail.append(parts[i].replace("Thời lượng ", ""));
            }
            details.setText(detail.toString());
            icon.setImageResource(content.startsWith("Cuộc gọi video")
                    ? R.drawable.ic_videocam : R.drawable.ic_call_phone);
            container.setVisibility(View.VISIBLE);

        }

        private void bindSticker(ImageView imageView, String path) {
            if (path != null && path.contains("sticker_")) {
                int lastSlash = path.lastIndexOf('/');
                String fileName = lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
                Bitmap cached = BITMAP_CACHE.get("asset_sticker_" + fileName);
                if (cached != null) {
                    imageView.setImageBitmap(cached);
                    return;
                }
                try (InputStream is = context.getAssets().open("stickers/" + fileName)) {
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    if (bmp != null) {
                        BITMAP_CACHE.put("asset_sticker_" + fileName, bmp);
                        imageView.setImageBitmap(bmp);
                        return;
                    }
                } catch (Exception ignored) {}
            }
            bindImage(imageView, path);
        }

        private String resolveUrl(String path) {
            if (path == null) return "";
            if (new File(path).isFile()) return path;
            if (path.startsWith("http://") || path.startsWith("https://")) return path;
            if (!path.startsWith("/")) path = "/" + path;
            return apiBaseUrl + path;
        }

        private java.util.Map<String, String> attachmentHeaders(String url) {
            String prefix = apiBaseUrl + "/";
            if (!url.startsWith(prefix)) return java.util.Collections.emptyMap();
            String path = url.substring(prefix.length());
            if (!path.matches("(?:api/v1/media/files|uploads)/[0-9]+_[a-fA-F0-9]{12}_[a-zA-Z0-9_.-]+")) {
                return java.util.Collections.emptyMap();
            }
            String token = ZoloApi.get(context).getAccessToken();
            return java.util.Collections.singletonMap("Authorization", "Bearer " + (token == null ? "" : token));
        }

        private void showFullScreenImage(String path) {
            if (path == null || path.trim().isEmpty()) return;
            String fullUrl = resolveUrl(path);
            android.app.Dialog dialog = new android.app.Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            FrameLayout root = new FrameLayout(context);
            root.setBackgroundColor(Color.BLACK);

            ImageView fullImage = new ImageView(context);
            fullImage.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            fullImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
            fullImage.setOnClickListener(v -> dialog.dismiss());
            root.addView(fullImage);

            TextView closeBtn = new TextView(context);
            closeBtn.setText("✕");
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setTextSize(22f);
            int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
            closeBtn.setPadding(pad, pad, pad, pad);
            FrameLayout.LayoutParams closeParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            closeParams.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
            closeBtn.setLayoutParams(closeParams);
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            root.addView(closeBtn);

            dialog.setContentView(root);
            dialog.show();

            java.util.Map<String, String> headers = attachmentHeaders(fullUrl);
            Bitmap cached = headers.isEmpty() ? BITMAP_CACHE.get(fullUrl) : null;
            if (cached != null) {
                fullImage.setImageBitmap(cached);
                return;
            }
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    if (new File(fullUrl).isFile()) {
                        Bitmap bitmap = BitmapFactory.decodeFile(fullUrl);
                        if (bitmap != null) fullImage.post(() -> fullImage.setImageBitmap(bitmap));
                        return;
                    }
                    URL url = new URL(fullUrl);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(10000);
                    if (!headers.isEmpty()) {
                        conn.setInstanceFollowRedirects(false);
                        conn.setUseCaches(false);
                        conn.setRequestProperty("Authorization", headers.get("Authorization"));
                    }
                    conn.setDoInput(true);
                    conn.connect();
                    try (InputStream input = conn.getInputStream()) {
                        Bitmap bitmap = BitmapFactory.decodeStream(input);
                        if (bitmap != null) fullImage.post(() -> fullImage.setImageBitmap(bitmap));
                    } finally {
                        conn.disconnect();
                    }
                } catch (Exception ignored) {}
            });
        }

        private void bindImage(ImageView imageView, String path) {
            String fullUrl = resolveUrl(path);
            imageView.setTag(fullUrl);

            java.util.Map<String, String> headers = attachmentHeaders(fullUrl);
            Bitmap cached = headers.isEmpty() ? BITMAP_CACHE.get(fullUrl) : null;
            if (cached != null) {
                imageView.setImageBitmap(cached);
                return;
            }

            imageView.setImageResource(R.drawable.ic_attach_file);
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    if (new File(fullUrl).isFile()) {
                        Bitmap bitmap = BitmapFactory.decodeFile(fullUrl);
                        if (bitmap != null) {
                            BITMAP_CACHE.put(fullUrl, bitmap);
                            imageView.post(() -> { if (fullUrl.equals(imageView.getTag())) imageView.setImageBitmap(bitmap); });
                        }
                        return;
                    }
                    URL url = new URL(fullUrl);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(10000);
                    if (!headers.isEmpty()) {
                        conn.setInstanceFollowRedirects(false);
                        conn.setUseCaches(false);
                        conn.setRequestProperty("Authorization", headers.get("Authorization"));
                    }
                    conn.setDoInput(true);
                    conn.connect();
                    try (InputStream input = conn.getInputStream()) {
                        Bitmap bitmap = BitmapFactory.decodeStream(input);
                        if (bitmap != null) {
                            if (headers.isEmpty()) BITMAP_CACHE.put(fullUrl, bitmap);
                            imageView.post(() -> {
                                if (fullUrl.equals(imageView.getTag()) && headers.equals(attachmentHeaders(fullUrl))) {
                                    imageView.setImageBitmap(bitmap);
                                }
                            });
                        }
                    } finally {
                        conn.disconnect();
                    }
                } catch (Exception ignored) {}
            });
        }

        @Override
        public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
            holder.itemView.findViewById(R.id.fileCard).setTag(null);
            voicePlayer.unbind(holder.itemView.findViewById(R.id.msgAudioContainer));
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemCount() {
            return messages.size();
        }

        private String formatTime(String raw) {
            if (raw == null || raw.length() < 16) return "";
            try {
                // Server timestamps are UTC (Z); display them in the device's
                // local time zone instead of slicing the UTC string.
                java.time.Instant instant = java.time.Instant.parse(raw);
                return java.time.format.DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())
                        .withZone(java.time.ZoneId.systemDefault()).format(instant);
            } catch (Exception e) {
                try {
                    java.text.SimpleDateFormat server = new java.text.SimpleDateFormat(
                            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
                    server.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
                    return new java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                            .format(server.parse(raw));
                } catch (Exception ignored) { return ""; }
            }
        }

        static class SentVH extends RecyclerView.ViewHolder {
            TextView content, time, deliveryStatus;
            TextView callTitle, callDetails;
            ImageView image, callIcon;
            LinearLayout audioContainer;
            View callContainer;
            ImageButton playBtn;
            View bubbleContainer;
            SentVH(@NonNull View v) {
                super(v);
                bubbleContainer = v.findViewById(R.id.msgBubbleContainer);
                content = v.findViewById(R.id.msgContent);
                time = v.findViewById(R.id.msgTime);
                deliveryStatus = v.findViewById(R.id.msgDeliveryStatus);
                image = v.findViewById(R.id.msgImage);
                audioContainer = v.findViewById(R.id.msgAudioContainer);
                callContainer = v.findViewById(R.id.msgCallContainer);
                callIcon = v.findViewById(R.id.msgCallIcon);
                callTitle = v.findViewById(R.id.msgCallTitle);
                callDetails = v.findViewById(R.id.msgCallDetails);
                playBtn = v.findViewById(R.id.msgPlayBtn);
            }
        }

        static class ReceivedVH extends RecyclerView.ViewHolder {
            TextView senderName, content, time, avatar;
            TextView callTitle, callDetails;
            ImageView image, callIcon;
            LinearLayout audioContainer;
            View callContainer;
            ImageButton playBtn;
            View bubbleContainer;
            ReceivedVH(@NonNull View v) {
                super(v);
                bubbleContainer = v.findViewById(R.id.msgBubbleContainer);
                senderName = v.findViewById(R.id.msgSenderName);
                content = v.findViewById(R.id.msgContent);
                time = v.findViewById(R.id.msgTime);
                image = v.findViewById(R.id.msgImage);
                audioContainer = v.findViewById(R.id.msgAudioContainer);
                callContainer = v.findViewById(R.id.msgCallContainer);
                callIcon = v.findViewById(R.id.msgCallIcon);
                callTitle = v.findViewById(R.id.msgCallTitle);
                callDetails = v.findViewById(R.id.msgCallDetails);
                playBtn = v.findViewById(R.id.msgPlayBtn);
                avatar = v.findViewById(R.id.msgAvatar);
            }
        }
    }
}
