package vn.edu.course.helloworld;

import android.content.Context;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import okhttp3.OkHttpClient;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.POST;
import retrofit2.http.Path;
import retrofit2.http.Query;

final class ZoloApi {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile ZoloApi instance;

    private final Service service;
    private final SecureSessionStore sessionStore;
    private final String deviceUid;
    private volatile SecureSessionStore.Credentials credentials;

    static ZoloApi get(Context context) {
        if (instance == null) {
            synchronized (ZoloApi.class) {
                if (instance == null) instance = new ZoloApi(context.getApplicationContext());
            }
        }
        return instance;
    }

    private ZoloApi(Context context) {
        sessionStore = new SecureSessionStore(context);
        credentials = sessionStore.load();
        deviceUid = DeviceIds.get(context);
        String baseUrl = context.getString(R.string.zolo_api_url);
        if (!baseUrl.endsWith("/")) baseUrl += "/";

        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    SecureSessionStore.Credentials current = credentials;
                    okhttp3.Request.Builder request = chain.request().newBuilder();
                    if (current != null) {
                        request.header("Authorization", "Bearer " + current.accessToken);
                    }
                    return chain.proceed(request.build());
                })
                .build();
        service = new Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
                .create(Service.class);
    }

    boolean hasSession() {
        return credentials != null;
    }

    LoginData login(String account, String password) throws IOException {
        LoginData result = execute(service.login(new LoginRequest(account, password, device())));
        if (!result.requiresOtp && result.accessToken != null) saveSession(result);
        return result;
    }

    SessionData verifyLogin(String challengeToken, String code) throws IOException {
        SessionData result = execute(service.verifyLogin(
                new VerifyLoginRequest(challengeToken, code, device())));
        saveSession(result);
        return result;
    }

    List<UserDto> friends() throws IOException {
        List<UserDto> data = executeAuthenticated(service::friends);
        return data == null ? Collections.emptyList() : data;
    }

    List<FriendRequestDto> incomingRequests() throws IOException {
        List<FriendRequestDto> data = executeAuthenticated(service::incomingRequests);
        return data == null ? Collections.emptyList() : data;
    }

    List<UserDto> searchUsers(String query) throws IOException {
        List<UserDto> data = executeAuthenticated(() -> service.searchUsers(query, 20));
        return data == null ? Collections.emptyList() : data;
    }

    void sendFriendRequest(long targetUserId, String source) throws IOException {
        executeAuthenticated(() -> service.sendFriendRequest(
                new SendFriendRequest(targetUserId, source,
                        "Xin chào, mình muốn kết bạn với bạn trên Zolo!")));
    }

    void acceptFriendRequest(long requestId) throws IOException {
        executeAuthenticated(() -> service.acceptRequest(requestId));
    }

    void declineFriendRequest(long requestId) throws IOException {
        executeAuthenticated(() -> service.declineRequest(requestId));
    }

    void logout() throws IOException {
        SecureSessionStore.Credentials current = credentials;
        try {
            if (current != null) {
                execute(service.logout(new LogoutRequest(current.refreshToken)));
            }
        } finally {
            clearSession();
        }
    }

    void clearSession() {
        credentials = null;
        sessionStore.clear();
    }

    private Device device() {
        return new Device(deviceUid, "Zolo Android", "ANDROID", "1.0");
    }

    private synchronized boolean refreshSession() throws IOException {
        SecureSessionStore.Credentials current = credentials;
        if (current == null) return false;
        try {
            SessionData refreshed = execute(service.refresh(
                    new RefreshRequest(current.refreshToken)));
            saveSession(refreshed);
            return true;
        } catch (ApiException error) {
            if (error.status == 401) clearSession();
            throw error;
        }
    }

    private <T> T executeAuthenticated(Supplier<Call<Envelope<T>>> factory) throws IOException {
        Response<Envelope<T>> response = factory.get().execute();
        if (response.code() == 401 && refreshSession()) {
            response = factory.get().execute();
        }
        if (response.code() == 401) clearSession();
        return unwrap(response);
    }

    private <T> T execute(Call<Envelope<T>> call) throws IOException {
        return unwrap(call.execute());
    }

    private <T> T unwrap(Response<Envelope<T>> response) throws IOException {
        Envelope<T> envelope = response.body();
        if (response.isSuccessful() && envelope != null && envelope.success) {
            return envelope.data;
        }
        String code = "HTTP_" + response.code();
        String message = "Backend trả về lỗi " + response.code();
        if (envelope != null && envelope.error != null) {
            code = envelope.error.code;
            message = envelope.error.message;
        } else if (response.errorBody() != null) {
            try {
                Envelope<?> error = new Gson().fromJson(response.errorBody().string(), Envelope.class);
                if (error != null && error.error != null) {
                    code = error.error.code;
                    message = error.error.message;
                }
            } catch (Exception ignored) {
                // Keep the HTTP fallback message for non-JSON proxy responses.
            }
        }
        throw new ApiException(response.code(), code, message);
    }

    private void saveSession(LoginData data) {
        saveCredentials(data.accessToken, data.refreshToken);
    }

    private void saveSession(SessionData data) {
        saveCredentials(data.accessToken, data.refreshToken);
    }

    private void saveCredentials(String accessToken, String refreshToken) {
        if (accessToken == null || refreshToken == null) {
            throw new IllegalStateException("Backend không trả về phiên đăng nhập");
        }
        sessionStore.save(accessToken, refreshToken);
        credentials = new SecureSessionStore.Credentials(accessToken, refreshToken);
    }

    static boolean isOnline(@Nullable String lastSeenAt) {
        if (lastSeenAt == null || lastSeenAt.isEmpty()) return false;
        try {
            return Math.abs(Duration.between(Instant.parse(lastSeenAt), Instant.now()).toMinutes()) < 5;
        } catch (Exception ignored) {
            return false;
        }
    }

    interface Service {
        @POST("auth/login")
        Call<Envelope<LoginData>> login(@Body LoginRequest request);

        @POST("auth/login/verify-otp")
        Call<Envelope<SessionData>> verifyLogin(@Body VerifyLoginRequest request);

        @POST("auth/refresh")
        Call<Envelope<SessionData>> refresh(@Body RefreshRequest request);

        @POST("auth/logout")
        Call<Envelope<JsonElement>> logout(@Body LogoutRequest request);

        @GET("friends")
        Call<Envelope<List<UserDto>>> friends();

        @GET("friends/requests/incoming")
        Call<Envelope<List<FriendRequestDto>>> incomingRequests();

        @GET("users/search")
        Call<Envelope<List<UserDto>>> searchUsers(@Query("q") String query,
                                                  @Query("limit") int limit);

        @POST("friends/requests")
        Call<Envelope<JsonElement>> sendFriendRequest(@Body SendFriendRequest request);

        @POST("friends/requests/{id}/accept")
        Call<Envelope<JsonElement>> acceptRequest(@Path("id") long requestId);

        @POST("friends/requests/{id}/decline")
        Call<Envelope<JsonElement>> declineRequest(@Path("id") long requestId);
    }

    static final class Envelope<T> {
        boolean success;
        T data;
        ApiError error;
    }

    static final class ApiError {
        String code;
        String message;
    }

    static final class ApiException extends IOException {
        final int status;
        final String code;

        ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    static final class Device {
        final String deviceUid;
        final String deviceName;
        final String platform;
        final String appVersion;

        Device(String deviceUid, String deviceName, String platform, String appVersion) {
            this.deviceUid = deviceUid;
            this.deviceName = deviceName;
            this.platform = platform;
            this.appVersion = appVersion;
        }
    }

    static final class LoginRequest {
        final String account;
        final String password;
        final Device device;

        LoginRequest(String account, String password, Device device) {
            this.account = account;
            this.password = password;
            this.device = device;
        }
    }

    static final class VerifyLoginRequest {
        final String challengeToken;
        final String code;
        final Device device;

        VerifyLoginRequest(String challengeToken, String code, Device device) {
            this.challengeToken = challengeToken;
            this.code = code;
            this.device = device;
        }
    }

    static final class RefreshRequest {
        final String refreshToken;

        RefreshRequest(String refreshToken) {
            this.refreshToken = refreshToken;
        }
    }

    static final class LogoutRequest {
        final String refreshToken;

        LogoutRequest(String refreshToken) {
            this.refreshToken = refreshToken;
        }
    }

    static final class SendFriendRequest {
        final long targetUserId;
        final String source;
        final String message;

        SendFriendRequest(long targetUserId, String source, String message) {
            this.targetUserId = targetUserId;
            this.source = source;
            this.message = message;
        }
    }

    static class SessionData {
        String accessToken;
        String refreshToken;
        UserDto user;
    }

    static final class LoginData extends SessionData {
        boolean requiresOtp;
        String challengeToken;
        String maskedDestination;
        String devOtp;
    }

    static final class UserDto {
        long id;
        String username;
        String displayName;
        String avatarUrl;
        String bio;
        String lastSeenAt;
        String friendsSince;
    }

    static final class FriendRequestDto {
        long id;
        String source;
        String message;
        String createdAt;
        UserDto requester;
    }

    private static final class DeviceIds {
        private static final String PREFERENCES = "zolo_installation";
        private static final String KEY_DEVICE_ID = "device_id";

        static String get(Context context) {
            android.content.SharedPreferences preferences = context.getSharedPreferences(
                    PREFERENCES, Context.MODE_PRIVATE);
            String current = preferences.getString(KEY_DEVICE_ID, null);
            if (current != null) return current;
            current = java.util.UUID.randomUUID().toString();
            preferences.edit().putString(KEY_DEVICE_ID, current).apply();
            return current;
        }
    }
}
