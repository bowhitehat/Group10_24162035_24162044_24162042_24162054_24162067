package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Pinned public Zalo sprite images; see docs/ZALO_EMOJI.md for provenance. */
final class ZaloEmojiCatalog {
    static final class Entry {
        final String id;
        final String code;
        final String label;
        final String group;

        Entry(String id, String code, String label, String group) {
            this.id = id; this.code = code; this.label = label; this.group = group;
        }

        String token() { return "[zalo:" + id + "]"; }
    }

    private static ZaloEmojiCatalog instance;
    private final Context context;
    private final List<Entry> entries;
    private final Map<String, Entry> byId = new HashMap<>();
    private final LruCache<String, Bitmap> bitmaps = new LruCache<>(48);

    static synchronized ZaloEmojiCatalog get(Context context) throws IOException {
        if (instance == null) instance = new ZaloEmojiCatalog(context.getApplicationContext());
        return instance;
    }

    private ZaloEmojiCatalog(Context context) throws IOException {
        this.context = context;
        List<Entry> loaded = new ArrayList<>();
        try (InputStream input = context.getAssets().open("zalo_emoji/catalog.json");
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
            JSONArray array = new JSONArray(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                String id = item.getString("id");
                if (!id.matches("[0-9]{2}_[0-9]{2}") || byId.containsKey(id)) {
                    throw new IOException("Invalid emoji catalog entry");
                }
                Entry entry = new Entry(id, item.getString("code"), item.getString("label"), item.getString("group"));
                loaded.add(entry);
                byId.put(id, entry);
            }
        } catch (JSONException error) {
            throw new IOException("Invalid emoji catalog", error);
        }
        entries = Collections.unmodifiableList(loaded);
    }

    List<Entry> entries(String group) {
        if ("all".equals(group)) return entries;
        List<Entry> filtered = new ArrayList<>();
        for (Entry entry : entries) if (entry.group.equals(group)) filtered.add(entry);
        return filtered;
    }

    Entry find(String id) { return byId.get(id); }

    Bitmap bitmap(Entry entry) throws IOException {
        Bitmap bitmap = bitmaps.get(entry.id);
        if (bitmap == null) {
            try (InputStream input = context.getAssets().open("zalo_emoji/" + entry.id + ".png")) {
                bitmap = BitmapFactory.decodeStream(input);
            }
            if (bitmap == null) throw new IOException("Invalid emoji image");
            bitmaps.put(entry.id, bitmap);
        }
        return bitmap;
    }
}
