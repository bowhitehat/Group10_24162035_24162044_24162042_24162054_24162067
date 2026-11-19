package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChatActivity extends AppCompatActivity {
    private static final String EXTRA_CONV_ID = "zolo.chat.conv_id";
    private static final String EXTRA_CONV_NAME = "zolo.chat.conv_name";
    private static final String EXTRA_SPACE_ID = "zolo.chat.space_id";
    private static final int REQ_PICK_ATTACHMENT = 201;
    private static final int REQ_RECORD_AUDIO = 202;

    private static final ExecutorService MEDIA_EXECUTOR = Executors.newFixedThreadPool(4);
    private static final LruCache<String, Bitmap> BITMAP_CACHE = new LruCache<String, Bitmap>(
            (int) (Runtime.getRuntime().maxMemory() / 1024 / 8)) {
        @Override
        protected int sizeOf(String key, Bitmap bitmap) {
            return bitmap.getByteCount() / 1024;
        }
    };

    private long conversationId;
    private String convName;
    private long spaceId;
    private RecyclerView recyclerView;
    private MessageAdapter adapter;
    private EditText inputField;
    private ImageButton sendButton;
    private ImageButton attachButton;
    private ImageButton voiceButton;
    private ImageButton voiceCancelButton;
    private ImageButton audioCallButton;
    private ImageButton videoCallButton;
    private ImageButton stickerButton;
    private android.widget.LinearLayout stickerPanel;
    private boolean isStickerPanelOpen = false;
    private TextView typingIndicator;
    private ChatApi chatApi;
    private SharedSocketManager socketManager;
    private ZoloApi zoloApi;
    private long myUserId;
    private boolean isLoadingMore = false;
    private Long oldestMessageId = null;

    private MediaRecorder mediaRecorder = null;
    private File voiceFile = null;
    private boolean isRecordingVoice = false;
    private static MediaPlayer activeMediaPlayer = null;

    private final Runnable typingStopRunnable = () -> {
        if (socketManager != null) socketManager.sendTyping(conversationId, false);
    };

    public static Intent newIntent(Context context, long conversationId, String convName) {
        return newIntent(context, conversationId, convName, 0);
    }

    public static Intent newIntent(Context context, long conversationId, String convName,
                                   long spaceId) {
        return new Intent(context, ChatActivity.class)
                .putExtra(EXTRA_CONV_ID, conversationId)
                .putExtra(EXTRA_CONV_NAME, convName)
                .putExtra(EXTRA_SPACE_ID, spaceId);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);

        EdgeToEdge.enable(this);
        View chatRoot = findViewById(R.id.chatRoot);
        ViewCompat.setOnApplyWindowInsetsListener(chatRoot, (v, windowInsets) -> {
            Insets insets = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime()
            );
            v.setPadding(insets.left, insets.top, insets.right, insets.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        conversationId = getIntent().getLongExtra(EXTRA_CONV_ID, 0);
        convName = getIntent().getStringExtra(EXTRA_CONV_NAME);
        spaceId = getIntent().getLongExtra(EXTRA_SPACE_ID, 0);

        TextView title = findViewById(R.id.chatTitle);
        title.setText(convName != null && !convName.isEmpty() ? convName : "Trò chuyện");

        ImageButton backBtn = findViewById(R.id.chatBackButton);
        backBtn.setOnClickListener(v -> finish());

        typingIndicator = findViewById(R.id.chatTypingIndicator);
        recyclerView = findViewById(R.id.chatRecycler);
        inputField = findViewById(R.id.chatInput);
        sendButton = findViewById(R.id.chatSendButton);
        attachButton = findViewById(R.id.chatAttachButton);
        voiceButton = findViewById(R.id.chatVoiceButton);
        voiceCancelButton = findViewById(R.id.chatVoiceCancelButton);
        stickerButton = findViewById(R.id.chatStickerButton);
        stickerPanel = findViewById(R.id.chatStickerPanel);
        if (voiceCancelButton != null) voiceCancelButton.setOnClickListener(v -> cancelVoiceRecording());
        audioCallButton = findViewById(R.id.chatAudioCallButton);
        videoCallButton = findViewById(R.id.chatVideoCallButton);

        // Set avatar initial from name
        TextView avatarView = findViewById(R.id.chatAvatarText);
        if (avatarView != null && convName != null && !convName.isEmpty()) {
            avatarView.setText(String.valueOf(convName.charAt(0)).toUpperCase());
        }

        zoloApi = ZoloApi.get(this);
        String baseUrl = getString(R.string.zolo_api_url);
        chatApi = new ChatApi(baseUrl, zoloApi);

        myUserId = extractUserIdFromToken(zoloApi.getAccessToken());

        adapter = new MessageAdapter(myUserId, baseUrl, message -> {
            if (spaceId <= 0 || message.id <= 0) return;
            new AlertDialog.Builder(this)
                    .setTitle("Tin nhắn")
                    .setItems(new String[]{"Tạo công việc từ tin nhắn"}, (dialog, which) ->
                            startActivity(CollaborationActivity.forMessage(
                                    this, spaceId, message.id)))
                    .setNegativeButton("Đóng", null)
                    .show();
        });
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);

        recyclerView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom < oldBottom && adapter != null && adapter.getItemCount() > 0) {
                recyclerView.post(() -> recyclerView.scrollToPosition(adapter.getItemCount() - 1));
            }
        });

        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (dy < 0 && !isLoadingMore && !rv.canScrollVertically(-1)) {
                    loadMoreMessages();
                }
            }
        });

        inputField.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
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

        if (attachButton != null) {
            attachButton.setOnClickListener(v -> pickAttachment());
        }

        if (voiceButton != null) {
            voiceButton.setOnClickListener(v -> toggleVoiceRecording());
        }

        // Sticker button toggle panel
        if (stickerButton != null && stickerPanel != null) {
            stickerButton.setOnClickListener(v -> {
                isStickerPanelOpen = !isStickerPanelOpen;
                stickerPanel.setVisibility(isStickerPanelOpen ? View.VISIBLE : View.GONE);
            });
            // Tap on emoji rows to send sticker
            for (int i = 0; i < stickerPanel.getChildCount(); i++) {
                android.view.View child = stickerPanel.getChildAt(i);
                if (child instanceof TextView) {
                    ((TextView) child).setOnClickListener(v -> {
                        String emoji = ((TextView) v).getText().toString().trim();
                        // Insert first emoji touched into input, or send directly
                        String current = inputField.getText().toString();
                        inputField.setText(current + emoji);
                        inputField.setSelection(inputField.getText().length());
                        isStickerPanelOpen = false;
                        stickerPanel.setVisibility(View.GONE);
                    });
                }
            }
        }

        if (audioCallButton != null) {
            audioCallButton.setOnClickListener(v -> {
                startActivity(CallActivity.newIntent(this, conversationId, 0, convName, "AUDIO", false, 0));
            });
        }

        if (videoCallButton != null) {
            videoCallButton.setOnClickListener(v -> {
                startActivity(CallActivity.newIntent(this, conversationId, 0, convName, "VIDEO", false, 0));
            });
        }

        setupSocket();
        loadInitialMessages();
    }

    private void setupSocket() {
        String baseUrl = getString(R.string.zolo_api_url);
        socketManager = SharedSocketManager.get(this);
        socketManager.claimChat(this);

        socketManager.setMessageListener(msg -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (msg.conversationId == conversationId) {
                adapter.addMessage(msg);
                recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
                socketManager.markRead(conversationId, msg.id);
            }
        }));

        socketManager.setTypingListener((userId, isTyping) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (userId != myUserId) {
                typingIndicator.setVisibility(isTyping ? View.VISIBLE : View.GONE);
            }
        }));

        socketManager.setCallListener((call, caller) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            String callerName = caller != null ? caller.optString("displayName", "Bạn bè") : "Bạn bè";
            String callType = call != null ? call.optString("type", "AUDIO") : "AUDIO";
            long callId = call != null ? call.optLong("id", 0) : 0;
            long callerId = caller != null ? caller.optLong("id", 0) : 0;
            String signalingRoomId = call != null ? call.optString("signalingRoomId", "") : "";
            startActivity(CallActivity.newIntent(this, conversationId, callerId, callerName, callType, true, callId, signalingRoomId));
        }));

        socketManager.connect();
        socketManager.joinConversation(this, conversationId);
    }

    private void showIncomingCallDialog(JSONObject call, JSONObject caller) {
        String callerName = caller.optString("displayName", "Bạn bè");
        String callType = call.optString("type", "AUDIO");
        long callId = call.optLong("id", 0);

        new AlertDialog.Builder(this)
                .setTitle("Cuộc gọi đến")
                .setMessage(callerName + " đang gọi " + (callType.equals("VIDEO") ? "Video" : "Thoại") + "...")
                .setPositiveButton("Trả lời", (dialog, which) -> {
                    startActivity(CallActivity.newIntent(this, conversationId, caller.optLong("id", 0), callerName, callType, true, callId));
                })
                .setNegativeButton("Từ chối", (dialog, which) -> dialog.dismiss())
                .setCancelable(false)
                .show();
    }

    private void pickAttachment() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*", "audio/*", "application/*"});
        startActivityForResult(intent, REQ_PICK_ATTACHMENT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_ATTACHMENT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            uploadAndSendAttachment(data.getData());
        }
    }

    private void uploadAndSendAttachment(Uri uri) {
        Toast.makeText(this, "Đang tải tệp lên...", Toast.LENGTH_SHORT).show();
        MEDIA_EXECUTOR.execute(() -> {
            try {
                String fileName = getFileName(uri);
                File tempFile = new File(getCacheDir(), "upload_" + System.currentTimeMillis() + "_" + fileName);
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

                if ("IMAGE".equals(type)) {
                    try {
                        Bitmap localBmp = BitmapFactory.decodeFile(tempFile.getAbsolutePath());
                        if (localBmp != null) {
                            BITMAP_CACHE.put(tempFile.getAbsolutePath(), localBmp);
                        }
                    } catch (Throwable ignored) {}
                }

                JSONObject res = chatApi.uploadMedia(tempFile, type);
                String publicUrl = res.optString("publicUrl");
                long attId = res.optLong("id");
                String clientId = UUID.randomUUID().toString();

                if ("IMAGE".equals(type)) {
                    Bitmap cached = BITMAP_CACHE.get(tempFile.getAbsolutePath());
                    if (cached != null && adapter != null) {
                        BITMAP_CACHE.put(adapter.resolveUrl(publicUrl), cached);
                    }
                }

                ChatApi.MessageDto opt = new ChatApi.MessageDto();
                opt.id = -System.currentTimeMillis();
                opt.conversationId = conversationId;
                opt.senderId = myUserId;
                opt.senderName = "Tôi";
                opt.content = publicUrl;
                opt.type = type;
                opt.attachmentId = attId;
                opt.clientMessageId = clientId;
                opt.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    adapter.addMessage(opt);
                    recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
                });

                if (socketManager != null && socketManager.isConnected()) {
                    socketManager.sendMessage(conversationId, publicUrl, clientId, null, type, attId);
                } else {
                    ChatApi.MessageDto msg = chatApi.sendMessage(conversationId, publicUrl, clientId, null, type, attId);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        adapter.addMessage(msg);
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "Lỗi tải tệp: " + e.getMessage(), Toast.LENGTH_SHORT).show();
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

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoiceRecording();
            } else {
                Toast.makeText(this, "Cần cấp quyền Micro để ghi âm thoại", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void toggleVoiceRecording() {
        if (isRecordingVoice) {
            stopAndSendVoice();
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.RECORD_AUDIO}, REQ_RECORD_AUDIO);
                return;
            }
            startVoiceRecording();
        }
    }

    private void startVoiceRecording() {
        try {
            voiceFile = new File(getCacheDir(), "voice_" + System.currentTimeMillis() + ".m4a");
            mediaRecorder = new MediaRecorder();
            mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            mediaRecorder.setAudioEncodingBitRate(96000);
            mediaRecorder.setAudioSamplingRate(44100);
            mediaRecorder.setOutputFile(voiceFile.getAbsolutePath());
            mediaRecorder.prepare();
            mediaRecorder.start();
            isRecordingVoice = true;
            if (voiceButton != null) voiceButton.setImageResource(R.drawable.ic_pause);
            if (voiceCancelButton != null) voiceCancelButton.setVisibility(View.VISIBLE);
            if (inputField != null) inputField.setHint("Đang ghi âm... (Bấm đỏ để hủy, Mic để gửi)");
            Toast.makeText(this, "Đang ghi âm... Bấm nút đỏ để hủy, Mic để gửi", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Không thể mở micro: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void cancelVoiceRecording() {
        try {
            if (mediaRecorder != null) {
                mediaRecorder.stop();
                mediaRecorder.release();
                mediaRecorder = null;
            }
        } catch (Exception ignored) {}
        if (voiceFile != null && voiceFile.exists()) {
            voiceFile.delete();
            voiceFile = null;
        }
        isRecordingVoice = false;
        if (voiceButton != null) voiceButton.setImageResource(R.drawable.ic_mic);
        if (voiceCancelButton != null) voiceCancelButton.setVisibility(View.GONE);
        if (inputField != null) inputField.setHint(R.string.chat_input_hint);
        Toast.makeText(this, "Đã hủy ghi âm", Toast.LENGTH_SHORT).show();
    }

    private void stopAndSendVoice() {
        try {
            if (mediaRecorder != null) {
                mediaRecorder.stop();
                mediaRecorder.release();
                mediaRecorder = null;
            }
        } catch (Exception ignored) {}
        isRecordingVoice = false;
        if (voiceButton != null) voiceButton.setImageResource(R.drawable.ic_mic);
        if (voiceCancelButton != null) voiceCancelButton.setVisibility(View.GONE);
        if (inputField != null) inputField.setHint(R.string.chat_input_hint);

        if (voiceFile != null && voiceFile.exists() && voiceFile.length() > 0) {
            File toUpload = voiceFile;
            Toast.makeText(this, "Đang gửi tin nhắn thoại...", Toast.LENGTH_SHORT).show();
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    JSONObject res = chatApi.uploadMedia(toUpload, "AUDIO");
                    String publicUrl = res.optString("publicUrl");
                    long attId = res.optLong("id");
                    String clientId = UUID.randomUUID().toString();

                    ChatApi.MessageDto opt = new ChatApi.MessageDto();
                    opt.id = -System.currentTimeMillis();
                    opt.conversationId = conversationId;
                    opt.senderId = myUserId;
                    opt.senderName = "Tôi";
                    opt.content = publicUrl;
                    opt.type = "AUDIO";
                    opt.attachmentId = attId;
                    opt.clientMessageId = clientId;
                    opt.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());

                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        adapter.addMessage(opt);
                        recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
                    });

                    if (socketManager != null && socketManager.isConnected()) {
                        socketManager.sendMessage(conversationId, publicUrl, clientId, null, "AUDIO", attId);
                    } else {
                        ChatApi.MessageDto msg = chatApi.sendMessage(conversationId, publicUrl, clientId, null, "AUDIO", attId);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            adapter.addMessage(msg);
                        });
                    }
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            Toast.makeText(this, "Lỗi gửi voice: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
        }
    }

    private void loadInitialMessages() {
        ZoloApi.IO.execute(() -> {
            try {
                List<ChatApi.MessageDto> msgs = chatApi.getMessages(conversationId, null, 30);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!msgs.isEmpty()) {
                        oldestMessageId = msgs.get(0).id;
                        adapter.setMessages(msgs);
                        recyclerView.scrollToPosition(adapter.getItemCount() - 1);
                        ChatApi.MessageDto last = msgs.get(msgs.size() - 1);
                        if (socketManager != null) socketManager.markRead(conversationId, last.id);
                    }
                });
            } catch (IOException | JSONException ignored) {}
        });
    }

    private void loadMoreMessages() {
        if (oldestMessageId == null || oldestMessageId <= 1) return;
        isLoadingMore = true;
        ZoloApi.IO.execute(() -> {
            try {
                List<ChatApi.MessageDto> msgs = chatApi.getMessages(conversationId, oldestMessageId, 30);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    isLoadingMore = false;
                    if (!msgs.isEmpty()) {
                        oldestMessageId = msgs.get(0).id;
                        adapter.prependMessages(msgs);
                    }
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> isLoadingMore = false);
            }
        });
    }

    private void sendMessage() {
        String text = inputField.getText().toString().trim();
        if (text.isEmpty()) return;
        inputField.setText("");
        String clientId = UUID.randomUUID().toString();

        // Optimistic UI: display immediately
        ChatApi.MessageDto opt = new ChatApi.MessageDto();
        opt.id = -System.currentTimeMillis();
        opt.conversationId = conversationId;
        opt.senderId = myUserId;
        opt.senderName = "Tôi";
        opt.content = text;
        opt.type = "TEXT";
        opt.clientMessageId = clientId;
        opt.createdAt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).format(new Date());

        adapter.addMessage(opt);
        recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);

        if (socketManager != null && socketManager.isConnected()) {
            socketManager.sendMessage(conversationId, text, clientId, null, "TEXT", null);
        } else {
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    ChatApi.MessageDto msg = chatApi.sendMessage(conversationId, text, clientId, null, "TEXT", null);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        adapter.addMessage(msg);
                    });
                } catch (IOException | JSONException e) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) {
                            Toast.makeText(this, "Gửi thất bại: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
        }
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
    protected void onDestroy() {
        super.onDestroy();
        if (activeMediaPlayer != null) {
            try {
                activeMediaPlayer.stop();
                activeMediaPlayer.release();
            } catch (Exception ignored) {}
            activeMediaPlayer = null;
        }
        if (socketManager != null) {
            socketManager.leaveConversation(this, conversationId);
            socketManager.clearChatListeners(this);
        }
    }

    // --- MessageAdapter ---
    static class MessageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_SENT = 1;
        private static final int TYPE_RECEIVED = 2;
        private final List<ChatApi.MessageDto> messages = new ArrayList<>();
        private final long myUserId;
        private final String apiBaseUrl;
        private final OnMessageAction onMessageAction;

        interface OnMessageAction { void onLongPress(ChatApi.MessageDto message); }

        MessageAdapter(long myUserId, String apiBaseUrl, OnMessageAction onMessageAction) {
            this.myUserId = myUserId;
            this.apiBaseUrl = apiBaseUrl.replaceAll("/api/v1.*$", "");
            this.onMessageAction = onMessageAction;
        }

        void setMessages(List<ChatApi.MessageDto> msgs) {
            messages.clear();
            messages.addAll(msgs);
            notifyDataSetChanged();
        }

        void addMessage(ChatApi.MessageDto msg) {
            for (int i = 0; i < messages.size(); i++) {
                ChatApi.MessageDto m = messages.get(i);
                if (m.id > 0 && m.id == msg.id) return;
                if (msg.clientMessageId != null && msg.clientMessageId.equals(m.clientMessageId)) {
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
            ChatApi.MessageDto msg = messages.get(position);
            String timeStr = formatTime(msg.createdAt);
            boolean isImage = "IMAGE".equalsIgnoreCase(msg.type);
            boolean isAudio = "AUDIO".equalsIgnoreCase(msg.type);
            holder.itemView.setOnLongClickListener(view -> {
                if (msg.deleted || msg.id <= 0) return false;
                onMessageAction.onLongPress(msg);
                return true;
            });

            if (holder instanceof SentVH) {
                SentVH h = (SentVH) holder;
                h.time.setText(timeStr);

                if (isImage) {
                    h.image.setVisibility(View.VISIBLE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    bindImage(h.image, msg.content);
                } else if (isAudio) {
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.VISIBLE);
                    h.content.setVisibility(View.GONE);
                    h.playBtn.setOnClickListener(v -> playAudio(resolveUrl(msg.content), h.playBtn));
                } else {
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.VISIBLE);
                    h.content.setText(msg.deleted ? "Tin nhắn đã bị xóa" : msg.content);
                    h.content.setAlpha(msg.deleted ? 0.6f : 1.0f);
                }
            } else if (holder instanceof ReceivedVH) {
                ReceivedVH h = (ReceivedVH) holder;
                String sName = msg.senderName != null && !msg.senderName.isEmpty() ? msg.senderName : "Người dùng";
                h.senderName.setText(sName);
                h.time.setText(timeStr);
                // Avatar initial
                if (h.avatar != null) {
                    h.avatar.setText(sName.length() > 0 ? String.valueOf(sName.charAt(0)).toUpperCase() : "?");
                }

                if (isImage) {
                    h.image.setVisibility(View.VISIBLE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.GONE);
                    bindImage(h.image, msg.content);
                } else if (isAudio) {
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.VISIBLE);
                    h.content.setVisibility(View.GONE);
                    h.playBtn.setOnClickListener(v -> playAudio(resolveUrl(msg.content), h.playBtn));
                } else {
                    h.image.setVisibility(View.GONE);
                    h.audioContainer.setVisibility(View.GONE);
                    h.content.setVisibility(View.VISIBLE);
                    h.content.setText(msg.deleted ? "Tin nhắn đã bị xóa" : msg.content);
                    h.content.setAlpha(msg.deleted ? 0.6f : 1.0f);
                }
            }
        }

        private String resolveUrl(String path) {
            if (path == null) return "";
            if (path.startsWith("http://") || path.startsWith("https://")) return path;
            if (!path.startsWith("/")) path = "/" + path;
            return apiBaseUrl + path;
        }

        private void bindImage(ImageView imageView, String path) {
            String fullUrl = resolveUrl(path);
            imageView.setTag(fullUrl);

            Bitmap cached = BITMAP_CACHE.get(fullUrl);
            if (cached != null) {
                imageView.setImageBitmap(cached);
                return;
            }

            imageView.setImageResource(R.drawable.ic_attach_file);
            MEDIA_EXECUTOR.execute(() -> {
                try {
                    URL url = new URL(fullUrl);
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(10000);
                    conn.setDoInput(true);
                    conn.connect();
                    try (InputStream input = conn.getInputStream()) {
                        Bitmap bitmap = BitmapFactory.decodeStream(input);
                        if (bitmap != null) {
                            BITMAP_CACHE.put(fullUrl, bitmap);
                            imageView.post(() -> {
                                if (fullUrl.equals(imageView.getTag())) {
                                    imageView.setImageBitmap(bitmap);
                                }
                            });
                        }
                    }
                } catch (Exception ignored) {}
            });
        }

        private void playAudio(String audioUrl, ImageButton playBtn) {
            try {
                if (activeMediaPlayer != null) {
                    activeMediaPlayer.stop();
                    activeMediaPlayer.release();
                    activeMediaPlayer = null;
                }
                activeMediaPlayer = new MediaPlayer();
                activeMediaPlayer.setDataSource(audioUrl);
                activeMediaPlayer.prepareAsync();
                activeMediaPlayer.setOnPreparedListener(mp -> {
                    mp.start();
                    if (playBtn != null) playBtn.setImageResource(R.drawable.ic_pause);
                });
                activeMediaPlayer.setOnCompletionListener(mp -> {
                    if (playBtn != null) playBtn.setImageResource(R.drawable.ic_play);
                });
            } catch (Exception ignored) {}
        }

        @Override
        public int getItemCount() {
            return messages.size();
        }

        private String formatTime(String raw) {
            if (raw == null || raw.length() < 16) return "";
            try {
                String normalized = raw.replace("T", " ");
                return normalized.substring(11, 16);
            } catch (Exception e) {
                return "";
            }
        }

        static class SentVH extends RecyclerView.ViewHolder {
            TextView content, time;
            ImageView image;
            LinearLayout audioContainer;
            ImageButton playBtn;
            SentVH(@NonNull View v) {
                super(v);
                content = v.findViewById(R.id.msgContent);
                time = v.findViewById(R.id.msgTime);
                image = v.findViewById(R.id.msgImage);
                audioContainer = v.findViewById(R.id.msgAudioContainer);
                playBtn = v.findViewById(R.id.msgPlayBtn);
            }
        }

        static class ReceivedVH extends RecyclerView.ViewHolder {
            TextView senderName, content, time, avatar;
            ImageView image;
            LinearLayout audioContainer;
            ImageButton playBtn;
            ReceivedVH(@NonNull View v) {
                super(v);
                senderName = v.findViewById(R.id.msgSenderName);
                content = v.findViewById(R.id.msgContent);
                time = v.findViewById(R.id.msgTime);
                image = v.findViewById(R.id.msgImage);
                audioContainer = v.findViewById(R.id.msgAudioContainer);
                playBtn = v.findViewById(R.id.msgPlayBtn);
                avatar = v.findViewById(R.id.msgAvatar);
            }
        }
    }
}
