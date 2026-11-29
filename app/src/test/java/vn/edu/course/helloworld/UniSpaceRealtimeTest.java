package vn.edu.course.helloworld;

import org.json.JSONObject;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import io.socket.client.Manager;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;
import static org.junit.Assert.*;

public class UniSpaceRealtimeTest {
    private static final class Job {
        final Runnable action; final long delay;
        Job(Runnable action, long delay) { this.action = action; this.delay = delay; }
    }
    private static final class Scheduler implements UniSpaceRealtime.Scheduler {
        final List<Job> jobs = new ArrayList<>();
        public Runnable schedule(Runnable action, long delay) {
            Job job = new Job(action, delay); jobs.add(job); return () -> jobs.remove(job);
        }
        void run(long delay) {
            Job found = null;
            for (Job job : jobs) if (job.delay == delay) { found = job; break; }
            if (found != null) { jobs.remove(found); found.action.run(); }
        }
        int count(long delay) { int n = 0; for (Job job : jobs) if (job.delay == delay) n++; return n; }
    }
    private static final class FakeSocket extends Socket {
        boolean connected = true;
        FakeSocket() { super(new Manager(), "/", new Manager.Options()); }
        @Override public boolean connected() { return connected; }
        void fire(String event, Object... args) { for (Emitter.Listener listener : listeners(event)) listener.call(args); }
        void change(long spaceId, String kind) throws Exception {
            fire("unispace_changed", new JSONObject().put("spaceId", spaceId).put("kind", kind));
        }
    }
    private static final class Harness {
        final FakeSocket socket = new FakeSocket();
        final Scheduler scheduler = new Scheduler();
        final List<Long> revoked = new ArrayList<>();
        boolean allowed = true, ready = true;
        int loads;
        final UniSpaceRealtime realtime = new UniSpaceRealtime(socket, Runnable::run, scheduler,
                () -> allowed, () -> ready, id -> id == 42, () -> loads++, revoked::add);
        void start() { realtime.start(); scheduler.run(300); }
        void flush() { scheduler.run(300); }
    }

    @Test public void startsOnceAndResyncsAfterReconnect() {
        Harness h = new Harness();
        h.realtime.start(); h.realtime.start();
        assertEquals(1, h.scheduler.count(300));
        assertEquals(1, h.socket.listeners("unispace_changed").size());
        h.flush(); assertEquals(1, h.loads);
        h.socket.fire(Socket.EVENT_DISCONNECT);
        h.socket.fire(Socket.EVENT_CONNECT);
        h.flush(); assertEquals(2, h.loads);
    }
    @Test public void coalescesBurstsAndIgnoresOtherSpaces() throws Exception {
        Harness h = new Harness(); h.start();
        h.socket.change(43, "CHANGED"); h.flush(); assertEquals(1, h.loads);
        for (int i = 0; i < 20; i++) h.socket.change(42, "CHANGED");
        assertEquals(1, h.scheduler.count(300));
        h.flush(); assertEquals(2, h.loads);
    }
    @Test public void defersUntilNetworkOrDialogOrTypingBlocksAreCleared() throws Exception {
        Harness h = new Harness(); h.start();
        h.ready = false;
        h.socket.change(42, "CHANGED");
        h.flush(); assertEquals(1, h.loads);
        assertEquals(0, h.scheduler.count(300));
        h.ready = true; h.realtime.poke();
        h.flush(); assertEquals(2, h.loads);
    }
    @Test public void rechecksTheFormStateBeforeRunningAScheduledRefresh() throws Exception {
        Harness h = new Harness(); h.start();
        h.socket.change(42, "CHANGED");
        h.ready = false;
        h.flush(); assertEquals(1, h.loads);
        h.ready = true; h.realtime.poke();
        h.flush(); assertEquals(2, h.loads);
    }
    @Test public void keepsChangesThatArriveWhileARefreshIsRunning() throws Exception {
        Harness h = new Harness(); h.start();
        h.socket.change(42, "CHANGED"); h.flush();
        h.ready = false;
        h.socket.change(42, "CHANGED");
        h.socket.change(42, "CHANGED");
        h.ready = true; h.realtime.poke(); h.flush();
        assertEquals(3, h.loads);
    }
    @Test public void handlesAccessRevocationImmediatelyEvenWhenAFormIsOpen() throws Exception {
        Harness h = new Harness(); h.start(); h.ready = false;
        h.socket.change(42, "ACCESS_CHANGED");
        assertEquals(List.of(42L), h.revoked);
        assertEquals(1, h.loads);
        h.ready = true; h.realtime.poke(); h.flush();
        assertEquals(2, h.loads);
    }
    @Test public void privateAccountChangesRefreshEvenWhenTheSpaceIsNotSelected() throws Exception {
        Harness h = new Harness(); h.start();
        h.socket.change(77, "ACCOUNT"); h.flush();
        assertEquals(2, h.loads);
    }
    @Test public void stopCancelsPendingWorkAndKeepsOtherModulesListenersAndSocket() throws Exception {
        Harness h = new Harness();
        Emitter.Listener chat = args -> {};
        Emitter.Listener collaboration = args -> {};
        h.socket.on("new_message", chat); h.socket.on(Socket.EVENT_CONNECT, collaboration);
        h.start();
        h.socket.change(42, "CHANGED");
        h.realtime.stop();
        h.flush(); h.scheduler.run(30000);
        assertEquals(1, h.loads);
        assertFalse(h.socket.hasListeners("unispace_changed"));
        assertTrue(h.socket.hasListeners("new_message"));
        assertEquals(1, h.socket.listeners(Socket.EVENT_CONNECT).size());
        assertTrue(h.socket.connected());
        assertTrue(h.scheduler.jobs.isEmpty());
    }
    @Test public void ignoresQueuedPacketsAfterStopOrAccountSwitch() throws Exception {
        Harness h = new Harness(); h.start();
        h.socket.change(42, "CHANGED"); h.allowed = false; h.flush();
        assertEquals(1, h.loads);
        h.socket.change(42, "ACCESS_CHANGED");
        assertTrue(h.revoked.isEmpty());
        h.realtime.stop();
        h.socket.fire(Socket.EVENT_CONNECT); h.flush();
        assertEquals(1, h.loads);
    }
    @Test public void rejectsMalformedPacketsAndDisconnectedOldFrames() throws Exception {
        Harness h = new Harness(); h.start();
        h.socket.fire("unispace_changed", 123);
        h.socket.change(-1, "CHANGED");
        h.socket.change(42, "unknown");
        h.socket.connected = false; h.socket.change(42, "CHANGED");
        h.flush(); assertEquals(1, h.loads);
    }
    @Test public void fallsBackToRestAndCancelsTheTimerInTheBackground() {
        Harness h = new Harness(); h.start();
        h.scheduler.run(30000); h.flush();
        assertEquals(2, h.loads);
        assertEquals(1, h.scheduler.count(30000));
        h.realtime.stop(); h.scheduler.run(30000); h.flush();
        assertEquals(2, h.loads);
    }
    @Test public void reportsOneConnectionFailurePerCycle() {
        Harness h = new Harness(); h.start();
        h.socket.fire(Socket.EVENT_CONNECT_ERROR); h.flush();
        h.socket.fire(Socket.EVENT_CONNECT_ERROR); h.flush();
        assertEquals(2, h.loads);
        h.socket.fire(Socket.EVENT_CONNECT); h.flush();
        h.socket.fire(Socket.EVENT_CONNECT_ERROR); h.flush();
        assertEquals(4, h.loads);
    }
}
