package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class ChatActivity extends AppCompatActivity {
    private static final String EXTRA_CONV_ID = "zolo.chat.conv_id";
    private static final String EXTRA_CONV_NAME = "zolo.chat.conv_name";

    private long conversationId;
    private RecyclerView recyclerView;
    private MessageAdapter adapter;
    private EditText inputField;
    private ImageButton sendButton;
    private TextView typingIndicator;
    private ChatApi chatApi;
    private ChatSocketManager socketManager;
    private ZoloApi zoloApi;
    private long myUserId;
    private boolean isLoadingMore = false;
    private Long oldestMessageId = null;
    private final Runnable typingStopRunnable = () -> {
        if (socketManager != null) socketManager.sendTyping(conversationId, false);
    };

    public static Intent newIntent(Context context, long conversationId, String convName) {
        return new Intent(context, ChatActivity.class)
                .putExtra(EXTRA_CONV_ID, conversationId)
                .putExtra(EXTRA_CONV_NAME, convName);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_chat);
        UiUtils.applyEdgeToEdge(this, findViewById(R.id.chatRoot));

        conversationId = getIntent().getLongExtra(EXTRA_CONV_ID, 0);
        String convName = getIntent().getStringExtra(EXTRA_CONV_NAME);

        TextView title = findViewById(R.id.chatTitle);
        title.setText(convName != null && !convName.isEmpty() ? convName : "Trò chuyện");

        ImageButton backBtn = findViewById(R.id.chatBackButton);
        backBtn.setOnClickListener(v -> finish());

        typingIndicator = findViewById(R.id.chatTypingIndicator);
        recyclerView = findViewById(R.id.chatRecycler);
        inputField = findViewById(R.id.chatInput);
        sendButton = findViewById(R.id.chatSendButton);

        zoloApi = ZoloApi.get(this);
        String baseUrl = getString(R.string.zolo_api_url);
        chatApi = new ChatApi(baseUrl, zoloApi);

        myUserId = extractUserIdFromToken(zoloApi.getAccessToken());

        adapter = new MessageAdapter(myUserId);
        LinearLayoutManager layoutManager = new LinearLayoutManager(this);
        layoutManager.setStackFromEnd(true);
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);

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

        setupSocket(baseUrl);
        loadInitialMessages();
    }

    private void setupSocket(String baseUrl) {
        String token = zoloApi.getAccessToken();
        if (token == null || token.isEmpty()) return;

        socketManager = new ChatSocketManager(baseUrl, token);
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

        socketManager.connect();
        socketManager.joinConversation(conversationId);
    }

    private void loadInitialMessages() {
        ZoloApi.IO.execute(() -> {
            try {
                List<ChatApi.MessageDto> msgs = chatApi.getMessages(conversationId, null, 30);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    adapter.setMessages(msgs);
                    if (!msgs.isEmpty()) {
                        oldestMessageId = msgs.get(0).id;
                        recyclerView.scrollToPosition(adapter.getItemCount() - 1);
                        if (socketManager != null) {
                            socketManager.markRead(conversationId, msgs.get(msgs.size() - 1).id);
                        }
                    }
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(this, "Không thể tải tin nhắn", Toast.LENGTH_SHORT).show();
                    }
                });
            }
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

        if (socketManager != null && socketManager.isConnected()) {
            socketManager.sendMessage(conversationId, text, clientId, null);
        } else {
            // Fallback gửi qua REST
            ZoloApi.IO.execute(() -> {
                try {
                    ChatApi.MessageDto msg = chatApi.sendMessage(conversationId, text, clientId, null);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        adapter.addMessage(msg);
                        recyclerView.smoothScrollToPosition(adapter.getItemCount() - 1);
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
        if (socketManager != null) {
            socketManager.leaveConversation(conversationId);
            socketManager.disconnect();
        }
    }

    // --- MessageAdapter ---
    static class MessageAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private static final int TYPE_SENT = 1;
        private static final int TYPE_RECEIVED = 2;
        private final List<ChatApi.MessageDto> messages = new ArrayList<>();
        private final long myUserId;

        MessageAdapter(long myUserId) {
            this.myUserId = myUserId;
        }

        void setMessages(List<ChatApi.MessageDto> msgs) {
            messages.clear();
            messages.addAll(msgs);
            notifyDataSetChanged();
        }

        void addMessage(ChatApi.MessageDto msg) {
            for (ChatApi.MessageDto m : messages) {
                if (m.id > 0 && m.id == msg.id) return;
                if (msg.clientMessageId != null && msg.clientMessageId.equals(m.clientMessageId)) return;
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

            if (holder instanceof SentVH) {
                SentVH h = (SentVH) holder;
                h.content.setText(msg.deleted ? "Tin nhắn đã bị xóa" : msg.content);
                h.content.setAlpha(msg.deleted ? 0.6f : 1.0f);
                h.time.setText(timeStr);
            } else if (holder instanceof ReceivedVH) {
                ReceivedVH h = (ReceivedVH) holder;
                h.senderName.setText(msg.senderName != null && !msg.senderName.isEmpty() ? msg.senderName : "Người dùng");
                h.content.setText(msg.deleted ? "Tin nhắn đã bị xóa" : msg.content);
                h.content.setAlpha(msg.deleted ? 0.6f : 1.0f);
                h.time.setText(timeStr);
            }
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
            SentVH(@NonNull View v) {
                super(v);
                content = v.findViewById(R.id.msgContent);
                time = v.findViewById(R.id.msgTime);
            }
        }

        static class ReceivedVH extends RecyclerView.ViewHolder {
            TextView senderName, content, time;
            ReceivedVH(@NonNull View v) {
                super(v);
                senderName = v.findViewById(R.id.msgSenderName);
                content = v.findViewById(R.id.msgContent);
                time = v.findViewById(R.id.msgTime);
            }
        }
    }
}
