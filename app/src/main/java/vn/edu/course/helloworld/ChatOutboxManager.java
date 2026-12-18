package vn.edu.course.helloworld;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/** Application-scoped, account-bound delivery queue. Never retain an Activity. */
final class ChatOutboxManager {
    static final String WORK_NAME_PREFIX = "zolo.chat.outbox.";
    static final String INPUT_ACCOUNT_ID = "zolo.chat.outbox.account_id";

    private ChatOutboxManager() { }

    static void request(Context context, ChatCacheRepository cache, ZoloApi api, long generation) {
        if (cache == null || !cache.isAvailable()) return;
        if (api.sessionFor(cache.accountId(), generation) == null) return;
        enqueue(context, cache.accountId(), 0);
    }

    static void retry(Context context, ChatCacheRepository cache, ZoloApi api, long generation,
                      String clientMessageId) {
        if (cache == null || clientMessageId == null) return;
        ChatCacheRepository.IO.execute(() -> {
            cache.retryPending(clientMessageId);
            request(context, cache, api, generation);
        });
    }

    private static void drain(Request request) {
        if (request == null || !request.isCurrent()) return;
        // Being offline is not a delivery attempt. Leave retryCount unchanged and
        // wake later (or immediately via ChatActivity's network callback).
        if (!hasNetwork(request.context)) {
            return;
        }
        ChatApi api = new ChatApi(UiUtils.apiUrl(request.context), request.zoloApi);
        Set<Long> temporarilyBlockedConversations = new HashSet<>();
        long now = System.currentTimeMillis();
        for (PendingMessage row : request.cache.pendingOutboxMessages()) {
            if (request.isStopped()) return;
            if (request.cache.isConversationRevoked(row.conversationId)) continue;
            // Keep FIFO within one conversation, but a transient error there must not
            // starve pending messages from other conversations.
            if (temporarilyBlockedConversations.contains(row.conversationId)) continue;
            if (row.nextAttemptAtEpoch > now) {
                temporarilyBlockedConversations.add(row.conversationId);
                continue;
            }
            ZoloApi.Session session = request.zoloApi.sessionFor(request.accountId, request.generation);
            if (session == null) return;
            request.cache.markSending(row);
            try {
                PendingMessage pending = request.cache.pendingMessage(row.clientMessageId);
                if (pending == null) continue;
                if (!request.isCurrent()) return;
                String content = pending.content;
                Long attachmentId = pending.attachmentId;
                if (pending.localFilePath != null) {
                    File file = new File(pending.localFilePath);
                    if (!file.isFile()) throw new IOException("Không tìm thấy tệp đính kèm");
                    JSONObject upload = api.uploadMedia(session, file, pending.type);
                    if (request.isStopped() || !request.isCurrent()) return;
                    if (request.cache.isConversationRevoked(pending.conversationId)) continue;
                    content = upload.getString("publicUrl");
                    attachmentId = upload.getLong("id");
                    request.cache.markUploaded(pending, content, attachmentId);
                    if (!file.delete()) file.deleteOnExit();
                    // upload may have refreshed the same account's token; bind the
                    // send request to that refreshed snapshot, never a global token.
                    session = request.zoloApi.sessionFor(request.accountId, request.generation);
                    if (session == null) return;
                }
                if (request.isStopped() || !request.isCurrent()) return;
                ChatApi.MessageDto confirmed = api.sendMessage(session, pending.conversationId, content,
                        pending.clientMessageId, pending.replyToMessageId, pending.type, attachmentId);
                if (request.isStopped() || !request.isCurrent()) return;
                if (request.cache.isConversationRevoked(pending.conversationId)) continue;
                request.cache.saveMessages(pending.conversationId, Collections.singletonList(confirmed));
                request.cache.removePending(pending.clientMessageId);
            } catch (Exception error) {
                if (!request.isCurrent()) return;
                String message = error.getMessage() == null ? "Gửi tin thất bại" : error.getMessage();
                if (isPermanent(error) || row.retryCount >= 4) {
                    request.cache.markFailed(row, message);
                    continue;
                }
                long retryAt = System.currentTimeMillis() + retryDelayMs(row.retryCount + 1);
                request.cache.markPending(row, message, retryAt);
                temporarilyBlockedConversations.add(row.conversationId);
            }
        }
    }

