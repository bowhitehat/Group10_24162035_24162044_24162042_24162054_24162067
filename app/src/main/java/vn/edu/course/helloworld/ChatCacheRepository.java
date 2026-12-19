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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Server is authoritative; Room keeps a per-account copy for offline reading. */
final class ChatCacheRepository {
    /** Room work must not wait behind failed network requests on ZoloApi.IO. */
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final AtomicLong REVOCATION_SEQUENCE = new AtomicLong();
    private static final AtomicLong ACCESS_CHANGE_SEQUENCE = new AtomicLong();
    private static final ConcurrentHashMap<String, Long> REVOKED_CONVERSATIONS = new ConcurrentHashMap<>();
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

    static long accessChangeGeneration() { return ACCESS_CHANGE_SEQUENCE.get(); }

    static long noteAccessChange() { return ACCESS_CHANGE_SEQUENCE.incrementAndGet(); }

    private String revocationKey(long conversationId) { return accountId + ":" + conversationId; }

    boolean isConversationRevoked(long conversationId) {
        return isAvailable() && REVOKED_CONVERSATIONS.containsKey(revocationKey(conversationId));
    }

    long conversationAccessRevision(long conversationId) {
        if (!isAvailable() || conversationId <= 0) return 0;
        return REVOKED_CONVERSATIONS.getOrDefault(revocationKey(conversationId), 0L);
    }

    long markConversationRevoked(long conversationId) {
        if (!isAvailable() || conversationId <= 0) return 0;
        noteAccessChange();
        long revision = REVOCATION_SEQUENCE.incrementAndGet();
        REVOKED_CONVERSATIONS.put(revocationKey(conversationId), revision);
        return revision;
    }

    /** Call on a background thread after an authoritative access-revoked event. */
    void clearRevokedConversation(long conversationId, long revision) {
        if (!isAvailable() || conversationId <= 0 || revision <= 0) return;
        String key = revocationKey(conversationId);
        if (!Long.valueOf(revision).equals(REVOKED_CONVERSATIONS.get(key))) return;
        List<PendingMessage> pending = dao.allPendingMessages(accountId, conversationId);
        database.runInTransaction(() -> {
            if (!Long.valueOf(revision).equals(REVOKED_CONVERSATIONS.get(key))) return;
            dao.clearPendingMessages(accountId, conversationId);
            dao.clearMessages(accountId, conversationId);
            dao.deleteConversationUiState(accountId, conversationId);
            dao.deleteConversation(accountId, conversationId);
        });
        if (!Long.valueOf(revision).equals(REVOKED_CONVERSATIONS.get(key))) return;
        deletePendingFiles(pending);
    }

    /** A fresh authenticated server response may restore access after a member is re-added. */
    boolean confirmConversationAccess(long conversationId, long requestRevision) {
        if (!isAvailable() || conversationId <= 0) return false;
        String key = revocationKey(conversationId);
        if (requestRevision == 0) return !REVOKED_CONVERSATIONS.containsKey(key);
        Long current = REVOKED_CONVERSATIONS.get(key);
        if (current == null) return true;
        if (current != requestRevision) return false;
        return REVOKED_CONVERSATIONS.remove(key, current);
    }

    private static void deletePendingFiles(List<PendingMessage> pending) {
        for (PendingMessage message : pending) {
            if (message.localFilePath == null) continue;
            try { new java.io.File(message.localFilePath).delete(); }
            catch (SecurityException ignored) { }
        }
    }

