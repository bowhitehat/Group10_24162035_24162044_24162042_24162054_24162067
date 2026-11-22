package vn.edu.course.helloworld;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class CollaborationViewModel extends ViewModel {
    private static final String GROUPS = "/collaboration/groups";
    private final ExecutorService executor;
    private final Executor main;
    final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
    final MutableLiveData<Integer> screen = new MutableLiveData<>(0);
    final MutableLiveData<String> message = new MutableLiveData<>();
    final MutableLiveData<JSONArray> friendsToAdd = new MutableLiveData<>();
    private CollaborationApi api;
    private CollaborationApi.AuthenticatedTransport transport;
    private volatile boolean cleared;
    private long requestedSpaceId;
    private long messageSpaceId;
    private long requestedMessageId;
    private long pendingRealtimeSpaceId;
    final MutableLiveData<JSONObject> sourceToView = new MutableLiveData<>();
    JSONObject taskSource;
    String taskRequestId;
    boolean signedIn;
    boolean usingSharedSession;
    boolean unispaceEnabled;
    boolean realtimeEnabled;
    String groupsError;
    JSONObject challenge;
    JSONArray groups = new JSONArray();
    JSONObject group;

    public CollaborationViewModel() {
        this(Executors.newSingleThreadExecutor(), new Handler(Looper.getMainLooper())::post);
    }

    CollaborationViewModel(ExecutorService executor, Executor main) {
        this.executor = executor;
        this.main = main;
    }

    void connect(String url, String deviceUid) {
        if (api != null) return;
        try {
            api = new CollaborationApi(url, deviceUid);
            if (transport == null) setAuthenticatedTransport(api::authenticated);
        } catch (Exception error) {
            throw new IllegalStateException("Không thể thiết lập kết nối Cộng tác", error);
        }
    }

    void useSharedSession(CollaborationApi.AuthenticatedTransport sharedTransport) {
        setAuthenticatedTransport((method, path, body) -> {
            try {
                return sharedTransport.send(method, path, body);
            } catch (ZoloApi.ApiException error) {
                throw new CollaborationApi.ApiException(error.status, error.code, error.getMessage(), null);
            }
        });
        usingSharedSession = true;
        if (signedIn) return;
        challenge = null;
        signedIn = true;
        loadGroups();
    }

    void endSharedSession() {
        resetSession();
        redraw();
    }

    void login(String account, String password) {
        run(() -> {
            JSONObject result = api.login(account, password);
            return result.optBoolean("requiresOtp")
                    ? () -> challenge = result : signedInScreen();
        }, false);
    }

    void verifyOtp(String code) {
        String token = challenge.optString("challengeToken");
        run(() -> {
            api.verifyOtp(token, code);
            return signedInScreen();
        }, false);
    }

    private Runnable signedInScreen() {
        return () -> {
            challenge = null;
            signedIn = true;
            loadGroups();
        };
    }

    void cancelOtp() {
        if (Boolean.TRUE.equals(busy.getValue())) return;
        challenge = null;
        redraw();
    }

    void logout() {
        if (usingSharedSession) {
            message.setValue("Đăng xuất tài khoản Zolo trong mục Tài khoản & bảo mật.");
            return;
        }
        run(() -> {
            try {
                api.logout();
                return this::resetSession;
            } catch (Exception error) {
                return () -> {
                    resetSession();
                    message.setValue("Phiên trên thiết bị đã kết thúc. Không thể báo đăng xuất cho máy chủ.");
                };
            }
        }, false);
    }

    private void resetSession() {
        signedIn = false;
        challenge = null;
        unispaceEnabled = false;
        realtimeEnabled = false;
        cancelRealtimeRefresh();
        groupsError = null;
        groups = new JSONArray();
        group = null;
        clearTaskSource();
    }

    void loadGroups() {
        if (Boolean.TRUE.equals(busy.getValue())) return;
        groupsError = null;
        run(() -> {
            try {
                JSONObject capabilities = readCapabilities();
                JSONArray result = (JSONArray) transport.send("GET", GROUPS, null);
                return () -> {
                    unispaceEnabled = capabilities.optBoolean("unispaceEnabled");
                    realtimeEnabled = capabilities.optBoolean("realtimeEnabled");
                    groups = result;
                    group = null;
                    openRequestedSpace();
                };
            } catch (CollaborationApi.ApiException error) {
                if (error.status == 401) throw error;
                return () -> groupsError = error.getMessage();
            } catch (IOException | JSONException error) {
                return () -> groupsError = "Không tải được danh sách nhóm. Hãy kiểm tra kết nối.";
            }
        }, true);
    }

    private JSONObject readCapabilities() throws IOException, JSONException {
        try {
            return (JSONObject) transport.send("GET", GROUPS + "/capabilities", null);
        } catch (CollaborationApi.ApiException error) {
            if (error.status == 404 || error.status == 422) return new JSONObject();
            throw error;
        }
    }

    void requestSpace(long spaceId) {
        if (spaceId > 0) requestedSpaceId = spaceId;
    }

    void requestMessage(long spaceId, long messageId) {
        if (spaceId <= 0 || messageId <= 0) return;
        messageSpaceId = spaceId;
        requestedMessageId = messageId;
    }

    void setAuthenticatedTransport(CollaborationApi.AuthenticatedTransport transport) {
        this.transport = Objects.requireNonNull(transport);
    }

    private void openRequestedSpace() {
        if (requestedSpaceId == 0) return;
        long id = requestedSpaceId;
        requestedSpaceId = 0;
        for (int i = 0; i < groups.length(); i++) {
            JSONObject item = groups.optJSONObject(i);
            if (item.optLong("id") == id) {
                if (item.optBoolean("enabled", true)) openGroup(id);
                return;
            }
        }
        message.setValue("UniSpace không khả dụng cho tài khoản Cộng tác này.");
    }

    void openGroup(long id) {
        run(() -> groupScreen(id), true);
    }

    void refreshRealtimeGroup(long id) {
        if (!signedIn || !realtimeEnabled || group == null || group.optLong("id") != id) return;
        pendingRealtimeSpaceId = id;
        drainRealtimeRefresh();
    }

    void cancelRealtimeRefresh() {
        pendingRealtimeSpaceId = 0;
    }

    private void drainRealtimeRefresh() {
        if (pendingRealtimeSpaceId == 0 || Boolean.TRUE.equals(busy.getValue())) return;
        long id = pendingRealtimeSpaceId;
        cancelRealtimeRefresh();
        if (!signedIn || !realtimeEnabled || group == null || group.optLong("id") != id) return;
        run(() -> {
            try {
                return groupScreen(id);
            } catch (CollaborationApi.ApiException error) {
                if (error.status != 403 && error.status != 404) throw error;
                return () -> {
                    clearTaskSource();
                    group = null;
                    message.setValue(error.getMessage());
                    loadGroups();
                };
            }
        }, true);
    }

    void enableGroup(long id) {
        run(() -> {
            transport.send("POST", GROUPS + "/" + id + "/enable", null);
            return groupScreen(id);
        }, true);
    }

    void createGroup(JSONObject body) {
        run(() -> {
            JSONObject created = (JSONObject) transport.send("POST", GROUPS, body);
            return groupScreen(created.getLong("id"));
        }, true);
    }

    void mutateGroup(String method, String suffix, JSONObject body, boolean leaving) {
        long id = group.optLong("id");
        run(() -> {
            transport.send(method, GROUPS + "/" + id + suffix, body);
            if (!leaving) return groupScreen(id);
            JSONArray result = (JSONArray) transport.send("GET", GROUPS, null);
            return () -> {
                groups = result;
                group = null;
            };
        }, true);
    }

    void pickFriend() {
        run(() -> {
            JSONArray friends = (JSONArray) transport.send("GET", "/friends", null);
            return () -> friendsToAdd.setValue(friends);
        }, true);
    }

    void submitGroupForm(String method, String suffix, JSONObject body, Runnable onSaved, Consumer<String> onError) {
        if (group == null) {
            onError.accept("Hãy mở lại nhóm rồi thử lưu.");
            return;
        }
        long id = group.optLong("id");
        run(() -> {
            transport.send(method, GROUPS + "/" + id + suffix, body);
            return () -> {
                if ("/tasks/from-message".equals(suffix)) clearTaskSource();
                onSaved.run();
                openGroup(id);
            };
        }, true, onError);
    }

    private Runnable groupScreen(long id) throws Exception {
        JSONObject result = (JSONObject) transport.send("GET", GROUPS + "/" + id, null);
        return () -> {
            group = result;
            if (id == messageSpaceId && requestedMessageId > 0) {
                long messageId = requestedMessageId;
                requestedMessageId = 0;
                if (result.optBoolean("canCreateTask")) loadTaskSource(id, messageId);
                else message.setValue("Chỉ Owner hoặc Admin được tạo công việc từ tin nhắn.");
            }
        };
    }

    private JSONObject sourceMessage(long spaceId, long messageId) throws IOException, JSONException {
        return (JSONObject) transport.send("GET", GROUPS + "/" + spaceId + "/source-messages/" + messageId, null);
    }

    private void loadTaskSource(long spaceId, long messageId) {
        run(() -> {
            JSONObject source = sourceMessage(spaceId, messageId);
            return () -> {
                taskSource = source;
                taskRequestId = UUID.randomUUID().toString();
            };
        }, true);
    }

    void viewSourceMessage(long messageId) {
        long spaceId = group.optLong("id");
        run(() -> {
            JSONObject source = sourceMessage(spaceId, messageId);
            return () -> sourceToView.setValue(source);
        }, true);
    }

    void clearTaskSource() {
        taskSource = null;
        taskRequestId = null;
    }

    void backToGroups() {
        if (Boolean.TRUE.equals(busy.getValue())) return;
        clearTaskSource();
        group = null;
        redraw();
        loadGroups();
    }

    private void redraw() {
        screen.setValue(screen.getValue() + 1);
    }

    private void run(Work work, boolean authenticated) {
        run(work, authenticated, null);
    }

    private void run(Work work, boolean authenticated, Consumer<String> onFormError) {
        if (Boolean.TRUE.equals(busy.getValue())) return;
        busy.setValue(true);
        executor.execute(() -> {
            try {
                Runnable update = work.execute();
                publish(() -> {
                    update.run();
                    redraw();
                });
            } catch (CollaborationApi.ApiException error) {
                publish(() -> {
                    if (authenticated && error.status == 401) {
                        resetSession();
                        redraw();
                    }
                    String text = onFormError != null && error.validationMessage != null
                            ? error.validationMessage : error.getMessage();
                    reportFailure(onFormError, text);
                });
            } catch (java.io.IOException error) {
                publish(() -> reportFailure(onFormError, "Không kết nối được backend Zolo. Hãy kiểm tra máy chủ."));
            } catch (Exception error) {
                publish(() -> reportFailure(onFormError, "Không đọc được dữ liệu từ backend Zolo."));
            }
        });
    }

    private void reportFailure(Consumer<String> onFormError, String text) {
        if (onFormError == null) message.setValue(text);
        else onFormError.accept(text);
    }

    private void publish(Runnable update) {
        main.execute(() -> {
            if (cleared) return;
            busy.setValue(false);
            update.run();
            drainRealtimeRefresh();
        });
    }

    @Override
    protected void onCleared() {
        cleared = true;
        executor.shutdownNow();
    }

    private interface Work {
        Runnable execute() throws Exception;
    }
}
