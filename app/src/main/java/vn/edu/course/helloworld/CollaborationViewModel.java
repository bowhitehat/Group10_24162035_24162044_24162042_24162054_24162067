package vn.edu.course.helloworld;

import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class CollaborationViewModel extends ViewModel {
    private static final String GROUPS = "/collaboration/groups";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    final MutableLiveData<Boolean> busy = new MutableLiveData<>(false);
    final MutableLiveData<Integer> screen = new MutableLiveData<>(0);
    final MutableLiveData<String> message = new MutableLiveData<>();
    final MutableLiveData<JSONArray> friendsToAdd = new MutableLiveData<>();
    private CollaborationApi api;
    private volatile boolean cleared;
    boolean signedIn;
    JSONObject challenge;
    JSONArray groups = new JSONArray();
    JSONObject group;

    void connect(String url, String deviceUid) {
        if (api != null) return;
        try {
            api = new CollaborationApi(url, deviceUid);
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
        groups = new JSONArray();
        group = null;
    }

    void loadGroups() {
        run(() -> {
            JSONArray result = (JSONArray) api.authenticated("GET", GROUPS, null);
            return () -> {
                groups = result;
                group = null;
            };
        }, true);
    }

    void openGroup(long id) {
        run(() -> groupScreen(id), true);
    }

    void createGroup(JSONObject body) {
        run(() -> {
            JSONObject created = (JSONObject) api.authenticated("POST", GROUPS, body);
            return groupScreen(created.getLong("id"));
        }, true);
    }

    void mutateGroup(String method, String suffix, JSONObject body, boolean leaving) {
        long id = group.optLong("id");
        run(() -> {
            api.authenticated(method, GROUPS + "/" + id + suffix, body);
            if (!leaving) return groupScreen(id);
            JSONArray result = (JSONArray) api.authenticated("GET", GROUPS, null);
            return () -> {
                groups = result;
                group = null;
            };
        }, true);
    }

    void pickFriend() {
        run(() -> {
            JSONArray friends = (JSONArray) api.authenticated("GET", "/friends", null);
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
            api.authenticated(method, GROUPS + "/" + id + suffix, body);
            return () -> {
                onSaved.run();
                openGroup(id);
            };
        }, true, onError);
    }

    private Runnable groupScreen(long id) throws Exception {
        JSONObject result = (JSONObject) api.authenticated("GET", GROUPS + "/" + id, null);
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