    LiveData<List<CachedConversation>> observeConversations() {
        MediatorLiveData<List<CachedConversation>> result = new MediatorLiveData<>();
        final List<CachedConversation>[] latest = new List[]{Collections.emptyList()};
        Runnable publish = () -> {
            List<CachedConversation> visible = new ArrayList<>();
            for (CachedConversation row : latest[0]) {
                if (!isConversationRevoked(row.id)) visible.add(visibleConversation(row));
            }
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
            if (isConversationRevoked(conversationId)) {
                result.setValue(messages);
                return;
            }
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

    void enqueue(PendingMessage message) {
        if (!isAvailable() || message == null || isConversationRevoked(message.conversationId)) return;
        database.runInTransaction(() -> {
            if (!isConversationRevoked(message.conversationId)) {
                if (message.accountId != accountId) return;
                HistoryPinState.rememberOutgoing(context, accessToken, message.clientMessageId);
                dao.upsertPending(message);
            }
        });
    }
    List<PendingMessage> pendingMessages(long conversationId) { return isAvailable() && !isConversationRevoked(conversationId) ? visiblePending(dao.pendingMessages(accountId, conversationId)) : Collections.emptyList(); }
    List<PendingMessage> pendingOutboxMessages() {
        if (!isAvailable()) return Collections.emptyList();
        List<PendingMessage> rows = new ArrayList<>();
        for (PendingMessage row : visiblePending(dao.pendingOutboxMessages(accountId))) {
            if (!isConversationRevoked(row.conversationId)) rows.add(row);
        }
        return rows;
    }
    Long nextOutboxHeadAttemptAt() {
        if (!isAvailable()) return null;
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
        return row != null && !isConversationRevoked(row.conversationId) && pendingVisible(row) ? row : null;
    }
    void retryPending(String clientMessageId) { if (isAvailable()) dao.retryPending(accountId, clientMessageId); }
    void removePending(String clientMessageId) {
        if (isAvailable()) {
            dao.deletePending(accountId, clientMessageId);
            HistoryPinState.forgetOutgoing(context, accessToken, clientMessageId);
        }
    }
    long accountId() { return accountId; }

    ConversationUiState conversationUiState(long conversationId) {
        if (!isAvailable() || conversationId <= 0 || isConversationRevoked(conversationId)) return null;
        ConversationUiState state = dao.conversationUiState(accountId, conversationId);
        if (state != null && HistoryPinState.locked(context, accessToken)
                && !HistoryPinState.sessionKey(accessToken).equals(state.historySession)) return null;
        return state;
    }

    void saveConversationUiState(long conversationId, String draftText, int cursorStart,
                                 int cursorEnd, long anchorMessageId, int anchorOffset,
                                 boolean atBottom) {
        if (!isAvailable() || conversationId <= 0 || isConversationRevoked(conversationId)) return;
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
        database.runInTransaction(() -> {
            if (!isConversationRevoked(conversationId)) dao.upsertConversationUiState(state);
        });
    }

    /** Call on IO only. An existing direct chat can open without a server request. */
    ChatApi.ConversationDto directConversation(long targetUserId) {
        if (!isAvailable() || targetUserId <= 0) return null;
        CachedConversation row = dao.directConversation(accountId, targetUserId);
        return row == null || isConversationRevoked(row.id) ? null : visibleConversation(row).toDto();
    }

    void saveConversation(ChatApi.ConversationDto conversation) {
        if (!isAvailable() || conversation == null || conversation.id <= 0
                || isConversationRevoked(conversation.id)) return;
        database.runInTransaction(() -> {
            if (!isConversationRevoked(conversation.id)) dao.upsertConversations(Collections.singletonList(
                    CachedConversation.from(accountId, conversation)));
        });
    }

    void replaceConversations(List<ChatApi.ConversationDto> conversations) {
        replaceConversations(conversations, accessChangeGeneration());
    }

    void replaceConversations(List<ChatApi.ConversationDto> conversations, long requestGeneration) {
        if (!isAvailable()) return;
        if (requestGeneration != accessChangeGeneration()) return;
        List<CachedConversation> rows = new ArrayList<>();
        Set<Long> freshIds = new HashSet<>();
        if (conversations == null) conversations = Collections.emptyList();
        for (ChatApi.ConversationDto conversation : conversations) {
            if (conversation == null || conversation.id <= 0) continue;
            rows.add(CachedConversation.from(accountId, conversation));
            freshIds.add(conversation.id);
        }
        List<PendingMessage> stalePending = new ArrayList<>();
        database.runInTransaction(() -> {
            if (requestGeneration != accessChangeGeneration()) return;
            for (Long oldId : dao.listedConversationIds(accountId)) {
                if (!freshIds.contains(oldId)) {
                    stalePending.addAll(dao.allPendingMessages(accountId, oldId));
                    dao.clearPendingMessages(accountId, oldId);
                    dao.clearMessages(accountId, oldId);
                    dao.deleteConversationUiState(accountId, oldId);
                    dao.deleteConversation(accountId, oldId);
                }
            }
            List<CachedConversation> allowed = new ArrayList<>();
            for (CachedConversation row : rows) {
                long revision = conversationAccessRevision(row.id);
                if (revision > 0) confirmConversationAccess(row.id, revision);
                if (!isConversationRevoked(row.id)) allowed.add(row);
            }
            dao.upsertConversations(allowed);
        });
        deletePendingFiles(stalePending);
    }

    void saveMessages(long conversationId, List<ChatApi.MessageDto> messages) {
        if (!isAvailable() || messages.isEmpty() || conversationId <= 0
                || isConversationRevoked(conversationId)) return;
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
            if (isConversationRevoked(conversationId)) return;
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
        if (isAvailable() && !isConversationRevoked(conversationId)
                && conversationId > 0 && senderId > 0 && lastMessageId > 0) {
            dao.updateDeliveryStateThrough(accountId, conversationId, senderId, lastMessageId, state);
        }
    }

    void reconcileGroupReadState(long conversationId, long senderId, long lastReadMessageId) {
        if (!isAvailable() || isConversationRevoked(conversationId)
                || conversationId <= 0 || senderId <= 0) return;
        long cursor = Math.max(0, lastReadMessageId);
        database.runInTransaction(() -> {
            dao.markGroupReadThrough(accountId, conversationId, senderId, cursor);
            dao.clearStaleGroupReadThrough(accountId, conversationId, senderId, cursor);
        });
    }

    void clearMessages(long conversationId) {
        if (isAvailable() && !isConversationRevoked(conversationId)) dao.clearMessages(accountId, conversationId);
    }

    List<ChatApi.MessageDto> recentMessages(long conversationId, int limit) {
        if (!isAvailable() || isConversationRevoked(conversationId)) return Collections.emptyList();
        List<CachedMessage> rows = dao.recentMessages(accountId, conversationId, limit);
        List<ChatApi.MessageDto> messages = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) {
            if (rows.get(i).id > minimumMessageId()) messages.add(rows.get(i).toDto());
        }
        return messages;
    }

    private boolean pendingVisible(PendingMessage row) {
        return HistoryPinState.outgoingVisible(context, accessToken, row.clientMessageId, row.createdAtEpoch);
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
