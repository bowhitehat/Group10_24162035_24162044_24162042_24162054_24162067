package vn.edu.course.helloworld;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import io.socket.client.Ack;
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
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run, refreshes::add);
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
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, Runnable::run, refreshes::add);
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
        CollaborationRealtime realtime = new CollaborationRealtime(socket, Runnable::run, outgoing::add, refreshes::add);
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

        void reply(int index, JSONObject payload) {
            acks.get(index).call(payload);
        }
    }
}
