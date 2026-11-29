package vn.edu.course.helloworld;

import android.os.Handler;
import org.json.JSONObject;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;

/** A foreground listener on the shared socket. It never disconnects Chat/Collaboration/calls. */
final class UniSpaceRealtime {
    interface Scheduler { Runnable schedule(Runnable action, long delayMillis); }
    private final Socket socket;
    private final Executor main;
    private final Scheduler scheduler;
    private final BooleanSupplier allowed, canRefresh;
    private final LongPredicate relevant;
    private final Runnable refresh;
    private final LongConsumer revoked;
    private final Emitter.Listener connected, failed, disconnected, changed;
    private Runnable cancelRefresh, cancelFallback;
    private boolean active, dirty, connectionFailureReported;

    UniSpaceRealtime(Socket socket, Handler handler, BooleanSupplier allowed, BooleanSupplier canRefresh,
                     LongPredicate relevant, Runnable refresh, LongConsumer revoked) {
        this(socket, handler::post, (action, delay) -> {
            handler.postDelayed(action, delay);
            return () -> handler.removeCallbacks(action);
        }, allowed, canRefresh, relevant, refresh, revoked);
    }

    UniSpaceRealtime(Socket socket, Executor main, Scheduler scheduler, BooleanSupplier allowed,
                     BooleanSupplier canRefresh, LongPredicate relevant, Runnable refresh, LongConsumer revoked) {
        this.socket = socket; this.main = main; this.scheduler = scheduler;
        this.allowed = allowed; this.canRefresh = canRefresh; this.relevant = relevant;
        this.refresh = refresh; this.revoked = revoked;
        connected = args -> main.execute(() -> { connectionFailureReported = false; signal(); });
        disconnected = args -> main.execute(this::signal);
        failed = args -> main.execute(() -> {
            if (!connectionFailureReported) { connectionFailureReported = true; signal(); }
        });
        changed = args -> main.execute(() -> {
            if (!active || !allowed.getAsBoolean() || !socket.connected() || args.length == 0
                    || !(args[0] instanceof JSONObject)) return;
            JSONObject item = (JSONObject) args[0];
            long id = item.optLong("spaceId", -1);
            String kind = item.optString("kind");
            if (id <= 0 || !(kind.equals("CHANGED") || kind.equals("ACCESS_CHANGED") || kind.equals("ACCOUNT"))) return;
            if (kind.equals("ACCESS_CHANGED")) revoked.accept(id);
            if (kind.equals("ACCOUNT") || relevant.test(id)) signal();
        });
    }

    void start() {
        if (active) return;
        active = true;
        socket.on(Socket.EVENT_CONNECT, connected);
        socket.on(Socket.EVENT_DISCONNECT, disconnected);
        socket.on(Socket.EVENT_CONNECT_ERROR, failed);
        socket.on("unispace_changed", changed);
        signal(); // Reconcile changes missed while this screen was in the background.
        fallback();
    }

    private void fallback() {
        cancelFallback = scheduler.schedule(() -> {
            if (!active) return;
            signal();
            fallback();
        }, 30000);
    }

    void signal() {
        if (!active || !allowed.getAsBoolean()) return;
        dirty = true;
        poke();
    }

    void poke() {
        if (!active || !dirty || cancelRefresh != null || !allowed.getAsBoolean() || !canRefresh.getAsBoolean()) return;
        cancelRefresh = scheduler.schedule(() -> {
            cancelRefresh = null;
            if (!active || !dirty || !allowed.getAsBoolean() || !canRefresh.getAsBoolean()) return;
            dirty = false;
            refresh.run();
        }, 300);
    }

    void stop() {
        active = false; dirty = false;
        if (cancelRefresh != null) cancelRefresh.run();
        if (cancelFallback != null) cancelFallback.run();
        cancelRefresh = null; cancelFallback = null;
        socket.off(Socket.EVENT_CONNECT, connected);
        socket.off(Socket.EVENT_DISCONNECT, disconnected);
        socket.off(Socket.EVENT_CONNECT_ERROR, failed);
        socket.off("unispace_changed", changed);
    }
}
