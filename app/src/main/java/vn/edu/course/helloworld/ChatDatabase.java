package vn.edu.course.helloworld;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

@Database(entities = {CachedConversation.class, CachedMessage.class, PendingMessage.class,
        CachedOutgoingFriendRequest.class, ConversationUiState.class}, version = 7,
        exportSchema = true)
public abstract class ChatDatabase extends RoomDatabase {
    private static volatile ChatDatabase instance;

    public abstract ChatCacheDao chatCacheDao();

    private static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `pending_messages` (`accountId` INTEGER NOT NULL, `clientMessageId` TEXT NOT NULL, `conversationId` INTEGER NOT NULL, `senderId` INTEGER NOT NULL, `senderName` TEXT, `type` TEXT NOT NULL, `content` TEXT, `localFilePath` TEXT, `attachmentId` INTEGER, `replyToMessageId` INTEGER, `deliveryState` TEXT NOT NULL, `retryCount` INTEGER NOT NULL, `lastError` TEXT, `createdAt` TEXT, `createdAtEpoch` INTEGER NOT NULL, PRIMARY KEY(`accountId`, `clientMessageId`))");
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_messages_accountId_conversationId_createdAtEpoch` ON `pending_messages` (`accountId`, `conversationId`, `createdAtEpoch`)");
        }
    };
    private static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `pending_messages` ADD COLUMN `nextAttemptAtEpoch` INTEGER NOT NULL DEFAULT 0");
        }
    };
    private static final Migration MIGRATION_3_4 = new Migration(3, 4) {
        @Override public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `outgoing_friend_requests` (`accountId` INTEGER NOT NULL, `id` INTEGER NOT NULL, `source` TEXT, `message` TEXT, `createdAt` TEXT, `addresseeId` INTEGER NOT NULL, `addresseeUsername` TEXT, `addresseeDisplayName` TEXT, `addresseeAvatarUrl` TEXT, PRIMARY KEY(`accountId`, `id`))");
        }
    };
    private static final Migration MIGRATION_4_5 = new Migration(4, 5) {
        @Override public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `messages` ADD COLUMN `deliveryState` TEXT");
        }
    };
    private static final Migration MIGRATION_5_6 = new Migration(5, 6) {
        @Override public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS `conversation_ui_state` (`accountId` INTEGER NOT NULL, `conversationId` INTEGER NOT NULL, `draftText` TEXT, `cursorStart` INTEGER NOT NULL, `cursorEnd` INTEGER NOT NULL, `anchorMessageId` INTEGER NOT NULL, `anchorOffset` INTEGER NOT NULL, `atBottom` INTEGER NOT NULL, PRIMARY KEY(`accountId`, `conversationId`))");
        }
    };
    private static final Migration MIGRATION_6_7 = new Migration(6, 7) {
        @Override public void migrate(SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE `conversation_ui_state` ADD COLUMN `historySession` TEXT");
        }
    };

    public static ChatDatabase get(Context context) {
        if (instance == null) {
            synchronized (ChatDatabase.class) {
                if (instance == null) {
                    instance = Room.databaseBuilder(context.getApplicationContext(),
                            ChatDatabase.class, "zolo_chat.db").addMigrations(
                           MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                           MIGRATION_5_6, MIGRATION_6_7).build();
                }
            }
        }
        return instance;
    }
}
