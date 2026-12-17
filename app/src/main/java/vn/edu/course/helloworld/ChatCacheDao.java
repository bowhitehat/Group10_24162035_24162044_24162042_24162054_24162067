package vn.edu.course.helloworld;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Upsert;

import java.util.List;

@Dao
public interface ChatCacheDao {
    @Query("SELECT * FROM conversation_ui_state WHERE accountId = :accountId AND conversationId = :conversationId LIMIT 1")
    ConversationUiState conversationUiState(long accountId, long conversationId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertConversationUiState(ConversationUiState state);

    @Query("SELECT * FROM conversations WHERE accountId = :accountId AND isListed = 1 "
            + "ORDER BY lastMessageAt DESC, id DESC")
    LiveData<List<CachedConversation>> observeConversations(long accountId);

    @Query("SELECT id FROM conversations WHERE accountId = :accountId AND isListed = 1")
    List<Long> listedConversationIds(long accountId);

    @Query("SELECT * FROM conversations WHERE accountId = :accountId AND isListed = 1 "
            + "AND type = 'DIRECT' AND otherMemberId = :targetUserId LIMIT 1")
    CachedConversation directConversation(long accountId, long targetUserId);

    @Query("DELETE FROM conversations WHERE accountId = :accountId AND id = :id")
    void deleteConversation(long accountId, long id);

    @Query("SELECT * FROM pending_messages WHERE accountId = :accountId AND conversationId = :conversationId")
    List<PendingMessage> allPendingMessages(long accountId, long conversationId);

    @Query("DELETE FROM pending_messages WHERE accountId = :accountId AND conversationId = :conversationId")
    void clearPendingMessages(long accountId, long conversationId);

    @Query("DELETE FROM conversation_ui_state WHERE accountId = :accountId AND conversationId = :conversationId")
    void deleteConversationUiState(long accountId, long conversationId);

    @Query("SELECT * FROM outgoing_friend_requests WHERE accountId = :accountId ORDER BY createdAt DESC, id DESC")
    LiveData<List<CachedOutgoingFriendRequest>> observeOutgoingFriendRequests(long accountId);

    @Query("SELECT * FROM outgoing_friend_requests WHERE accountId = :accountId ORDER BY createdAt DESC, id DESC")
    List<CachedOutgoingFriendRequest> outgoingFriendRequests(long accountId);

    @Query("DELETE FROM outgoing_friend_requests WHERE accountId = :accountId")
    void clearOutgoingFriendRequests(long accountId);

    @Query("DELETE FROM outgoing_friend_requests WHERE accountId = :accountId AND id = :requestId")
    void deleteOutgoingFriendRequest(long accountId, long requestId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertOutgoingFriendRequests(List<CachedOutgoingFriendRequest> requests);

    @Upsert
    void upsertConversations(List<CachedConversation> conversations);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    void insertPlaceholder(CachedConversation conversation);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertMessages(List<CachedMessage> messages);

    @Query("SELECT * FROM messages WHERE accountId = :accountId AND id = :id LIMIT 1")
    CachedMessage message(long accountId, long id);

    /** Receipts are socket events, so persist them instead of only repainting the adapter. */
    @Query("UPDATE messages SET deliveryState = :state WHERE accountId = :accountId "
            + "AND conversationId = :conversationId AND senderId = :senderId "
            + "AND id > 0 AND id <= :lastMessageId "
            + "AND (deliveryState IS NULL OR deliveryState != 'READ' OR :state = 'READ')")
    void updateDeliveryStateThrough(long accountId, long conversationId, long senderId,
                                    long lastMessageId, String state);

    @Query("UPDATE messages SET deliveryState = 'READ' WHERE accountId = :accountId "
            + "AND conversationId = :conversationId AND senderId = :senderId "
            + "AND id > 0 AND id <= :lastReadMessageId AND (deliveryState IS NULL OR deliveryState != 'READ')")
    void markGroupReadThrough(long accountId, long conversationId, long senderId,
                              long lastReadMessageId);

    @Query("UPDATE messages SET deliveryState = 'DELIVERED' WHERE accountId = :accountId "
            + "AND conversationId = :conversationId AND senderId = :senderId "
            + "AND id > :lastReadMessageId AND deliveryState = 'READ'")
    void clearStaleGroupReadThrough(long accountId, long conversationId, long senderId,
                                    long lastReadMessageId);

    @Query("SELECT * FROM messages WHERE accountId = :accountId "
            + "AND conversationId = :conversationId ORDER BY id DESC LIMIT :limit")
    List<CachedMessage> recentMessages(long accountId, long conversationId, int limit);

    @Query("SELECT * FROM messages WHERE accountId = :accountId "
            + "AND conversationId = :conversationId ORDER BY id ASC")
    LiveData<List<CachedMessage>> observeMessages(long accountId, long conversationId);

    @Query("DELETE FROM messages WHERE accountId = :accountId AND conversationId = :conversationId")
    void clearMessages(long accountId, long conversationId);

    @Query("SELECT * FROM pending_messages WHERE accountId = :accountId AND conversationId = :conversationId ORDER BY createdAtEpoch ASC")
    LiveData<List<PendingMessage>> observePendingMessages(long accountId, long conversationId);

    @Query("SELECT * FROM pending_messages WHERE accountId = :accountId AND conversationId = :conversationId AND deliveryState != 'FAILED' ORDER BY createdAtEpoch ASC")
    List<PendingMessage> pendingMessages(long accountId, long conversationId);

    @Query("SELECT * FROM pending_messages WHERE accountId = :accountId AND deliveryState != 'FAILED' ORDER BY conversationId ASC, createdAtEpoch ASC")
    List<PendingMessage> pendingOutboxMessages(long accountId);

    /** Only the queue head of each conversation may determine its next wake-up. */
    @Query("SELECT MIN(p.nextAttemptAtEpoch) FROM pending_messages p "
            + "WHERE p.accountId = :accountId AND p.deliveryState != 'FAILED' "
            + "AND NOT EXISTS (SELECT 1 FROM pending_messages older "
            + "WHERE older.accountId = p.accountId AND older.conversationId = p.conversationId "
            + "AND older.deliveryState != 'FAILED' AND (older.createdAtEpoch < p.createdAtEpoch "
            + "OR (older.createdAtEpoch = p.createdAtEpoch AND older.clientMessageId < p.clientMessageId)))")
    Long nextOutboxHeadAttemptAt(long accountId);

    @Query("SELECT * FROM pending_messages WHERE accountId = :accountId AND clientMessageId = :clientMessageId LIMIT 1")
    PendingMessage pendingMessage(long accountId, String clientMessageId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertPending(PendingMessage message);

    @Query("DELETE FROM pending_messages WHERE accountId = :accountId AND clientMessageId = :clientMessageId")
    void deletePending(long accountId, String clientMessageId);

    @Query("UPDATE pending_messages SET deliveryState = :state, retryCount = :retryCount, lastError = :error WHERE accountId = :accountId AND clientMessageId = :clientMessageId")
    void updatePendingState(long accountId, String clientMessageId, String state, int retryCount, String error);

    @Query("UPDATE pending_messages SET deliveryState = 'PENDING', retryCount = :retryCount, lastError = :error, nextAttemptAtEpoch = :nextAttemptAtEpoch WHERE accountId = :accountId AND clientMessageId = :clientMessageId")
    void schedulePending(long accountId, String clientMessageId, int retryCount, String error, long nextAttemptAtEpoch);

    @Query("UPDATE pending_messages SET deliveryState = 'PENDING', retryCount = 0, lastError = NULL, nextAttemptAtEpoch = 0 WHERE accountId = :accountId AND clientMessageId = :clientMessageId")
    void retryPending(long accountId, String clientMessageId);

    @Query("UPDATE pending_messages SET content = :content, attachmentId = :attachmentId, localFilePath = NULL WHERE accountId = :accountId AND clientMessageId = :clientMessageId")
    void markPendingUploaded(long accountId, String clientMessageId, String content, long attachmentId);
}
