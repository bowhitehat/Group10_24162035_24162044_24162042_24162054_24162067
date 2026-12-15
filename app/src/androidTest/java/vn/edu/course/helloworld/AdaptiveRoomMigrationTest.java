package vn.edu.course.helloworld;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import androidx.room.Room;
import androidx.room.migration.Migration;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import static org.junit.Assert.*;

/** Opens genuine exported legacy SQLite files with the production migrations. */
@RunWith(AndroidJUnit4.class)
public class AdaptiveRoomMigrationTest {
    @Test public void version1KeepsAccountBoundMessagesAfterUpgradeTo7() throws Exception { upgrade(1); }
    @Test public void version2KeepsQueuedClientIdAndAddsRetryTimeAfterUpgradeTo7() throws Exception { upgrade(2); }
    private Migration migration(String fieldName) throws Exception {
        // Do not expose or rewrite production migration fields just to let a test call them.
        Field field=ChatDatabase.class.getDeclaredField(fieldName); field.setAccessible(true);
        return (Migration)field.get(null);
    }
    private void upgrade(int version) throws Exception {
        Context context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        String name="adaptive-migration-"+UUID.randomUUID()+".db";
        ChatDatabase room=null;
        try {
            JSONObject schema;
            try(InputStream input=InstrumentationRegistry.getInstrumentation().getContext().getAssets()
                    .open("vn.edu.course.helloworld.ChatDatabase/"+version+".json");
                ByteArrayOutputStream bytes=new ByteArrayOutputStream()) {
                byte[] buffer=new byte[4096]; int count;
                while((count=input.read(buffer))!=-1) bytes.write(buffer,0,count);
                schema=new JSONObject(new String(bytes.toByteArray(),StandardCharsets.UTF_8)).getJSONObject("database");
            }
            context.getDatabasePath(name).getParentFile().mkdirs();
            try(SQLiteDatabase legacy=SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name),null)) {
                JSONArray entities=schema.getJSONArray("entities");
                for(int i=0;i<entities.length();i++) {
                    JSONObject entity=entities.getJSONObject(i); String table=entity.getString("tableName");
                    legacy.execSQL(entity.getString("createSql").replace("${TABLE_NAME}",table));
                    JSONArray indices=entity.getJSONArray("indices");
                    for(int j=0;j<indices.length();j++) legacy.execSQL(indices.getJSONObject(j).getString("createSql").replace("${TABLE_NAME}",table));
                    ContentValues row=new ContentValues(); JSONArray fields=entity.getJSONArray("fields");
                    for(int j=0;j<fields.length();j++) {
                        JSONObject f=fields.getJSONObject(j);
                        if(f.optBoolean("notNull")) {
                            if("INTEGER".equals(f.getString("affinity"))) row.put(f.getString("columnName"),0);
                            else row.put(f.getString("columnName"),"legacy");
                        }
                    }
                    row.put("accountId",11); row.put("conversationId",42);
                    if("conversations".equals(table)) {row.remove("conversationId"); row.put("id",42); row.put("type","DIRECT");}
                    if("messages".equals(table)) {row.put("id",501); row.put("type","TEXT"); row.put("content","Migration kept this message");}
                    if("pending_messages".equals(table)) {row.put("clientMessageId","legacy-client"); row.put("deliveryState","QUEUED"); row.put("type","TEXT");}
                    assertTrue(legacy.insertOrThrow(table,null,row)>0);
                }
                JSONArray setup=schema.getJSONArray("setupQueries");
                for(int i=0;i<setup.length();i++) legacy.execSQL(setup.getString(i));
                legacy.setVersion(version);
            }
            room=Room.databaseBuilder(context,ChatDatabase.class,name)
                    .addMigrations(migration("MIGRATION_1_2"),migration("MIGRATION_2_3"),
                            migration("MIGRATION_3_4"),migration("MIGRATION_4_5"),
                            migration("MIGRATION_5_6"),migration("MIGRATION_6_7")).build();
            assertEquals(7,room.getOpenHelper().getWritableDatabase().getVersion()); // Runs Room schema validation too.
            assertEquals("Migration kept this message",room.chatCacheDao().recentMessages(11,42,30).get(0).content);
            assertTrue(room.chatCacheDao().recentMessages(22,42,30).isEmpty());
            assertTrue(room.chatCacheDao().outgoingFriendRequests(11).isEmpty());
            if(version==2) try(Cursor row=room.getOpenHelper().getReadableDatabase().query(
                    "SELECT clientMessageId,nextAttemptAtEpoch FROM pending_messages WHERE accountId=11")) {
                assertTrue(row.moveToFirst()); assertEquals("legacy-client",row.getString(0)); assertEquals(0,row.getLong(1));
            }
        } finally {if(room!=null) room.close(); context.deleteDatabase(name);}
    }
}
