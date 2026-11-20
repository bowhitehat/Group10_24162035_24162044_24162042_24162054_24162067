package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import org.json.JSONException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class ConversationListActivity extends AppCompatActivity {
    private RecyclerView recyclerView;
    private SwipeRefreshLayout swipeRefresh;
    private TextView emptyText;
    private ConvAdapter adapter;
    private ChatApi chatApi;
    private ZoloApi zoloApi;

    public static Intent newIntent(Context context) {
        return new Intent(context, ConversationListActivity.class);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_conversation_list);
        UiUtils.applyEdgeToEdge(this, findViewById(R.id.convListRoot));

        zoloApi = ZoloApi.get(this);
        String baseUrl = getString(R.string.zolo_api_url);
        chatApi = new ChatApi(baseUrl, zoloApi);

        ImageButton backButton = findViewById(R.id.convListBackButton);
        backButton.setOnClickListener(v -> finish());

        recyclerView = findViewById(R.id.convListRecycler);
        swipeRefresh = findViewById(R.id.convListSwipe);
        emptyText = findViewById(R.id.convListEmptyText);

        adapter = new ConvAdapter(this::openChat);
        recyclerView.setLayoutManager(new LinearLayoutManager(this));
        recyclerView.setAdapter(adapter);

        swipeRefresh.setOnRefreshListener(this::loadConversations);

        loadConversations();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadConversations();
    }

    private void loadConversations() {
        swipeRefresh.setRefreshing(true);
        ZoloApi.IO.execute(() -> {
            try {
                List<ChatApi.ConversationDto> convs = chatApi.listConversations();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    adapter.setData(convs);
                    emptyText.setVisibility(convs.isEmpty() ? View.VISIBLE : View.GONE);
                    swipeRefresh.setRefreshing(false);
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    swipeRefresh.setRefreshing(false);
                    Toast.makeText(this, "Không thể tải danh sách hội thoại", Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void openChat(ChatApi.ConversationDto conv) {
        long targetId = conv.otherMembers.isEmpty() ? 0 : conv.otherMembers.get(0).id;
        android.content.SharedPreferences sp = getSharedPreferences("zolo_chat_nicknames", MODE_PRIVATE);
        String savedNick = sp.getString("nick_" + conv.id, null);
        if ((savedNick == null || savedNick.trim().isEmpty()) && targetId > 0) {
            savedNick = sp.getString("nick_user_" + targetId, null);
        }
        String name = (savedNick != null && !savedNick.trim().isEmpty()) ? savedNick : conv.displayName();
        startActivity(ChatActivity.newIntent(
                this, conv.id, name, conv.spaceId, targetId));
    }

    // --- Adapter ---
    static class ConvAdapter extends RecyclerView.Adapter<ConvAdapter.VH> {
        interface OnClick { void onClick(ChatApi.ConversationDto conv); }
        private final List<ChatApi.ConversationDto> items = new ArrayList<>();
        private final OnClick onClick;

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
            long targetId = conv.otherMembers.isEmpty() ? 0 : conv.otherMembers.get(0).id;
            android.content.SharedPreferences sp = h.itemView.getContext()
                    .getSharedPreferences("zolo_chat_nicknames", Context.MODE_PRIVATE);
            String savedNick = sp.getString("nick_" + conv.id, null);
            if ((savedNick == null || savedNick.trim().isEmpty()) && targetId > 0) {
                savedNick = sp.getString("nick_user_" + targetId, null);
            }
            String name = (savedNick != null && !savedNick.trim().isEmpty()) ? savedNick : conv.displayName();
            h.name.setText(name);

            // Avatar initial text
            if (name != null && !name.isEmpty()) {
                h.avatarText.setText(String.valueOf(name.charAt(0)).toUpperCase());
            } else {
                h.avatarText.setText("?");
            }

            // Message preview
            String preview = "";
            if (conv.lastMessage != null && conv.lastMessage.content != null) {
                String sender = conv.lastMessage.senderName != null ? conv.lastMessage.senderName : "";
                if ("STICKER".equals(conv.lastMessage.type)) {
                    preview = sender.isEmpty() ? "[Sticker]" : sender + ": [Sticker]";
                } else if ("IMAGE".equals(conv.lastMessage.type)) {
                    preview = sender.isEmpty() ? "[Hình ảnh]" : sender + ": [Hình ảnh]";
                } else if ("AUDIO".equals(conv.lastMessage.type)) {
                    preview = sender.isEmpty() ? "[Tin nhắn thoại]" : sender + ": [Tin nhắn thoại]";
                } else {
                    preview = sender.isEmpty() ? conv.lastMessage.content : sender + ": " + conv.lastMessage.content;
                }
            } else if (conv.lastMessage != null && conv.lastMessage.deleted) {
                preview = "Tin nhắn đã bị xóa";
            } else {
                preview = "Chưa có tin nhắn nào";
            }
            h.preview.setText(preview);

            // Time preview
            if (conv.lastMessageAt != null && conv.lastMessageAt.length() >= 16) {
                try {
                    // Cắt lấy HH:mm hoặc ngày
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
            VH(@NonNull View v) {
                super(v);
                avatarText = v.findViewById(R.id.convAvatarText);
                name = v.findViewById(R.id.convName);
                preview = v.findViewById(R.id.convPreview);
                time = v.findViewById(R.id.convTime);
                badge = v.findViewById(R.id.convBadge);
            }
        }
    }
}
