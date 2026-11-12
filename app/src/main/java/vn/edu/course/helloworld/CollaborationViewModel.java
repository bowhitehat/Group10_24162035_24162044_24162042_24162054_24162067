package vn.edu.course.helloworld;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CollaborationViewModel extends ViewModel {
    private static final String GROUPS = "/collaboration/groups";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
    final MutableLiveData<Integer> screen = new MutableLiveData<>(0);
    final MutableLiveData<String> message = new MutableLiveData<>();
    final MutableLiveData<JSONArray> friendsToAdd = new MutableLiveData<>();
    private CollaborationApi api;
    private CollaborationApi.AuthenticatedTransport transport;
    private volatile boolean cleared;
    private long requestedSpaceId;
    boolean signedIn;
    boolean unispaceEnabled;
    String groupsError;
    JSONObject challenge;
    JSONArray groups = new JSONArray();
    JSONObject group;

    void connect(String url, String deviceUid) {
        if (api != null) return;
        try {
            api = new CollaborationApi(url, deviceUid);
            transport = api::authenticated;
        } catch (Exception error) {
            throw new IllegalStateException("Không thể thiết lập kết nối Cộng tác", error);
        }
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
        groupsError = null;
        groups = new JSONArray();
        group = null;
    }

    void loadGroups() {
        if (Boolean.TRUE.equals(busy.getValue())) return;
        groupsError = null;
        run(() -> {
            try {
                boolean integrated = hasUniSpaceIntegration();
                JSONArray result = (JSONArray) transport.send("GET", GROUPS, null);
                return () -> {
                    unispaceEnabled = integrated;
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

    private boolean hasUniSpaceIntegration() throws IOException, JSONException {
        try {
            JSONObject capabilities = (JSONObject) transport.send("GET", GROUPS + "/capabilities", null);
            return capabilities.optBoolean("unispaceEnabled");
        } catch (CollaborationApi.ApiException error) {
            if (error.status == 404 || error.status == 422) return false;
            throw error;
        }
    }

    void requestSpace(long spaceId) {
        if (spaceId > 0) requestedSpaceId = spaceId;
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

    private Runnable groupScreen(long id) throws Exception {
        JSONObject result = (JSONObject) transport.send("GET", GROUPS + "/" + id, null);
        return () -> group = result;
    }

    void backToGroups() {
        if (Boolean.TRUE.equals(busy.getValue())) return;
        group = null;
        redraw();
        loadGroups();
    }

    private void redraw() {
        screen.setValue(screen.getValue() + 1);
    }

    private void run(Work work, boolean authenticated) {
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
                    message.setValue(error.getMessage());
                });
            } catch (java.io.IOException error) {
                publish(() -> message.setValue("Không kết nối được backend Zolo. Hãy kiểm tra máy chủ."));
            } catch (Exception error) {
                publish(() -> message.setValue("Không đọc được dữ liệu từ backend Zolo."));
            }
        });
    }

    private void publish(Runnable update) {
        main.post(() -> {
            if (cleared) return;
            busy.setValue(false);
            update.run();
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
