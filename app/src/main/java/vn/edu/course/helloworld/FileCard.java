package vn.edu.course.helloworld;

import android.content.Intent;
import android.net.Uri;
import android.text.format.Formatter;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.FileProvider;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executor;

final class FileCard {
    private final ChatActivity activity;
    private final Executor worker;
    private final ActivityResultLauncher<String> save;
    private Entry pending;

    FileCard(ChatActivity activity, Executor worker) {
        this.activity = activity;
        this.worker = worker;
        save = activity.registerForActivityResult(new ActivityResultContracts.CreateDocument("application/octet-stream"), uri -> {
            Entry entry = pending;
            pending = null;
            if (uri != null && entry != null) transfer(entry, uri);
        });
    }

    private static String clean(String name) {
        String safe = name;
        if (safe == null) return "attachment";
        safe = safe.replaceFirst("^(?:[0-9]+_[a-fA-F0-9]{12}_)?(?:upload_[0-9]+_)?", "")
                .replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", "_").trim();
        return safe.isEmpty() || safe.equals(".") || safe.equals("..") ? "attachment" : safe;
    }

    private static final class Entry {
        final String url, name;
        final ZoloApi.Session session;
        Entry(String url, String name, ZoloApi.Session session) {
            this.url = url;
            this.name = name;
            this.session = session;
        }
    }

    void bind(View card, String path, String url, ZoloApi.Session session) {
        Entry item = new Entry(url, clean(path == null ? null : Uri.parse(path).getLastPathSegment()), session);
        card.setTag(item);
        display(card, item, -1);
        if (url == null || session == null) return;
        worker.execute(() -> {
            try {
                HttpURLConnection connection = connect(item, "HEAD");
                try {
                    String encoded = connection.getHeaderField("X-Zolo-Filename");
                    String name = encoded == null ? item.name : clean(Uri.decode(encoded));
                    long size = connection.getContentLengthLong();
                    activity.runOnUiThread(() -> {
                        if (card.getTag() == item && current(item)) display(card, new Entry(url,name,session),size);
                    });
                } finally { connection.disconnect(); }
            } catch (IOException ignored) { /* Keep the offline filename. Retry on tap. */ }
        });
    }

    private void display(View card, Entry item, long size) {
        TextView title = card.findViewById(R.id.fileTitle);
        TextView info = card.findViewById(R.id.fileInfo);
        TextView badge = card.findViewById(R.id.fileFormat);
        View download = card.findViewById(R.id.fileSave);
        String ext = item.name.substring(item.name.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
        badge.setText(ext.matches("[A-Z0-9]{1,5}") ? ext : "FILE");
        badge.getBackground().mutate().setTint("PDF".equals(ext) ? 0xffc73342 : 0xff5045cd);
        title.setText(item.name);
        boolean ready = item.url != null && item.session != null;
        info.setText((size >= 0 ? Formatter.formatFileSize(activity,size) + " · " : "")
                + activity.getString(ready ? R.string.doc_open : R.string.doc_pending));
        download.setVisibility(ready ? View.VISIBLE : View.GONE);
        download.setOnClickListener(v -> {
            if (!current(item)) return;
            pending = item;
            try { save.launch(item.name); }
            catch (android.content.ActivityNotFoundException e) { pending = null; toast(R.string.doc_failed); }
        });
        card.setOnClickListener(ready ? v -> transfer(item, null) : null);
        card.setClickable(ready);
    }

    private boolean current(Entry item) {
        return !activity.isFinishing() && !activity.isDestroyed() &&
                ZoloApi.get(activity).sessionFor(item.session.accountId, item.session.generation) != null;
    }

    private HttpURLConnection connect(Entry item, String method) throws IOException {
        ZoloApi api = ZoloApi.get(activity);
        for (int attempt = 0; attempt < 2; attempt++) {
            ZoloApi.Session session = api.sessionFor(item.session.accountId,item.session.generation);
            if (session == null) throw new IOException();
            HttpURLConnection c = (HttpURLConnection) new URL(item.url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestMethod(method);
            c.setConnectTimeout(8000);
            c.setReadTimeout(30000);
            c.setRequestProperty("Authorization","Bearer " + session.accessToken());
            c.setRequestProperty("Accept-Encoding","identity");
            int code;
            try { code = c.getResponseCode(); }
            catch (IOException error) { c.disconnect(); throw error; }
            if (code == 200) return c;
            c.disconnect();
            if (code != 401 || attempt != 0 || api.refreshSession(session) == null) break;
        }
        throw new IOException();
    }

    private void transfer(Entry item, Uri destination) {
        if (!current(item)) return;
        toast(R.string.doc_loading);
        worker.execute(() -> {
            File file = null;
            try {
                HttpURLConnection c = connect(item, "GET");
                String mime;
                try {
                    mime = c.getHeaderField("X-Zolo-Mime");
                    if (destination == null) {
                        File dir = new File(activity.getCacheDir(), "chat-preview/" + UUID.randomUUID());
                        if (!dir.mkdirs()) throw new IOException();
                        file = new File(dir,item.name);
                    }
                    try (InputStream in = c.getInputStream();
                         OutputStream out = destination == null ? new FileOutputStream(file)
                            : activity.getContentResolver().openOutputStream(destination,"wt")) {
                        if (out == null) throw new IOException();
                        byte[] buffer = new byte[32768];
                        long total = 0;
                        for (int n; (n = in.read(buffer)) != -1;) {
                            total += n;
                            if (total > 100L * 1024 * 1024 || !current(item)) throw new IOException();
                            out.write(buffer,0,n);
                        }
                        if (c.getContentLengthLong() >= 0 && total != c.getContentLengthLong()) throw new IOException();
                    }
                } finally { c.disconnect(); }
                if (destination != null) { toast(R.string.doc_saved); return; }
                Uri uri = FileProvider.getUriForFile(activity,activity.getPackageName()+".chatfiles",file);
                String type = mime == null ? activity.getContentResolver().getType(uri) : mime;
                activity.runOnUiThread(() -> {
                    if (!current(item)) return;
                    try {
                        activity.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri,type)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (android.content.ActivityNotFoundException e) { toast(R.string.doc_no_viewer); }
                });
            } catch (IOException | RuntimeException error) {
                if (file != null) file.delete();
                toast(R.string.doc_failed);
            }
        });
    }

    private void toast(int message) {
        activity.runOnUiThread(() -> {
            if (!activity.isDestroyed()) Toast.makeText(activity,message,Toast.LENGTH_SHORT).show();
        });
    }
}
