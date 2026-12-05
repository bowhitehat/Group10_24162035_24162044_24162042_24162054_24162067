package vn.edu.course.helloworld;

import android.os.Handler;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.LongConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.socket.client.AckWithTimeout;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;
import io.socket.thread.EventThread;

/** Adds TV4 subscriptions without owning or disconnecting TV2's shared socket. */
final class CollaborationRealtime {
    enum ConnectionState { STOPPED, CONNECTING, CONNECTED, DISCONNECTED, REST_ONLY }
    private ConnectionState connectionState = ConnectionState.STOPPED;
    private Consumer<ConnectionState> connectionListener = ignored -> { };

    void setConnectionListener(Consumer<ConnectionState> listener) {
        connectionListener = listener;
        listener.accept(connectionState);
    }

    private void connectionState(ConnectionState value) {
        if (connectionState == value) return;
        connectionState = value;
        connectionListener.accept(value);
    }
    private static final String JOIN = "collaboration_join";
    private static final String LEAVE = "collaboration_leave";
    private static final String CHANGED = "collaboration_changed";
    private static final String RETRYABLE_ERROR = "COLLABORATION_UNAVAILABLE";
    private static final int MAX_JOIN_ATTEMPTS = 3;
    private static final long INITIAL_RETRY_DELAY_MS = 500;
    private static final List<String> CHANGES = Arrays.asList(
            "poll_created", "poll_updated", "poll_closed", "task_created", "task_updated");
    private final Socket socket;
    private final Executor main;
    private final Executor socketThread;
    private final RetryScheduler retries;
    private BooleanSupplier authenticated;
    private final LongConsumer refresh;
    private final Emitter.Listener connected;
    private final Emitter.Listener disconnected;
    private final Emitter.Listener connectionFailed;
    private final Emitter.Listener changed;
    private long spaceId;
    private long revision;
    private String connectionId;
    private int attempts;
    private Runnable cancelRetry;
    private boolean joined;
    private boolean connectionFailureReported;

    CollaborationRealtime(Socket socket, Handler main, LongConsumer refresh) {
        this(socket, main::post, EventThread::exec, (task, delayMs) -> {
            main.postDelayed(task, delayMs);
            return () -> main.removeCallbacks(task);
        }, refresh);
    }

    CollaborationRealtime(Socket socket, Handler main, BooleanSupplier authenticated, LongConsumer refresh) {
        this(socket, main, refresh);
        this.authenticated = authenticated;
    }

    CollaborationRealtime(Socket socket, Executor main, Executor socketThread,
                          RetryScheduler retries, LongConsumer refresh) {
        this.socket = socket;
        this.authenticated = socket::connected;
        this.main = main;
        this.socketThread = socketThread;
        this.retries = retries;
        this.refresh = refresh;
        connected = args -> main.execute(this::joinIfConnected);
        disconnected = args -> main.execute(() -> {
            resetJoin();
            if (spaceId > 0) connectionState(ConnectionState.DISCONNECTED);
        });
        connectionFailed = args -> main.execute(() -> {
            if (spaceId > 0) connectionState(ConnectionState.DISCONNECTED);
            if (spaceId > 0 && !connectionFailureReported) {
                connectionFailureReported = true;
                refresh.accept(spaceId);
            }
        });
        changed = args -> main.execute(() -> onChange(payload(args)));
    }

    void watchSpace(long nextSpaceId) {
        if (spaceId == nextSpaceId) return;
        long previous = spaceId;
        resetJoin();
        spaceId = nextSpaceId;
        connectionState(nextSpaceId > 0 ? ConnectionState.CONNECTING : ConnectionState.STOPPED);
        if (previous != 0) onConnection(socket.id(),
                () -> socket.emit(LEAVE, space(previous)));
        if (previous == 0) {
            socket.on(Socket.EVENT_CONNECT, connected);
            socket.on(Socket.EVENT_DISCONNECT, disconnected);
            socket.on(Socket.EVENT_CONNECT_ERROR, connectionFailed);
            socket.on(CHANGED, changed);
        } else if (nextSpaceId == 0) {
            socket.off(Socket.EVENT_CONNECT, connected);
            socket.off(Socket.EVENT_DISCONNECT, disconnected);
            socket.off(Socket.EVENT_CONNECT_ERROR, connectionFailed);
            socket.off(CHANGED, changed);
        }
        joinIfConnected();
    }

