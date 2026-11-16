package vn.edu.course.helloworld;

import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.LongConsumer;

import io.socket.client.AckWithTimeout;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;
import io.socket.thread.EventThread;

/** Subscribes on a socket whose authentication and lifecycle belong to Chat. */
final class CollaborationRealtime {
    private static final String JOIN = "collaboration_join";
    private static final String LEAVE = "collaboration_leave";
    private static final String CHANGED = "collaboration_changed";
    private static final List<String> CHANGES = Arrays.asList(
            "poll_created", "poll_updated", "poll_closed", "task_created", "task_updated");
    private final Socket socket;
    private final Executor main;
    private final Executor socketThread;
    private final LongConsumer refresh;
    private final Emitter.Listener connected;
    private final Emitter.Listener disconnected;
    private final Emitter.Listener changed;
    private long spaceId;
    private long revision;
    private String connectionId;
    private boolean joined;

    CollaborationRealtime(Socket socket, Executor main, LongConsumer refresh) {
        this(socket, main, EventThread::exec, refresh);
    }

    CollaborationRealtime(Socket socket, Executor main, Executor socketThread, LongConsumer refresh) {
        this.socket = socket;
        this.main = main;
        this.socketThread = socketThread;
        this.refresh = refresh;
        connected = args -> main.execute(this::joinIfConnected);
        disconnected = args -> main.execute(this::resetJoin);
        changed = args -> main.execute(() -> onChange(payload(args)));
    }

    // Call on the main thread. A zero ID detaches this screen's listeners.
    void watchSpace(long nextSpaceId) {
        if (spaceId == nextSpaceId) return;
        long previous = spaceId;
        resetJoin();
        spaceId = nextSpaceId;
        if (previous != 0) onConnection(socket.id(), () -> socket.emit(LEAVE, space(previous)));
        if (previous == 0) {
            socket.on(Socket.EVENT_CONNECT, connected);
            socket.on(Socket.EVENT_DISCONNECT, disconnected);
            socket.on(CHANGED, changed);
        } else if (nextSpaceId == 0) {
            socket.off(Socket.EVENT_CONNECT, connected);
            socket.off(Socket.EVENT_DISCONNECT, disconnected);
            socket.off(CHANGED, changed);
        }
        joinIfConnected();
    }

    private void resetJoin() {
        revision++;
        connectionId = null;
        joined = false;
    }

    private void joinIfConnected() {
        if (spaceId == 0 || !socket.connected()) return;
        String id = socket.id();
        if (id == null || id.equals(connectionId)) return;
        connectionId = id;
        long requestedSpace = spaceId;
        long attempt = ++revision;
        onConnection(id, () -> socket.emit(JOIN, new Object[]{space(requestedSpace)}, new AckWithTimeout(5_000) {
            @Override public void onSuccess(Object... args) {
                main.execute(() -> finishJoin(attempt, id, requestedSpace, payload(args)));
            }

            @Override public void onTimeout() {
                main.execute(() -> finishJoin(attempt, id, requestedSpace, null));
            }
        }));
    }

    private void onConnection(String id, Runnable emit) {
        if (id == null) return;
        // Check on the Socket.IO thread so a disconnected emit cannot buffer and replay on a new connection.
        socketThread.execute(() -> {
            if (socket.connected() && id.equals(socket.id())) emit.run();
        });
    }

    private void finishJoin(long attempt, String id, long requestedSpace, JSONObject reply) {
        if (attempt != revision || !socket.connected() || !id.equals(socket.id())) return;
        JSONObject data = reply == null ? null : reply.optJSONObject("data");
        joined = reply != null && reply.optBoolean("success") && data != null
                && data.optLong("spaceId") == requestedSpace;
        // After a successful rejoin, REST catches changes missed while disconnected.
        // REST also remains available if the socket could not join.
        refresh.accept(requestedSpace);
    }

    private void onChange(JSONObject change) {
        if (joined && socket.connected() && connectionId.equals(socket.id())
                && change != null && change.optLong("spaceId") == spaceId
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
}
