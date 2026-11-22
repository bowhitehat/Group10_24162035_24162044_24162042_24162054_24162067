package vn.edu.course.helloworld;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CollaborationViewModelTest {
    private CollaborationViewModel model;

    @Before
    public void setUp() throws Exception {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override public void executeOnDiskIO(Runnable runnable) { runnable.run(); }
            @Override public void postToMainThread(Runnable runnable) { runnable.run(); }
            @Override public boolean isMainThread() { return true; }
        });
        model = new CollaborationViewModel(new InlineExecutor(), Runnable::run);
        model.signedIn = true;
        model.group = new JSONObject().put("id", 42);
    }

    @After
    public void tearDown() {
        model.onCleared();
        ArchTaskExecutor.getInstance().setDelegate(null);
    }

    @Test
    public void submitAndReloadUseInjectedTransport() throws Exception {
        List<String> requests = new ArrayList<>();
        JSONObject body = new JSONObject().put("title", "Báo cáo");
        model.setAuthenticatedTransport((method, path, payload) -> {
            requests.add(method + " " + path);
            if ("POST".equals(method)) assertEquals(body, payload);
            return new JSONObject().put("id", 42).put("name", "UniSpace");
        });
        model.submitGroupForm("POST", "/tasks/from-message", body, () -> requests.add("saved"),
                error -> { throw new AssertionError(error); });
        assertEquals(List.of("POST /collaboration/groups/42/tasks/from-message", "saved",
                "GET /collaboration/groups/42"), requests);
        assertEquals("UniSpace", model.group.getString("name"));
    }

    @Test
    public void sharedZoloSessionSkipsCollaborationLoginAndLoadsCapabilities() throws Exception {
        model.signedIn = false;
        model.group = null;
        List<String> requests = new ArrayList<>();
        model.useSharedSession((method, path, payload) -> {
            requests.add(method + " " + path);
            if (path.endsWith("/capabilities")) {
                return new JSONObject().put("unispaceEnabled", true)
                        .put("realtimeEnabled", true);
            }
            return new JSONArray().put(new JSONObject().put("id", 42));
        });
        assertTrue(model.signedIn);
        assertTrue(model.usingSharedSession);
        assertTrue(model.unispaceEnabled);
        assertTrue(model.realtimeEnabled);
        assertEquals(List.of("GET /collaboration/groups/capabilities",
                "GET /collaboration/groups"), requests);
    }

    @Test
    public void unauthorizedSaveClearsUiSessionAndReportsError() throws Exception {
        AtomicReference<String> error = new AtomicReference<>();
        model.setAuthenticatedTransport((method, path, payload) -> {
            throw new CollaborationApi.ApiException(401, "Phiên đã hết hạn", null);
        });
        model.submitGroupForm("POST", "/tasks", new JSONObject(),
                () -> { throw new AssertionError("Unexpected success"); }, error::set);
        assertFalse(model.signedIn);
        assertNull(model.group);
        assertEquals("Phiên đã hết hạn", error.get());
    }

    @Test
    public void realtimeRefreshUsesTransportAndCollapsesEventsWhileBusy() throws Exception {
        model.realtimeEnabled = true;
        List<String> requests = new ArrayList<>();
        model.setAuthenticatedTransport((method, path, payload) -> {
            requests.add(method + " " + path);
            if ("PUT".equals(method)) {
                model.refreshRealtimeGroup(42);
                model.refreshRealtimeGroup(42);
                model.refreshRealtimeGroup(99);
                return new JSONObject();
            }
            return new JSONObject().put("id", 42).put("name", "Đã đồng bộ");
        });
        model.mutateGroup("PUT", "/tasks/1/status", new JSONObject(), false);
        assertEquals(List.of("PUT /collaboration/groups/42/tasks/1/status",
                "GET /collaboration/groups/42", "GET /collaboration/groups/42"), requests);
        assertEquals("Đã đồng bộ", model.group.optString("name"));
    }

    @Test
    public void realtimeRefreshDropsGroupWhenRestAccessIsRevoked() {
        model.realtimeEnabled = true;
        model.setAuthenticatedTransport((method, path, payload) -> {
            if (path.endsWith("/42")) throw new CollaborationApi.ApiException(404, "Không tìm thấy nhóm", null);
            if (path.endsWith("/capabilities")) return new JSONObject().put("realtimeEnabled", true);
            return new JSONArray();
        });
        model.refreshRealtimeGroup(42);
        assertNull(model.group);
        assertEquals("Không tìm thấy nhóm", model.message.getValue());
    }

    @Test
    public void sharedRefreshFailureClearsCollaborationState() {
        model.signedIn = false;
        model.useSharedSession((method, path, body) -> {
            throw new ZoloApi.ApiException(401, "INVALID_REFRESH_TOKEN", "Đăng nhập lại Zolo");
        });
        assertFalse(model.signedIn);
        assertTrue(model.usingSharedSession);
        assertNull(model.group);
        assertEquals("Đăng nhập lại Zolo", model.message.getValue());
    }

    @Test
    public void requestedMessageLoadsThroughSharedSessionOnFirstOpen() throws Exception {
        model.signedIn = false;
        model.group = null;
        model.requestSpace(42);
        model.requestMessage(42, 9);
        List<String> paths = new ArrayList<>();
        model.useSharedSession((method, path, body) -> {
            paths.add(path);
            if (path.endsWith("/capabilities")) return new JSONObject().put("unispaceEnabled", true);
            if (path.equals("/collaboration/groups")) return new JSONArray().put(new JSONObject().put("id", 42));
            if (path.endsWith("/source-messages/9")) return new JSONObject().put("id", 9).put("content", "Báo cáo");
            return new JSONObject().put("id", 42).put("canCreateTask", true);
        });
        assertEquals(9, model.taskSource.getLong("id"));
        assertEquals(List.of("/collaboration/groups/capabilities", "/collaboration/groups",
                "/collaboration/groups/42", "/collaboration/groups/42/source-messages/9"), paths);
        model.endSharedSession();
        assertFalse(model.signedIn);
        assertNull(model.taskSource);
        assertNull(model.group);
    }

    private static final class InlineExecutor extends AbstractExecutorService {
        private boolean shutdown;

        @Override public void shutdown() { shutdown = true; }
        @Override public List<Runnable> shutdownNow() {
            shutdown();
            return List.of();
        }
        @Override public boolean isShutdown() { return shutdown; }
        @Override public boolean isTerminated() { return shutdown; }
        @Override public boolean awaitTermination(long timeout, TimeUnit unit) { return shutdown; }
        @Override public void execute(Runnable command) { command.run(); }
    }
}
