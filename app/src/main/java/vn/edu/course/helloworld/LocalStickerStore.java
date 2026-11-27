package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Base64;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Private app storage partitioned by the existing Zolo account, never by a filename from an Intent. */
final class LocalStickerStore {
    private static final Object SAVE_LOCK = new Object();
    private final File directory;

    static long currentOwner(Context context) {
        try {
            String token = ZoloApi.get(context).getAccessToken();
            if (token == null) return 0;
            JSONObject payload = new JSONObject(new String(Base64.decode(token.split("\\.")[1],
                    Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP), StandardCharsets.UTF_8));
            return Long.parseLong(payload.getString("sub"));
        } catch (Exception missingSession) { return 0; }
    }

    LocalStickerStore(Context context, long owner) throws IOException {
        if (owner <= 0) throw new IOException("Missing sticker owner");
        directory = new File(new File(context.getFilesDir(), "user_stickers"), Long.toString(owner));
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create sticker directory");
    }

    List<String> list() {
        File[] files = directory.listFiles((dir, name) -> name.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.png"));
        if (files == null) return new ArrayList<>();
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        List<String> result = new ArrayList<>();
        for (File file : files) if (file.isFile()) result.add(file.getName().substring(0, 36));
        return result;
    }

    File file(String id) throws IOException {
        if (id == null || !id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) {
            throw new IOException("Invalid sticker ID");
        }
        File file = new File(directory, id + ".png");
        if (!file.isFile()) throw new IOException("Sticker not found");
        return file;
    }

    String save(Bitmap bitmap) throws IOException {
        synchronized (SAVE_LOCK) { return saveLocked(bitmap); }
    }

    private String saveLocked(Bitmap bitmap) throws IOException {
        if (list().size() >= 100) throw new IOException("STICKER_LIMIT");
        String id = UUID.randomUUID().toString();
        File pending = new File(directory, id + ".tmp");
        File target = new File(directory, id + ".png");
        try {
            try (FileOutputStream output = new FileOutputStream(pending)) {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new IOException("Cannot encode sticker");
                output.getFD().sync();
            }
            if (!pending.renameTo(target)) throw new IOException("Cannot save sticker");
            return id;
        } finally { if (pending.exists()) pending.delete(); }
    }

    void delete(String id) throws IOException {
        if (!file(id).delete()) throw new IOException("Cannot delete sticker");
    }
}