    private void resetJoin() {
        revision++;
        if (cancelRetry != null) {
            cancelRetry.run();
            cancelRetry = null;
        }
        connectionId = null;
        attempts = 0;
        joined = false;
        connectionFailureReported = false;
    }

    private void joinIfConnected() {
        if (spaceId == 0 || !authenticated.getAsBoolean()) return;
        String id = socket.id();
        if (id == null || id.equals(connectionId)) return;
        resetJoin();
        connectionId = id;
        emitJoin(id);
    }

    private void emitJoin(String id) {
        connectionState(ConnectionState.CONNECTING);
        attempts++;
        long requestedSpace = spaceId;
        long attempt = ++revision;
        onConnection(id, () -> socket.emit(JOIN,
                new Object[]{space(requestedSpace)}, new AckWithTimeout(5_000) {
                    @Override public void onSuccess(Object... args) {
                        main.execute(() -> finishJoin(attempt, id, requestedSpace,
                                payload(args), false));
                    }

                    @Override public void onTimeout() {
                        main.execute(() -> finishJoin(attempt, id, requestedSpace,
                                null, true));
                    }
                }));
    }

    private void onConnection(String id, Runnable emit) {
        if (id == null) return;
        socketThread.execute(() -> {
            if (authenticated.getAsBoolean() && id.equals(socket.id())) emit.run();
        });
    }

    private void finishJoin(long attempt, String id, long requestedSpace,
                            JSONObject reply, boolean timedOut) {
        if (!isCurrent(attempt, id)) return;
        long finishedAttempt = ++revision;
        JSONObject data = reply == null ? null : reply.optJSONObject("data");
        joined = reply != null && reply.optBoolean("success") && data != null
                && data.optLong("spaceId") == requestedSpace;
        JSONObject error = reply == null ? null : reply.optJSONObject("error");
        boolean retryable = timedOut || (error != null
                && RETRYABLE_ERROR.equals(error.optString("code")));
        connectionState(joined ? ConnectionState.CONNECTED
                : retryable && attempts < MAX_JOIN_ATTEMPTS ? ConnectionState.CONNECTING : ConnectionState.REST_ONLY);
        if (!joined && retryable && attempts < MAX_JOIN_ATTEMPTS) {
            cancelRetry = retries.schedule(() -> {
                if (!isCurrent(finishedAttempt, id)) return;
                cancelRetry = null;
                emitJoin(id);
            }, INITIAL_RETRY_DELAY_MS * attempts);
        }
        if (joined || attempts == 1 || !retryable) refresh.accept(requestedSpace);
    }

    private boolean isCurrent(long expectedRevision, String id) {
        return revision == expectedRevision && authenticated.getAsBoolean() && id.equals(socket.id());
    }

    private void onChange(JSONObject change) {
        if (joined && authenticated.getAsBoolean() && connectionId != null
                && connectionId.equals(socket.id()) && change != null
                && change.optLong("spaceId") == spaceId
                && CHANGES.contains(change.optString("type"))) {
            refresh.accept(spaceId);
        }
    }

    private static JSONObject payload(Object[] args) {
        return args.length > 0 && args[0] instanceof JSONObject ? (JSONObject) args[0] : null;
    }

    private static JSONObject space(long id) {
        return new JSONObject(Collections.singletonMap("spaceId", id));
    }

    interface RetryScheduler {
        Runnable schedule(Runnable retry, long delayMs);
    }
}