    private static long retryDelayMs(int attempt) {
        // 1s, 2s, 4s ... capped at one minute. The value is persisted in Room.
        return Math.min(60_000L, 1_000L << Math.min(6, Math.max(0, attempt - 1)));
    }

    private static void enqueue(Context context, long accountId, long delayMs) {
        OneTimeWorkRequest request = newRequest(accountId, delayMs);
        WorkManager.getInstance(context.getApplicationContext()).enqueueUniqueWork(
                WORK_NAME_PREFIX + accountId, ExistingWorkPolicy.APPEND_OR_REPLACE, request);
    }

    /** Visible to instrumentation tests: the account is part of durable worker input. */
    static OneTimeWorkRequest newRequest(long accountId, long delayMs) {
        Constraints constraints = new Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build();
        return new OneTimeWorkRequest.Builder(OutboxWorker.class)
                .setConstraints(constraints)
                .setInitialDelay(Math.max(0, delayMs), TimeUnit.MILLISECONDS)
                .setInputData(inputDataFor(accountId))
                .addTag(WORK_NAME_PREFIX + accountId)
                .build();
    }

    static Data inputDataFor(long accountId) {
        return new Data.Builder().putLong(INPUT_ACCOUNT_ID, accountId).build();
    }

    /** Persistent replacement for the former process-bound ScheduledExecutorService. */
    public static final class OutboxWorker extends Worker {
        public OutboxWorker(@NonNull Context context, @NonNull WorkerParameters parameters) {
            super(context, parameters);
        }

        @NonNull @Override public Result doWork() {
            Context context = getApplicationContext();
            long scheduledAccountId = getInputData().getLong(INPUT_ACCOUNT_ID, -1L);
            if (scheduledAccountId <= 0 || isStopped()) return Result.success();
            ZoloApi api = ZoloApi.get(context);
            if (!api.hasSession()) return Result.success();
            ChatCacheRepository cache = new ChatCacheRepository(context, api.getAccessToken());
            if (!cache.isAvailable()) return Result.retry();
            // A queued task belongs to one account only. Never let a later account
            // login process the former account's durable outbox.
            if (cache.accountId() != scheduledAccountId) return Result.success();
            Request request = new Request(context, cache, api, api.sessionGeneration(), this::isStopped);
            if (!request.isCurrent()) return Result.success();
            try {
                drain(request);
                Long next = cache.nextOutboxHeadAttemptAt();
                if (next != null && !isStopped() && request.isCurrent()) {
                    enqueue(context, request.accountId,
                            Math.max(0, next - System.currentTimeMillis()));
                }
                return Result.success();
            } catch (RuntimeException e) {
                return Result.retry();
            }
        }
    }

    private static boolean hasNetwork(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return true;
        Network network = manager.getActiveNetwork();
        NetworkCapabilities caps = network == null ? null : manager.getNetworkCapabilities(network);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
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
        final BooleanSupplier stopped;

        Request(Context context, ChatCacheRepository cache, ZoloApi zoloApi, long generation,
                BooleanSupplier stopped) {
            this.context = context;
            this.cache = cache;
            this.zoloApi = zoloApi;
            this.accountId = cache.accountId();
            this.generation = generation;
            this.stopped = stopped;
        }

        boolean isCurrent() {
            return cache.accountId() == accountId
                    && zoloApi.sessionFor(accountId, generation) != null;
        }

        boolean isStopped() {
            return stopped.getAsBoolean() || Thread.currentThread().isInterrupted();
        }
    }
}
