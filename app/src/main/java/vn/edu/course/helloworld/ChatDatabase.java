package vn.edu.course.helloworld;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

@Database(entities = {CachedConversation.class, CachedMessage.class}, version = 1,
        exportSchema = true)
public abstract class ChatDatabase extends RoomDatabase {
    private static volatile ChatDatabase instance;

    public abstract ChatCacheDao chatCacheDao();

    public static ChatDatabase get(Context context) {
        if (instance == null) {
            synchronized (ChatDatabase.class) {
                if (instance == null) {
                    instance = Room.databaseBuilder(context.getApplicationContext(),
                            ChatDatabase.class, "zolo_chat.db").build();
                }
            }
        }
        return instance;
    }
}
