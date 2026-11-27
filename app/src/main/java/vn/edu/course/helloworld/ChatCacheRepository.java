package vn.edu.course.helloworld;

import android.content.Context;
import android.util.Base64;

import androidx.lifecycle.LiveData;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Server is authoritative; Room keeps a per-account copy for offline reading. */
final class ChatCacheRepository {
    private final ChatDatabase database;
    private final ChatCacheDao dao;
    private final long accountId;

    ChatCacheRepository(Context context, String accessToken) {
        database = ChatDatabase.get(context);
        dao = database.chatCacheDao();
        accountId = accountIdFromToken(accessToken);
    }

    boolean isAvailable() { return accountId > 0; }

    LiveData<List<CachedConversation>> observeConversations() {
        return dao.observeConversations(accountId);
    }

    void replaceConversations(List<ChatApi.ConversationDto> conversations) {
        if (!isAvailable()) return;
        List<CachedConversation> rows = new ArrayList<>();
        Set<Long> freshIds = new HashSet<>();
        for (ChatApi.ConversationDto conversation : conversations) {
            rows.add(CachedConversation.from(accountId, conversation));
            freshIds.add(conversation.id);
        }
        database.runInTransaction(() -> {
            for (Long oldId : dao.listedConversationIds(accountId)) {
                if (!freshIds.contains(oldId)) dao.deleteConversation(accountId, oldId);
            }
            dao.upsertConversations(rows);
        });
    }

    void saveMessages(long conversationId, List<ChatApi.MessageDto> messages) {
        if (!isAvailable() || messages.isEmpty() || conversationId <= 0) return;
        CachedConversation placeholder = new CachedConversation();
        placeholder.accountId = accountId;
        placeholder.id = conversationId;
        List<CachedMessage> rows = new ArrayList<>();
        for (ChatApi.MessageDto message : messages) {
            if (message.id <= 0) continue;
            CachedMessage row = CachedMessage.from(accountId, message);
            row.conversationId = conversationId;
            rows.add(row);
        }
        if (rows.isEmpty()) return;
        database.runInTransaction(() -> {
            dao.insertPlaceholder(placeholder);
            dao.upsertMessages(rows);
        });
    }

    void clearMessages(long conversationId) {
        if (isAvailable()) dao.clearMessages(accountId, conversationId);
    }

    List<ChatApi.MessageDto> recentMessages(long conversationId, int limit) {
        if (!isAvailable()) return Collections.emptyList();
        List<CachedMessage> rows = dao.recentMessages(accountId, conversationId, limit);
        List<ChatApi.MessageDto> messages = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) messages.add(rows.get(i).toDto());
        return messages;
    }

    static long accountIdFromToken(String token) {
        if (token == null) return 0;
        try {
            String[] parts = token.split("\\.");
            if (parts.length < 2) return 0;
            String payload = new String(Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_WRAP),
                    StandardCharsets.UTF_8);
            return new JSONObject(payload).optLong("sub", 0);
        } catch (Exception ignored) {
            return 0;
        }
    }
}
