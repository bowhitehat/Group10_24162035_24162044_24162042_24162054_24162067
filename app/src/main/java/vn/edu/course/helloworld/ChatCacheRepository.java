package vn.edu.course.helloworld;

import android.content.Context;
import android.util.Base64;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.Transformations;
import androidx.lifecycle.MediatorLiveData;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Server is authoritative; Room keeps a per-account copy for offline reading. */
final class ChatCacheRepository {
    /** Room work must not wait behind failed network requests on ZoloApi.IO. */
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final ChatDatabase database;
    private final ChatCacheDao dao;
    private final long accountId;
    private final Context context;
    private final String accessToken;

    ChatCacheRepository(Context context, String accessToken) {
        this(context, accessToken, ChatDatabase.get(context));
    }

    ChatCacheRepository(Context context, String accessToken, ChatDatabase database) {
        this.context = context.getApplicationContext();
        this.accessToken = accessToken;
        this.database = database;
        dao = database.chatCacheDao();
        accountId = accountIdFromToken(accessToken);
    }

    boolean isAvailable() { return accountId > 0; }

    LiveData<List<CachedConversation>> observeConversations() {
        MediatorLiveData<List<CachedConversation>> result = new MediatorLiveData<>();
        final List<CachedConversation>[] latest = new List[]{Collections.emptyList()};
        Runnable publish = () -> {
            List<CachedConversation> visible = new ArrayList<>();
            for (CachedConversation row : latest[0]) visible.add(visibleConversation(row));
            result.setValue(visible);
        };
        result.addSource(dao.observeConversations(accountId), rows -> {
            latest[0] = rows == null ? Collections.emptyList() : rows; publish.run();
        });
        result.addSource(HistoryPinState.changes, ignored -> publish.run());
        return result;
    }

    LiveData<List<ZoloApi.FriendRequestDto>> observeOutgoingFriendRequests() {
        return Transformations.map(dao.observeOutgoingFriendRequests(accountId), rows -> {
            List<ZoloApi.FriendRequestDto> requests = new ArrayList<>();
            if (rows != null) for (CachedOutgoingFriendRequest row : rows) requests.add(row.toDto());
            return requests;
        });
    }

    /** Call on a background thread; the server remains authoritative for pending requests. */
    void replaceOutgoingFriendRequests(List<ZoloApi.FriendRequestDto> requests) {
        if (!isAvailable()) return;
        List<CachedOutgoingFriendRequest> rows = new ArrayList<>();
        if (requests != null) for (ZoloApi.FriendRequestDto request : requests) {
            CachedOutgoingFriendRequest row = CachedOutgoingFriendRequest.from(accountId, request);
            if (row != null) rows.add(row);
        }
        database.runInTransaction(() -> {
            dao.clearOutgoingFriendRequests(accountId);
            if (!rows.isEmpty()) dao.upsertOutgoingFriendRequests(rows);
        });
    }

    void saveOutgoingFriendRequest(ZoloApi.FriendRequestDto request) {
        if (!isAvailable() || request == null) return;
        CachedOutgoingFriendRequest row = CachedOutgoingFriendRequest.from(accountId, request);
        if (row != null) dao.upsertOutgoingFriendRequests(Collections.singletonList(row));
    }

    void removeOutgoingFriendRequest(long requestId) {
        if (isAvailable() && requestId > 0) dao.deleteOutgoingFriendRequest(accountId, requestId);
    }

    LiveData<List<ChatApi.MessageDto>> observeMessages(long conversationId) {
        MediatorLiveData<List<ChatApi.MessageDto>> result = new MediatorLiveData<>();
        final List<CachedMessage>[] confirmed = new List[]{Collections.emptyList()};
        final List<PendingMessage>[] pending = new List[]{Collections.emptyList()};
        Runnable publish = () -> {
            List<ChatApi.MessageDto> messages = new ArrayList<>();
            Set<String> confirmedIds = new HashSet<>();
            for (CachedMessage row : confirmed[0]) { if (row.id <= minimumMessageId()) continue; messages.add(row.toDto()); if (row.clientMessageId != null) confirmedIds.add(row.clientMessageId); }
            for (PendingMessage row : pending[0]) if (pendingVisible(row) && !confirmedIds.contains(row.clientMessageId)) messages.add(row.toDto());
            result.setValue(messages);
        };
        result.addSource(dao.observeMessages(accountId, conversationId), rows -> { confirmed[0] = rows == null ? Collections.emptyList() : rows; publish.run(); });
        result.addSource(dao.observePendingMessages(accountId, conversationId), rows -> { pending[0] = rows == null ? Collections.emptyList() : rows; publish.run(); });
        result.addSource(HistoryPinState.changes, ignored -> publish.run());
        return result;
    }

