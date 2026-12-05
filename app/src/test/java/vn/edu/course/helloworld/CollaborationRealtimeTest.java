package vn.edu.course.helloworld;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import io.socket.client.Ack;
import io.socket.client.AckWithTimeout;
import io.socket.client.Manager;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CollaborationRealtimeTest {
    @Test
    public void joinsAndResyncsOnReconnectAndIgnoresChangesFromOtherSpaces() throws Exception {
        FakeSocket socket = new FakeSocket();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                new FakeRetries(), refreshes::add);
        realtime.watchSpace(42);
        assertTrue(socket.joins.isEmpty());

        socket.connectedAs("first");
        socket.fire(Socket.EVENT_CONNECT);
        assertEquals(List.of(42L), socket.joins);
        socket.change(42, "poll_updated");
        assertTrue(refreshes.isEmpty());

        socket.acknowledge(0, 42);
        socket.change(13, "task_created");
        socket.change(42, "unknown");
        socket.change(42, "poll_updated");
        assertEquals(List.of(42L, 42L), refreshes);

        socket.connectionLost();
        socket.connectedAs("second");
        assertEquals(List.of(42L, 42L), socket.joins);
        socket.acknowledge(1, 42);
        assertEquals(List.of(42L, 42L, 42L), refreshes);
        realtime.watchSpace(0);
    }

    @Test
    public void switchAndStopIgnoreOldAcksAndKeepChatListeners() throws Exception {
        FakeSocket socket = new FakeSocket();
        socket.connectedAs("first");
        Emitter.Listener chat = args -> {};
        socket.on("new_message", chat);
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                new FakeRetries(), refreshes::add);
        realtime.watchSpace(42);
        realtime.watchSpace(43);

        socket.acknowledge(0, 42);
        assertTrue(refreshes.isEmpty());
        socket.reply(1, new JSONObject().put("success", false));
        socket.change(43, "task_updated");
        assertEquals(List.of(43L), refreshes); // REST fallback after rejected join.

        socket.connectionLost();
        socket.connectedAs("second");
        realtime.watchSpace(0);
        socket.acknowledge(2, 43);
        socket.change(43, "task_updated");
        assertEquals(List.of(43L), refreshes);
        assertEquals(List.of(42L, 43L), socket.leaves);
        assertFalse(socket.hasListeners("collaboration_changed"));
        assertFalse(socket.hasListeners(Socket.EVENT_CONNECT));
        assertFalse(socket.hasListeners(Socket.EVENT_DISCONNECT));
        assertTrue(socket.hasListeners("new_message"));
        assertTrue(socket.connected());
    }

    @Test
    public void queuedJoinAndLeaveFromOldConnectionDoNotReplayOnReconnect() throws Exception {
        FakeSocket socket = new FakeSocket();
        ArrayDeque<Runnable> outgoing = new ArrayDeque<>();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, outgoing::add,
                new FakeRetries(), refreshes::add);
        socket.connectedAs("first");
        realtime.watchSpace(42);
        realtime.watchSpace(43);
        socket.connectionLost();
        socket.connectedAs("second");
        while (!outgoing.isEmpty()) outgoing.remove().run();

        assertEquals(List.of(43L), socket.joins);
        assertTrue(socket.leaves.isEmpty());
        socket.acknowledge(0, 43);
        assertEquals(List.of(43L), refreshes);
        realtime.watchSpace(0);
        outgoing.remove().run();
        assertEquals(List.of(43L), socket.leaves);
    }

    @Test
    public void ackTimeoutRetriesTwiceWithBackoffAndFallsBackToRestOnce() {
        FakeSocket socket = new FakeSocket();
        FakeRetries retries = new FakeRetries();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                retries, refreshes::add);
        socket.connectedAs("first");
        realtime.watchSpace(42);

        socket.timeout(0);
        assertEquals(List.of(42L), socket.joins);
        assertEquals(List.of(42L), refreshes);
        retries.runNext();
        socket.timeout(1);
        retries.runNext();
        socket.timeout(2);

        socket.fire(Socket.EVENT_CONNECT);
        assertEquals(List.of(42L, 42L, 42L), socket.joins);
        assertEquals(List.of(500L, 1000L), retries.delays);
        assertTrue(retries.pending.isEmpty());
        assertEquals(List.of(42L), refreshes);
    }

    @Test
    public void transientAckRetriesThenResyncsAndIgnoresLateAck() throws Exception {
        FakeSocket socket = new FakeSocket();
        FakeRetries retries = new FakeRetries();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                retries, refreshes::add);
        socket.connectedAs("first");
        realtime.watchSpace(42);

        socket.reject(0, "COLLABORATION_UNAVAILABLE");
        socket.acknowledge(0, 42);
        socket.change(42, "poll_updated");
        assertEquals(List.of(42L), refreshes);
        retries.runNext();
        socket.acknowledge(1, 42);
        socket.change(42, "poll_updated");

        assertEquals(List.of(42L, 42L), socket.joins);
        assertEquals(List.of(42L, 42L, 42L), refreshes);
        assertTrue(retries.pending.isEmpty());
    }

    @Test
    public void deniedOrExpiredSessionDoesNotScheduleRetry() throws Exception {
        FakeSocket socket = new FakeSocket();
        FakeRetries retries = new FakeRetries();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                retries, refreshes::add);
        socket.connectedAs("first");
        realtime.watchSpace(42);
        socket.reject(0, "GROUP_NOT_FOUND");
        realtime.watchSpace(42);
        socket.fire(Socket.EVENT_CONNECT);
        assertEquals(List.of(42L), socket.joins);
        assertTrue(retries.delays.isEmpty());

        socket.connectionLost();
        socket.connectedAs("second");
        socket.reject(1, "SESSION_REVOKED");
        assertEquals(List.of(42L, 42L), socket.joins);
        assertEquals(List.of(42L, 42L), refreshes);
        assertTrue(retries.delays.isEmpty());
    }

    @Test
    public void denialAfterTransientFailureStopsRetriesAndRechecksRestAccess() throws Exception {
        FakeSocket socket = new FakeSocket();
        FakeRetries retries = new FakeRetries();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                retries, refreshes::add);
        socket.connectedAs("first");
        realtime.watchSpace(42);
        socket.timeout(0);
        retries.runNext();
        socket.reject(1, "GROUP_NOT_FOUND");
        assertEquals(List.of(42L, 42L), socket.joins);
        assertEquals(List.of(42L, 42L), refreshes);
        assertEquals(List.of(500L), retries.delays);
        assertTrue(retries.pending.isEmpty());
    }

    @Test
    public void spaceSwitchAndDisconnectCancelOldRetriesAndReconnectRestartsBudget() throws Exception {
        FakeSocket socket = new FakeSocket();
        FakeRetries retries = new FakeRetries();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                retries, refreshes::add);
        socket.connectedAs("first");
        realtime.watchSpace(42);
        socket.timeout(0);
        Runnable oldSpaceRetry = retries.pending.getFirst();
        realtime.watchSpace(43);
        assertTrue(retries.pending.isEmpty());
        oldSpaceRetry.run();

        socket.timeout(1);
        retries.runNext();
        socket.timeout(2);
        Runnable oldConnectionRetry = retries.pending.getFirst();
        socket.connectionLost();
        assertTrue(retries.pending.isEmpty());
        socket.connectedAs("second");
        oldConnectionRetry.run();
        socket.timeout(3);
        retries.runNext();
        socket.acknowledge(4, 43);

        assertEquals(List.of(42L, 43L, 43L, 43L, 43L), socket.joins);
        assertEquals(List.of(500L, 500L, 1000L, 500L), retries.delays);
        assertEquals(List.of(42L, 43L, 43L, 43L), refreshes);
        assertTrue(retries.pending.isEmpty());
    }

    @Test
    public void connectErrorRequestsOneRestRefreshAndDetachesWithTheScreen() {
        FakeSocket socket = new FakeSocket();
        List<Long> refreshes = new ArrayList<>();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                new FakeRetries(), refreshes::add);
        realtime.watchSpace(42);
        socket.fire(Socket.EVENT_CONNECT_ERROR);
        socket.fire(Socket.EVENT_CONNECT_ERROR);
        assertEquals(List.of(42L), refreshes);
        realtime.watchSpace(0);
        socket.fire(Socket.EVENT_CONNECT_ERROR);
        assertEquals(List.of(42L), refreshes);
        assertFalse(socket.hasListeners(Socket.EVENT_CONNECT_ERROR));
    }

    @Test public void connectionLabelRequiresAckAndTracksReconnectAndStop() throws Exception {
        FakeSocket socket = new FakeSocket();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run,
                new FakeRetries(), ignored -> { });
        List<CollaborationRealtime.ConnectionState> states = new ArrayList<>();
        realtime.setConnectionListener(states::add);
        realtime.watchSpace(42);
        socket.connectedAs("one"); socket.acknowledge(0, 42);
        socket.connectionLost(); socket.connectedAs("two"); socket.acknowledge(1, 42);
        realtime.watchSpace(0);
        assertEquals(List.of(CollaborationRealtime.ConnectionState.STOPPED,
                CollaborationRealtime.ConnectionState.CONNECTING, CollaborationRealtime.ConnectionState.CONNECTED,
                CollaborationRealtime.ConnectionState.DISCONNECTED, CollaborationRealtime.ConnectionState.CONNECTING,
                CollaborationRealtime.ConnectionState.CONNECTED, CollaborationRealtime.ConnectionState.STOPPED), states);
    }
    @Test public void exhaustedJoinShowsRestFallbackWithoutClaimingLiveConnection() {
        FakeSocket socket = new FakeSocket(); FakeRetries retries = new FakeRetries();
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run, retries, ignored -> { });
        List<CollaborationRealtime.ConnectionState> states = new ArrayList<>();
        realtime.setConnectionListener(states::add);
        socket.connectedAs("one"); realtime.watchSpace(42);
        socket.timeout(0); retries.runNext(); socket.timeout(1); retries.runNext(); socket.timeout(2);
        assertEquals(CollaborationRealtime.ConnectionState.REST_ONLY, states.get(states.size() - 1));
        assertFalse(states.contains(CollaborationRealtime.ConnectionState.CONNECTED));
        assertTrue(retries.pending.isEmpty());
        realtime.watchSpace(0);
    }

    private static final class FakeRetries implements CollaborationRealtime.RetryScheduler {
        final ArrayDeque<Runnable> pending = new ArrayDeque<>();
        final List<Long> delays = new ArrayList<>();

        @Override public Runnable schedule(Runnable retry, long delayMs) {
            delays.add(delayMs);
            pending.add(retry);
            return () -> pending.remove(retry);
        }

        void runNext() {
            pending.remove().run();
        }
    }

    private static final class FakeSocket extends Socket {
        final List<Long> joins = new ArrayList<>();
        final List<Long> leaves = new ArrayList<>();
        final List<Ack> acks = new ArrayList<>();
        private String id;

        FakeSocket() { super(new Manager(), "/", new Manager.Options()); }
        @Override public String id() { return id; }
        @Override public boolean connected() { return id != null; }
        @Override public Emitter emit(String event, Object... args) {
            assertEquals("collaboration_leave", event);
            leaves.add(((JSONObject) args[0]).optLong("spaceId"));
            return this;
        }
        @Override public Emitter emit(String event, Object[] args, Ack ack) {
            assertEquals("collaboration_join", event);
            joins.add(((JSONObject) args[0]).optLong("spaceId"));
            acks.add(ack);
            return this;
        }

        void fire(String event, Object... args) {
            for (Emitter.Listener listener : listeners(event)) listener.call(args);
        }

        void connectedAs(String id) {
            this.id = id;
            fire(Socket.EVENT_CONNECT);
        }

        void connectionLost() {
            id = null;
            fire(Socket.EVENT_DISCONNECT);
        }

        void change(long spaceId, String type) throws Exception {
            fire("collaboration_changed", new JSONObject().put("spaceId", spaceId).put("type", type));
        }

        void acknowledge(int index, long spaceId) throws Exception {
            reply(index, new JSONObject().put("success", true)
                    .put("data", new JSONObject().put("spaceId", spaceId)));
        }

        void reject(int index, String code) throws Exception {
            reply(index, new JSONObject().put("success", false).put("error", new JSONObject().put("code", code)));
        }

        void timeout(int index) {
            AckWithTimeout ack = (AckWithTimeout) acks.get(index);
            ack.cancelTimer();
            ack.onTimeout();
        }

        void reply(int index, JSONObject payload) {
            acks.get(index).call(payload);
        }
    }
}
