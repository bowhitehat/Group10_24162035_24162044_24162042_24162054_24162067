package vn.edu.course.helloworld;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Application-scoped, account-bound delivery queue. Never retain an Activity. */
final class ChatOutboxManager {
    private static final Object LOCK = new Object();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static boolean running;
    private static boolean requested;
    private static Request latest;

    private ChatOutboxManager() { }

    static void request(Context context, ChatCacheRepository cache, ZoloApi api, long generation) {
        if (cache == null || !cache.isAvailable()) return;
        synchronized (LOCK) {
            latest = new Request(context.getApplicationContext(), cache, api, generation);
            requested = true;
            if (running) return;
            running = true;
        }
        WORKER.execute(ChatOutboxManager::run);
    }

    private static void run() {
        try {
            while (true) {
                Request request;
                synchronized (LOCK) {
                    if (!requested) return;
                    requested = false;
                    request = latest;
                }
                drain(request);
            }
        } finally {
            synchronized (LOCK) {
                running = false;
                if (requested) {
                    running = true;
                    WORKER.execute(ChatOutboxManager::run);
                }
            }
        }
    }

    private static void drain(Request request) {
        if (request == null || !request.isCurrent()) return;
        ChatApi api = new ChatApi(request.context.getString(R.string.zolo_api_url), request.zoloApi);
        for (PendingMessage row : request.cache.sendablePendingMessages()) {
            ZoloApi.Session session = request.zoloApi.sessionFor(request.accountId, request.generation);
            if (session == null) return;
            request.cache.markSending(row);
            try {
                PendingMessage pending = request.cache.pendingMessage(row.clientMessageId);
                if (pending == null || !request.isCurrent()) return;
                String content = pending.content;
                Long attachmentId = pending.attachmentId;
                if (pending.localFilePath != null) {
                    File file = new File(pending.localFilePath);
                    if (!file.isFile()) throw new IOException("Không tìm thấy tệp đính kèm");
                    JSONObject upload = api.uploadMedia(session, file, pending.type);
                    if (!request.isCurrent()) return;
                    content = upload.getString("publicUrl");
                    attachmentId = upload.getLong("id");
                    request.cache.markUploaded(pending, content, attachmentId);
                    if (!file.delete()) file.deleteOnExit();
                }
                if (!request.isCurrent()) return;
                ChatApi.MessageDto confirmed = api.sendMessage(session, pending.conversationId, content,
                        pending.clientMessageId, pending.replyToMessageId, pending.type, attachmentId);
                if (!request.isCurrent()) return;
                request.cache.saveMessages(pending.conversationId, Collections.singletonList(confirmed));
                request.cache.removePending(pending.clientMessageId);
            } catch (Exception error) {
                if (!request.isCurrent()) return;
                String message = error.getMessage() == null ? "Gửi tin thất bại" : error.getMessage();
                if (isPermanent(error) || row.retryCount >= 4) {
                    request.cache.markFailed(row, message);
                    continue;
                }
                request.cache.markPending(row, message);
                return; // transient failure: retain FIFO order until reconnect/retry.
            }
        }
    }

    private static boolean isPermanent(Exception error) {
        if (!(error instanceof CollaborationApi.ApiException)) return false;
        int status = ((CollaborationApi.ApiException) error).status;
        return status >= 400 && status < 500 && status != 408 && status != 429;
    }

    private static final class Request {
        final Context context;
        final ChatCacheRepository cache;
        final ZoloApi zoloApi;
        final long accountId;
        final long generation;

        Request(Context context, ChatCacheRepository cache, ZoloApi zoloApi, long generation) {
            this.context = context;
            this.cache = cache;
            this.zoloApi = zoloApi;
            this.accountId = cache.accountId();
            this.generation = generation;
        }

        boolean isCurrent() {
            return cache.accountId() == accountId
                    && zoloApi.sessionFor(accountId, generation) != null;
        }
    }
}
