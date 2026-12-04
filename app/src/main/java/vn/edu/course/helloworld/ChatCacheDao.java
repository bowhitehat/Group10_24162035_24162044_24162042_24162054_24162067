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

    @Upsert
    void upsertConversations(List<CachedConversation> conversations);

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    void insertPlaceholder(CachedConversation conversation);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertMessages(List<CachedMessage> messages);

    @Query("SELECT * FROM messages WHERE accountId = :accountId "
            + "AND conversationId = :conversationId ORDER BY id DESC LIMIT :limit")
    List<CachedMessage> recentMessages(long accountId, long conversationId, int limit);

    @Query("SELECT * FROM messages WHERE accountId = :accountId "
            + "AND conversationId = :conversationId ORDER BY id ASC")
    LiveData<List<CachedMessage>> observeMessages(long accountId, long conversationId);

    @Query("DELETE FROM messages WHERE accountId = :accountId AND conversationId = :conversationId")
    void clearMessages(long accountId, long conversationId);
}