    void enqueue(PendingMessage message) { if (isAvailable()) dao.upsertPending(message); }
    List<PendingMessage> pendingMessages(long conversationId) { return isAvailable() ? visiblePending(dao.pendingMessages(accountId, conversationId)) : Collections.emptyList(); }
    List<PendingMessage> pendingOutboxMessages() { return isAvailable() ? visiblePending(dao.pendingOutboxMessages(accountId)) : Collections.emptyList(); }
    Long nextOutboxHeadAttemptAt() {
        if (!isAvailable()) return null;
        if (!HistoryPinState.locked(context, accessToken)) return dao.nextOutboxHeadAttemptAt(accountId);
        Long next = null;
        Set<Long> heads = new HashSet<>();
        for (PendingMessage row : pendingOutboxMessages()) {
            if (heads.add(row.conversationId)) next = next == null
                    ? row.nextAttemptAtEpoch : Math.min(next, row.nextAttemptAtEpoch);
        }
        return next;
    }
    void markSending(PendingMessage message) { dao.updatePendingState(accountId, message.clientMessageId, PendingMessage.STATE_SENDING, message.retryCount + 1, null); }
    void markPending(PendingMessage message, String error, long nextAttemptAtEpoch) { dao.schedulePending(accountId, message.clientMessageId, message.retryCount + 1, error, nextAttemptAtEpoch); }
    void markFailed(PendingMessage message, String error) { dao.updatePendingState(accountId, message.clientMessageId, PendingMessage.STATE_FAILED, message.retryCount + 1, error); }
    void markUploaded(PendingMessage message, String content, long attachmentId) { dao.markPendingUploaded(accountId, message.clientMessageId, content, attachmentId); }
    PendingMessage pendingMessage(String clientMessageId) {
        PendingMessage row = isAvailable() ? dao.pendingMessage(accountId, clientMessageId) : null;
        return row != null && pendingVisible(row) ? row : null;
    }
    void retryPending(String clientMessageId) { if (isAvailable()) dao.retryPending(accountId, clientMessageId); }
    void removePending(String clientMessageId) { if (isAvailable()) dao.deletePending(accountId, clientMessageId); }
    long accountId() { return accountId; }

    ConversationUiState conversationUiState(long conversationId) {
        if (!isAvailable() || conversationId <= 0) return null;
        ConversationUiState state = dao.conversationUiState(accountId, conversationId);
        if (state != null && HistoryPinState.locked(context, accessToken)
                && !HistoryPinState.sessionKey(accessToken).equals(state.historySession)) return null;
        return state;
    }

    void saveConversationUiState(long conversationId, String draftText, int cursorStart,
                                 int cursorEnd, long anchorMessageId, int anchorOffset,
                                 boolean atBottom) {
        if (!isAvailable() || conversationId <= 0) return;
        ConversationUiState state = new ConversationUiState();
        state.accountId = accountId;
        state.conversationId = conversationId;
        state.historySession = HistoryPinState.sessionKey(accessToken);
        state.draftText = draftText;
        state.cursorStart = Math.max(0, cursorStart);
        state.cursorEnd = Math.max(0, cursorEnd);
        state.anchorMessageId = anchorMessageId;
        state.anchorOffset = anchorOffset;
        state.atBottom = atBottom;
        dao.upsertConversationUiState(state);
    }

    /** Call on IO only. An existing direct chat can open without a server request. */
    ChatApi.ConversationDto directConversation(long targetUserId) {
        if (!isAvailable() || targetUserId <= 0) return null;
        CachedConversation row = dao.directConversation(accountId, targetUserId);
        return row == null ? null : visibleConversation(row).toDto();
    }

    void saveConversation(ChatApi.ConversationDto conversation) {
        if (!isAvailable() || conversation == null || conversation.id <= 0) return;
        dao.upsertConversations(Collections.singletonList(
                CachedConversation.from(accountId, conversation)));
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
            for (CachedMessage row : rows) {
                CachedMessage previous = dao.message(accountId, row.id);
                if (previous != null && receiptRank(previous.deliveryState) > receiptRank(row.deliveryState)) {
                    row.deliveryState = previous.deliveryState;
                }
            }
            dao.upsertMessages(rows);
        });
    }

    private static int receiptRank(String state) {
        if ("READ".equalsIgnoreCase(state)) return 2;
        if ("DELIVERED".equalsIgnoreCase(state)) return 1;
        return 0;
    }

    void updateDeliveryStateThrough(long conversationId, long senderId, long lastMessageId,
                                    String state) {
        if (isAvailable() && conversationId > 0 && senderId > 0 && lastMessageId > 0) {
            dao.updateDeliveryStateThrough(accountId, conversationId, senderId, lastMessageId, state);
        }
    }

    void reconcileGroupReadState(long conversationId, long senderId, long lastReadMessageId) {
        if (!isAvailable() || conversationId <= 0 || senderId <= 0) return;
        long cursor = Math.max(0, lastReadMessageId);
        database.runInTransaction(() -> {
            dao.markGroupReadThrough(accountId, conversationId, senderId, cursor);
            dao.clearStaleGroupReadThrough(accountId, conversationId, senderId, cursor);
        });
    }

    void clearMessages(long conversationId) {
        if (isAvailable()) dao.clearMessages(accountId, conversationId);
    }

    List<ChatApi.MessageDto> recentMessages(long conversationId, int limit) {
        if (!isAvailable()) return Collections.emptyList();
        List<CachedMessage> rows = dao.recentMessages(accountId, conversationId, limit);
        List<ChatApi.MessageDto> messages = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).id > minimumMessageId()) messages.add(rows.get(i).toDto());
        }
        return messages;
    }

    private boolean pendingVisible(PendingMessage row) {
        return !HistoryPinState.locked(context, accessToken)
                || row.createdAtEpoch >= HistoryPinState.startedAt(accessToken);
    }

    private List<PendingMessage> visiblePending(List<PendingMessage> rows) {
        List<PendingMessage> result = new ArrayList<>();
        for (PendingMessage row : rows) if (pendingVisible(row)) result.add(row);
        return result;
    }

    long minimumMessageId() { return HistoryPinState.minimum(context, accessToken); }

    private CachedConversation visibleConversation(CachedConversation row) {
        if (row.lastMessageId <= 0 || row.lastMessageId > minimumMessageId()) return row;
        ChatApi.ConversationDto dto = row.toDto();
        dto.lastMessage = null;
        dto.lastMessageAt = null;
        dto.unreadCount = 0;
        return CachedConversation.from(accountId, dto);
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
