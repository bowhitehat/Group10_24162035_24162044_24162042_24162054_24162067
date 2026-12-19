package vn.edu.course.helloworld;

import android.content.Context;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;
import retrofit2.http.Body;
import retrofit2.http.DELETE;
import retrofit2.http.GET;
import retrofit2.http.PATCH;
import retrofit2.http.POST;
import retrofit2.http.Path;
import retrofit2.http.Query;

final class ZoloApi {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final okhttp3.MediaType JSON =
            okhttp3.MediaType.get("application/json; charset=utf-8");
    private static volatile ZoloApi instance;

    private final Service service;
    private final OkHttpClient client;
    private final String baseUrl;
    private final SecureSessionStore sessionStore;
    private final Context appContext;
    private final String deviceUid;
    private volatile SecureSessionStore.Credentials credentials;
    private long sessionEpoch;
    private final ThreadLocal<String> requestToken = new ThreadLocal<>();

    static ZoloApi get(Context context) {
        if (instance == null) {
            synchronized (ZoloApi.class) {
                if (instance == null) instance = new ZoloApi(context.getApplicationContext());
            }
        }
        return instance;
    }

    private ZoloApi(Context context) {
        appContext = context;
        sessionStore = new SecureSessionStore(context);
        credentials = sessionStore.load();
        deviceUid = DeviceIds.get(context);
        String configuredUrl = UiUtils.apiUrl(context);
        baseUrl = configuredUrl.endsWith("/") ? configuredUrl : configuredUrl + "/";

        client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    SecureSessionStore.Credentials current = credentials;
                    okhttp3.Request.Builder request = chain.request().newBuilder();
                    String captured = requestToken.get();
                    if (chain.request().header("Authorization") == null && (captured != null || current != null)) {
                        request.header("Authorization", "Bearer " + (captured != null ? captured : current.accessToken));
                    }
                    return chain.proceed(request.build());
                })
                .build();
        service = new Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create(
                        new GsonBuilder().serializeNulls().create()))
                .build()
                .create(Service.class);
    }

    boolean hasSession() {
        return credentials != null;
    }

    String getAccessToken() {
        SecureSessionStore.Credentials c = credentials;
        return c != null ? c.accessToken : null;
    }

    /** A monotonically changing identity for work that must not cross account/session changes. */
    synchronized long sessionGeneration() { return sessionEpoch; }

    /**
     * Captures one exact account/session for background work.  Callers must use
     * this object for the request itself rather than looking up the mutable
     * current token later, otherwise an outbox request can cross an account
     * switch between its precondition check and the HTTP interceptor.
     */
    synchronized Session sessionFor(long accountId, long generation) {
        if (credentials == null || sessionEpoch != generation
                || ChatCacheRepository.accountIdFromToken(credentials.accessToken) != accountId) {
            return null;
        }
        return new Session(credentials, generation, accountId);
    }

    synchronized boolean isSessionCurrent(Session session) {
        return session != null && credentials == session.credentials
                && sessionEpoch == session.generation
                && ChatCacheRepository.accountIdFromToken(credentials.accessToken) == session.accountId;
    }

    @Nullable Session refreshImageSession(Session sent) throws IOException {
        if (sent == null || !refreshSession(sent.credentials, sent.generation)) return null;
        return sessionFor(sent.accountId, sent.generation);
    }

    static final class Session {
        final SecureSessionStore.Credentials credentials;
        final long generation;
        final long accountId;

        Session(SecureSessionStore.Credentials credentials, long generation, long accountId) {
            this.credentials = credentials;
            this.generation = generation;
            this.accountId = accountId;
        }

        String accessToken() { return credentials.accessToken; }
    }

    List<SecureSessionStore.Account> savedAccounts() {
        return sessionStore.accounts();
    }

    synchronized boolean switchAccount(String id) {
        SecureSessionStore.Credentials selected = sessionStore.activate(id);
        if (selected == null) return false;
        ChatBubbleManager.dismissAll(appContext);
        ZoloFirebaseMessagingService.dismissAll(appContext);
        sessionEpoch++;
        credentials = selected;
        SharedSocketManager.reset();
        return true;
    }

    /**
     * Generic authenticated transport shared by TV2, TV3 and TV4. It uses the
     * encrypted Zolo session and retries once after refreshing an expired token.
     */
    Object authenticated(String method, String path, @Nullable JSONObject body)
            throws IOException, JSONException {
        if (credentials == null) {
            throw new CollaborationApi.ApiException(401,
                    "Phiên Zolo đã hết hạn. Hãy đăng nhập lại.", null);
        }
        SecureSessionStore.Credentials sent;
        long epoch;
        synchronized (this) {
            sent = credentials;
            epoch = sessionEpoch;
        }
        requireGeneration(epoch);
        if (sent == null) throw new IOException("No active session");
        SharedResponse response = executeShared(method, path, body, sent.accessToken);
        if (response.status == 401 && refreshSession(sent, epoch)) {
            synchronized (this) { requireGeneration(epoch); sent = credentials; }
            response = executeShared(method, path, body, sent.accessToken);
        }
        requireGeneration(epoch);
        if (response.status == 401) clearSessionIfCurrent(sent);
        if (response.status < 200 || response.status >= 300 || !response.success) {
            throw new CollaborationApi.ApiException(response.status, response.code,
                    response.message, response.validationMessage);
        }
        return response.data;
    }

    /** Executes with the token captured for an outbox session, never the live session. */
    Object authenticated(Session session, String method, String path, @Nullable JSONObject body)
            throws IOException, JSONException {
        if (!isSessionCurrent(session)) {
            throw new IOException("Phiên đăng nhập đã thay đổi");
        }
        SharedResponse response = executeShared(method, path, body, session.accessToken());
        if (response.status == 401) {
            Session refreshed = refreshSession(session);
            if (refreshed == null) {
                throw new IOException("Phiên đăng nhập đã thay đổi");
            }
            response = executeShared(method, path, body, refreshed.accessToken());
            if (response.status == 401) clearSessionIfCurrent(refreshed.credentials);
        }
        if (response.status < 200 || response.status >= 300 || !response.success) {
            throw new CollaborationApi.ApiException(response.status, response.code,
                    response.message, response.validationMessage);
        }
        return response.data;
    }

    /** Refreshes only the exact account/generation which received a 401. */
    @Nullable synchronized Session refreshSession(Session session) throws IOException {
        if (!isSessionCurrent(session) || !refreshSession(session.credentials, session.generation)) {
            return null;
        }
        return sessionFor(session.accountId, session.generation);
    }

    private SharedResponse executeShared(String method, String path, @Nullable JSONObject body,
                                         @Nullable String accessToken)
            throws IOException, JSONException {
        String cleanPath = path.startsWith("/") ? path.substring(1) : path;
        RequestBody payload = body == null ? null : RequestBody.create(body.toString(), JSON);
        if (payload == null && ("POST".equals(method) || "PUT".equals(method)
                || "PATCH".equals(method))) {
            payload = RequestBody.create("{}", JSON);
        }
        okhttp3.Request.Builder requestBuilder = new okhttp3.Request.Builder()
                .url(baseUrl + cleanPath)
                .method(method, payload)
                .header("Accept", "application/json");
        if (accessToken != null) requestBuilder.header("Authorization", "Bearer " + accessToken);
        okhttp3.Request request = requestBuilder.build();
        try (okhttp3.Response response = client.newCall(request).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            JSONObject envelope = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            JSONObject error = envelope.optJSONObject("error");
            String message = error == null
                    ? "Backend trả về lỗi " + response.code()
                    : error.optString("message", "Backend trả về lỗi " + response.code());
            String errorCode = error == null
                    ? "HTTP_" + response.code()
                    : error.optString("code", "HTTP_" + response.code());
            String validation = null;
            if (error != null && "VALIDATION_ERROR".equals(error.optString("code"))) {
                JSONArray details = error.optJSONArray("details");
                JSONObject first = details == null ? null : details.optJSONObject(0);
                if (first != null) validation = first.optString("message", message);
            }
            Object data = envelope.has("data") ? envelope.get("data") : JSONObject.NULL;
            return new SharedResponse(response.code(), envelope.optBoolean("success"),
                    data, errorCode, message, validation);
        }
    }

    OtpResult requestRegistrationOtp(String account) throws IOException {
        return execute(service.requestRegistrationOtp(new RegistrationOtpRequest(
                account, channelFor(account))));
    }

    VerificationResult verifyRegistrationOtp(String account, String code) throws IOException {
        return execute(service.verifyRegistrationOtp(new RegistrationOtpVerification(
                account, channelFor(account), code)));
    }

    SessionData register(String verificationToken, String username,
                         String displayName, String password) throws IOException {
        SessionData result = execute(service.register(new RegistrationRequest(
                verificationToken, username, displayName, password, device())));
        saveSession(result);
        return result;
    }

    OtpResult requestPasswordReset(String account) throws IOException {
        return execute(service.requestPasswordReset(new PasswordResetRequest(account)));
    }

    void resetPassword(String account, String code, String newPassword) throws IOException {
        execute(service.resetPassword(new PasswordResetConfirm(account, code, newPassword)));
    }

    LoginData login(String account, String password) throws IOException {
        LoginData result = execute(service.login(new LoginRequest(account, password, device())));
        if (!result.requiresOtp && result.accessToken != null) saveSession(result);
        return result;
    }

    private static String channelFor(String account) {
        return account != null && account.contains("@") ? "EMAIL" : "SMS";
    }

    SessionData verifyLogin(String challengeToken, String code) throws IOException {
        SessionData result = execute(service.verifyLogin(
                new VerifyLoginRequest(challengeToken, code, device())));
        saveSession(result);
        return result;
    }

    OtpResult resendLoginOtp(String challengeToken) throws IOException {
        return execute(service.resendLoginOtp(new ResendLoginOtpRequest(challengeToken)));
    }

    List<UserDto> friends() throws IOException {
        List<UserDto> data = executeAuthenticated(service::friends);
        return data == null ? Collections.emptyList() : data;
    }

    UserDto me() throws IOException {
        UserDto user = executeAuthenticated(service::me);
        sessionStore.updateProfile(user);
        return user;
    }

    UserDto profile(long userId) throws IOException {
        return executeAuthenticated(() -> service.profile(userId));
    }

    UserDto updateProfile(ProfileUpdate update) throws IOException {
        return executeAuthenticated(() -> service.updateProfile(update));
    }

    UserDto updateStatus(StatusUpdate update) throws IOException {
        return executeAuthenticated(() -> service.updateStatus(update));
    }

    UserDto uploadProfileImage(String kind, String dataUrl) throws IOException {
        return executeAuthenticated(() -> service.uploadProfileImage(
                new ProfileImageUpload(kind, dataUrl)));
    }

    PrivacyDto privacy() throws IOException {
        return executeAuthenticated(service::privacy);
    }

    PrivacyDto updatePrivacy(PrivacyUpdate update) throws IOException {
        return executeAuthenticated(() -> service.updatePrivacy(update));
    }

    PrivacyDto updateTwoFactor(boolean enabled, @Nullable String currentPassword) throws IOException {
        return executeAuthenticated(() -> service.updateTwoFactor(
                new TwoFactorUpdate(enabled, currentPassword)));
    }

    List<FriendRequestDto> incomingRequests() throws IOException {
        List<FriendRequestDto> data = executeAuthenticated(service::incomingRequests);
        return data == null ? Collections.emptyList() : data;
    }

    List<FriendRequestDto> outgoingRequests() throws IOException {
        List<FriendRequestDto> data = executeAuthenticated(service::outgoingRequests);
        return data == null ? Collections.emptyList() : data;
    }

    List<UserDto> searchUsers(String query) throws IOException {
        return searchUsers(query, "USERNAME");
    }

    List<UserDto> searchUsers(String query, String source) throws IOException {
        List<UserDto> data = executeAuthenticated(() -> service.searchUsers(query, 20, source));
        return data == null ? Collections.emptyList() : data;
    }

    List<BlockedUserDto> blockedUsers() throws IOException {
        List<BlockedUserDto> data = executeAuthenticated(service::blockedUsers);
        return data == null ? Collections.emptyList() : data;
    }

    void blockUser(long userId, @Nullable String reason) throws IOException {
        executeAuthenticated(() -> service.blockUser(userId, new BlockUserRequest(reason)));
    }

    void unblockUser(long userId) throws IOException {
        executeAuthenticated(() -> service.unblockUser(userId));
    }

    MutualFriendsDto mutualFriends(long userId) throws IOException {
        return executeAuthenticated(() -> service.mutualFriends(userId));
    }

    List<UserDto> friendSuggestions() throws IOException {
        List<UserDto> data = executeAuthenticated(() -> service.friendSuggestions(10));
        return data == null ? Collections.emptyList() : data;
    }

    List<DeviceDto> devices() throws IOException {
        List<DeviceDto> data = executeAuthenticated(service::devices);
        return data == null ? Collections.emptyList() : data;
    }

    void revokeDevice(long deviceId) throws IOException {
        executeAuthenticated(() -> service.revokeDevice(deviceId));
    }

    void revokeOtherDevices() throws IOException {
        executeAuthenticated(service::revokeOtherDevices);
    }

    void updatePushToken(String token) throws IOException {
        executeAuthenticated(() -> service.updatePushToken(new PushTokenUpdate(token)));
    }

    void changePassword(String currentPassword, String newPassword) throws IOException {
        executeAuthenticated(() -> service.changePassword(
                new ChangePasswordRequest(currentPassword, newPassword)));
    }

    OtpResult requestPhoneChange(String phone, String currentPassword) throws IOException {
        return executeAuthenticated(() -> service.requestPhoneChange(
                new PhoneChangeRequest(phone, currentPassword)));
    }

    void confirmPhoneChange(String phone, String currentPassword, String code) throws IOException {
        executeAuthenticated(() -> service.confirmPhoneChange(
                new PhoneChangeConfirm(phone, currentPassword, code)));
    }

    ProfileLinkDto profileLink() throws IOException {
        return executeAuthenticated(service::profileLink);
    }

    ProfileLinkDto rotateProfileLink() throws IOException {
        return executeAuthenticated(service::rotateProfileLink);
    }

    UserDto resolveProfileLink(String token) throws IOException {
        return executeAuthenticated(() -> service.resolveProfileLink(token));
    }

    List<NotificationDto> notifications() throws IOException {
        List<NotificationDto> data = executeAuthenticated(() -> service.notifications(50));
        return data == null ? Collections.emptyList() : data;
    }

    void markNotificationsRead() throws IOException {
        executeAuthenticated(service::markNotificationsRead);
    }

    void reportUser(long userId, String category, @Nullable String details) throws IOException {
        executeAuthenticated(() -> service.reportUser(new ReportUserRequest(
                userId, category, details)));
    }

    FriendRequestDto sendFriendRequest(long targetUserId, String source, @Nullable String message)
            throws IOException {
        FriendRequestCreated created = executeAuthenticated(() -> service.sendFriendRequest(
                new SendFriendRequest(targetUserId, source, message)));
        FriendRequestDto request = new FriendRequestDto();
        if (created != null) {
            request.id = created.id;
            request.createdAt = created.createdAt;
        }
        request.source = source;
        request.message = message;
        return request;
    }

    void acceptFriendRequest(long requestId) throws IOException {
        executeAuthenticated(() -> service.acceptRequest(requestId));
    }

    void declineFriendRequest(long requestId) throws IOException {
        executeAuthenticated(() -> service.declineRequest(requestId));
    }

    void cancelFriendRequest(long requestId) throws IOException {
        executeAuthenticated(() -> service.cancelRequest(requestId));
    }

    FriendPreferenceDto updateFriendPreferences(long friendId,
                                                 FriendPreferencesUpdate update)
            throws IOException {
        return executeAuthenticated(() -> service.updateFriendPreferences(friendId, update));
    }

    synchronized void logout() throws IOException {
        SecureSessionStore.Credentials current = credentials;
        try {
            if (current != null) {
                execute(service.logout(new LogoutRequest(current.refreshToken)));
            }
        } finally {
            clearSession();
        }
    }

    synchronized void clearSession() {
        ChatBubbleManager.dismissAll(appContext);
        ZoloFirebaseMessagingService.dismissAll(appContext);
        sessionEpoch++;
        credentials = null;
        sessionStore.clear();
        SharedSocketManager.reset();
    }

    private Device device() {
        String name = android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL;
        return new Device(deviceUid, name.trim(), "ANDROID", "1.0");
    }

    private synchronized void clearSessionIfCurrent(SecureSessionStore.Credentials sent) {
        if (credentials == sent) clearSession();
    }

    private synchronized boolean refreshSession(SecureSessionStore.Credentials sent, long epoch) throws IOException {
        if (epoch != sessionEpoch) return false;
        SecureSessionStore.Credentials current = credentials;
        if (current == null) return false;
        if (current != sent) return true;
        try {
            SessionData refreshed = execute(service.refresh(
                    new RefreshRequest(current.refreshToken)));
            if (refreshed.history != null) {
                try { HistoryPinState.save(appContext, refreshed.accessToken,
                        new JSONObject(new Gson().toJson(refreshed.history))); }
                catch (JSONException error) { throw new IOException(error); }
            }
            saveCredentials(refreshed.accessToken, refreshed.refreshToken, true);
            return true;
        } catch (ApiException error) {
            if (error.status == 401) clearSession();
            throw error;
        }
    }

    private <T> T executeAuthenticated(Supplier<Call<Envelope<T>>> factory) throws IOException {
        SecureSessionStore.Credentials sent;
        long epoch;
        synchronized (this) {
            sent = credentials;
            epoch = sessionEpoch;
        }
        if (sent == null) throw new IOException("No active session");
        Response<Envelope<T>> response = executeCaptured(factory, sent.accessToken);
        if (response.code() == 401 && refreshSession(sent, epoch)) {
            synchronized (this) { requireGeneration(epoch); sent = credentials; }
            response = executeCaptured(factory, sent.accessToken);
        }
        requireGeneration(epoch);
        if (response.code() == 401) clearSessionIfCurrent(sent);
        return unwrap(response);
    }

    private synchronized void requireGeneration(long epoch) throws IOException {
        if (sessionEpoch != epoch) throw new IOException("Session changed");
    }

    private <T> Response<Envelope<T>> executeCaptured(Supplier<Call<Envelope<T>>> factory, String token)
            throws IOException {
        requestToken.set(token);
        try { return factory.get().execute(); }
        finally { requestToken.remove(); }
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
        saveCredentials(data.accessToken, data.refreshToken, false, data.user);
    }

    private void saveSession(SessionData data) {
        saveCredentials(data.accessToken, data.refreshToken, false, data.user);
    }

    private void saveCredentials(String accessToken, String refreshToken) {
        saveCredentials(accessToken, refreshToken, false, null);
    }

    private synchronized void saveCredentials(String accessToken, String refreshToken, boolean refreshed) {
        saveCredentials(accessToken, refreshToken, refreshed, null);
    }

    private synchronized void saveCredentials(String accessToken, String refreshToken,
                                              boolean refreshed, UserDto user) {
        if (accessToken == null || refreshToken == null) {
            throw new IllegalStateException("Backend không trả về phiên đăng nhập");
        }
        sessionStore.save(accessToken, refreshToken, user);
        if (!refreshed) {
            ChatBubbleManager.dismissAll(appContext);
            ZoloFirebaseMessagingService.dismissAll(appContext);
            sessionEpoch++;
            SharedSocketManager.reset();
        }
        credentials = new SecureSessionStore.Credentials(accessToken, refreshToken);
        if (refreshed) SharedSocketManager.sessionRefreshed(accessToken);
    }

    static boolean isOnline(@Nullable String lastSeenAt) {
        if (lastSeenAt == null || lastSeenAt.isEmpty()) return false;
        try {
            return Math.abs(Duration.between(Instant.parse(lastSeenAt), Instant.now()).toMinutes()) < 5;
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean isOnline(UserDto user) {
        return user != null && !"INVISIBLE".equals(user.presenceStatus)
                && isOnline(user.lastSeenAt);
    }

    interface Service {
        @POST("auth/register/request-otp")
        Call<Envelope<OtpResult>> requestRegistrationOtp(@Body RegistrationOtpRequest request);

        @POST("auth/register/verify-otp")
        Call<Envelope<VerificationResult>> verifyRegistrationOtp(
                @Body RegistrationOtpVerification request);

        @POST("auth/register")
        Call<Envelope<SessionData>> register(@Body RegistrationRequest request);

        @POST("auth/login")
        Call<Envelope<LoginData>> login(@Body LoginRequest request);

        @POST("auth/login/verify-otp")
        Call<Envelope<SessionData>> verifyLogin(@Body VerifyLoginRequest request);

        @POST("auth/login/resend-otp")
        Call<Envelope<OtpResult>> resendLoginOtp(@Body ResendLoginOtpRequest request);

        @POST("auth/refresh")
        Call<Envelope<SessionData>> refresh(@Body RefreshRequest request);

        @POST("auth/logout")
        Call<Envelope<JsonElement>> logout(@Body LogoutRequest request);

        @POST("auth/forgot-password/request")
        Call<Envelope<OtpResult>> requestPasswordReset(@Body PasswordResetRequest request);

        @POST("auth/forgot-password/reset")
        Call<Envelope<JsonElement>> resetPassword(@Body PasswordResetConfirm request);

        @GET("me")
        Call<Envelope<UserDto>> me();

        @GET("users/{id}")
        Call<Envelope<UserDto>> profile(@Path("id") long userId);

        @PATCH("me")
        Call<Envelope<UserDto>> updateProfile(@Body ProfileUpdate update);

        @PATCH("me")
        Call<Envelope<UserDto>> updateStatus(@Body StatusUpdate update);

        @POST("me/profile-image")
        Call<Envelope<UserDto>> uploadProfileImage(@Body ProfileImageUpload upload);

        @GET("me/privacy")
        Call<Envelope<PrivacyDto>> privacy();

        @PATCH("me/privacy")
        Call<Envelope<PrivacyDto>> updatePrivacy(@Body PrivacyUpdate update);

        @PATCH("me/privacy")
        Call<Envelope<PrivacyDto>> updateTwoFactor(@Body TwoFactorUpdate update);

        @GET("friends")
        Call<Envelope<List<UserDto>>> friends();

        @GET("friends/requests/incoming")
        Call<Envelope<List<FriendRequestDto>>> incomingRequests();

        @GET("friends/requests/outgoing")
        Call<Envelope<List<FriendRequestDto>>> outgoingRequests();

        @GET("users/search")
        Call<Envelope<List<UserDto>>> searchUsers(@Query("q") String query,
                                                  @Query("limit") int limit,
                                                  @Query("source") String source);

        @GET("friends/blocks")
        Call<Envelope<List<BlockedUserDto>>> blockedUsers();

        @POST("friends/blocks/{id}")
        Call<Envelope<JsonElement>> blockUser(@Path("id") long userId,
                                              @Body BlockUserRequest request);

        @DELETE("friends/blocks/{id}")
        Call<Envelope<JsonElement>> unblockUser(@Path("id") long userId);

        @GET("friends/mutual/{id}")
        Call<Envelope<MutualFriendsDto>> mutualFriends(@Path("id") long userId);

        @GET("friends/suggestions/list")
        Call<Envelope<List<UserDto>>> friendSuggestions(@Query("limit") int limit);

        @GET("me/devices")
        Call<Envelope<List<DeviceDto>>> devices();

        @DELETE("me/devices/{id}")
        Call<Envelope<JsonElement>> revokeDevice(@Path("id") long deviceId);

        @DELETE("me/devices")
        Call<Envelope<JsonElement>> revokeOtherDevices();

        @PATCH("me/devices/push-token")
        Call<Envelope<JsonElement>> updatePushToken(@Body PushTokenUpdate update);

        @POST("auth/change-password")
        Call<Envelope<JsonElement>> changePassword(@Body ChangePasswordRequest request);

        @POST("auth/change-phone/request-otp")
        Call<Envelope<OtpResult>> requestPhoneChange(@Body PhoneChangeRequest request);

        @POST("auth/change-phone/confirm")
        Call<Envelope<JsonElement>> confirmPhoneChange(@Body PhoneChangeConfirm request);

        @GET("me/profile-link")
        Call<Envelope<ProfileLinkDto>> profileLink();

        @POST("me/profile-link/rotate")
        Call<Envelope<ProfileLinkDto>> rotateProfileLink();

        @GET("profile-links/{token}")
        Call<Envelope<UserDto>> resolveProfileLink(@Path("token") String token);

        @GET("notifications")
        Call<Envelope<List<NotificationDto>>> notifications(@Query("limit") int limit);

        @POST("notifications/read-all")
        Call<Envelope<JsonElement>> markNotificationsRead();

        @POST("reports")
        Call<Envelope<JsonElement>> reportUser(@Body ReportUserRequest request);

        @POST("friends/requests")
        Call<Envelope<FriendRequestCreated>> sendFriendRequest(@Body SendFriendRequest request);

        @POST("friends/requests/{id}/accept")
        Call<Envelope<JsonElement>> acceptRequest(@Path("id") long requestId);

        @POST("friends/requests/{id}/decline")
        Call<Envelope<JsonElement>> declineRequest(@Path("id") long requestId);

        @DELETE("friends/requests/{id}")
        Call<Envelope<JsonElement>> cancelRequest(@Path("id") long requestId);

        @PATCH("friends/{id}/preferences")
        Call<Envelope<FriendPreferenceDto>> updateFriendPreferences(
                @Path("id") long friendId, @Body FriendPreferencesUpdate update);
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

    private static final class SharedResponse {
        final int status;
        final boolean success;
        final Object data;
        final String code;
        final String message;
        final String validationMessage;

        SharedResponse(int status, boolean success, Object data, String code, String message,
                       @Nullable String validationMessage) {
            this.status = status;
            this.success = success;
            this.data = data;
            this.code = code;
            this.message = message;
            this.validationMessage = validationMessage;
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

    static class RegistrationOtpRequest {
        final String destination;
        final String channel;

        RegistrationOtpRequest(String destination, String channel) {
            this.destination = destination;
            this.channel = channel;
        }
    }

    static final class RegistrationOtpVerification extends RegistrationOtpRequest {
        final String code;

        RegistrationOtpVerification(String destination, String channel, String code) {
            super(destination, channel);
            this.code = code;
        }
    }

    static final class RegistrationRequest {
        final String verificationToken;
        final String username;
        final String displayName;
        final String password;
        final Device device;

        RegistrationRequest(String verificationToken, String username,
                            String displayName, String password, Device device) {
            this.verificationToken = verificationToken;
            this.username = username;
            this.displayName = displayName;
            this.password = password;
            this.device = device;
        }
    }

    static class PasswordResetRequest {
        final String account;

        PasswordResetRequest(String account) {
            this.account = account;
        }
    }

    static final class PasswordResetConfirm extends PasswordResetRequest {
        final String code;
        final String newPassword;

        PasswordResetConfirm(String account, String code, String newPassword) {
            super(account);
            this.code = code;
            this.newPassword = newPassword;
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

    static final class ResendLoginOtpRequest {
        final String challengeToken;

        ResendLoginOtpRequest(String challengeToken) {
            this.challengeToken = challengeToken;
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

    static final class FriendRequestCreated {
        long id;
        String createdAt;
    }

    static final class ProfileUpdate {
        String avatarDataUrl;
        String coverDataUrl;
        final String username;
        final String displayName;
        final String avatarUrl;
        final String coverUrl;
        final String bio;
        final String dateOfBirth;

        ProfileUpdate(String username, String displayName, @Nullable String avatarUrl,
                      @Nullable String coverUrl, @Nullable String bio,
                      @Nullable String dateOfBirth) {
            this.username = username;
            this.displayName = displayName;
            this.avatarUrl = avatarUrl;
            this.coverUrl = coverUrl;
            this.bio = bio;
            this.dateOfBirth = dateOfBirth;
        }
    }

    static final class StatusUpdate {
        final String customStatusText;
        final String customStatusEmoji;
        final String presenceStatus;
        final String statusExpiresAt;

        StatusUpdate(@Nullable String text, @Nullable String emoji, String presence,
                     @Nullable String expiresAt) {
            this.customStatusText = text;
            this.customStatusEmoji = emoji;
            this.presenceStatus = presence;
            this.statusExpiresAt = expiresAt;
        }
    }

    static final class ProfileImageUpload {
        final String kind;
        final String dataUrl;

        ProfileImageUpload(String kind, String dataUrl) {
            this.kind = kind;
            this.dataUrl = dataUrl;
        }
    }

    static final class PrivacyUpdate {
        final boolean discoverableByPhone;
        final boolean discoverableByEmail;
        final boolean discoverableByUsername;
        final boolean discoverableByQr;
        final boolean showOnlineStatus;
        final boolean showReadReceipts;
        final String birthDateAudience;
        final String bioAudience;
        final String statusAudience;
        final String mutualFriendsAudience;

        PrivacyUpdate(boolean phone, boolean email, boolean username, boolean qr,
                      boolean online, boolean receipts, String birthDateAudience,
                      String bioAudience, String statusAudience,
                      String mutualFriendsAudience) {
            discoverableByPhone = phone;
            discoverableByEmail = email;
            discoverableByUsername = username;
            discoverableByQr = qr;
            showOnlineStatus = online;
            showReadReceipts = receipts;
            this.birthDateAudience = birthDateAudience;
            this.bioAudience = bioAudience;
            this.statusAudience = statusAudience;
            this.mutualFriendsAudience = mutualFriendsAudience;
        }
    }

    static final class TwoFactorUpdate {
        final boolean twoFactorEnabled;
        final String currentPassword;

        TwoFactorUpdate(boolean enabled, String currentPassword) {
            twoFactorEnabled = enabled;
            this.currentPassword = currentPassword;
        }
    }

    static final class BlockUserRequest {
        final String reason;

        BlockUserRequest(@Nullable String reason) {
            this.reason = reason;
        }
    }

    static final class ReportUserRequest {
        final long reportedUserId;
        final String category;
        final String details;

        ReportUserRequest(long reportedUserId, String category, @Nullable String details) {
            this.reportedUserId = reportedUserId;
            this.category = category;
            this.details = details;
        }
    }

    static final class PushTokenUpdate {
        final String fcmToken;

        PushTokenUpdate(String fcmToken) {
            this.fcmToken = fcmToken;
        }
    }

    static final class ChangePasswordRequest {
        final String currentPassword;
        final String newPassword;

        ChangePasswordRequest(String currentPassword, String newPassword) {
            this.currentPassword = currentPassword;
            this.newPassword = newPassword;
        }
    }

    static class PhoneChangeRequest {
        final String phone;
        final String currentPassword;

        PhoneChangeRequest(String phone, String currentPassword) {
            this.phone = phone;
            this.currentPassword = currentPassword;
        }
    }

    static final class PhoneChangeConfirm extends PhoneChangeRequest {
        final String code;

        PhoneChangeConfirm(String phone, String currentPassword, String code) {
            super(phone, currentPassword);
            this.code = code;
        }
    }

    static final class OtpResult {
        boolean accepted;
        int expiresInSeconds;
        String devOtp;
    }

    static final class VerificationResult {
        String verificationToken;
        int expiresInSeconds;
    }

    static final class FriendPreferencesUpdate {
        final String alias;
        final String label;
        final boolean favorite;

        FriendPreferencesUpdate(@Nullable String alias, @Nullable String label,
                                boolean favorite) {
            this.alias = alias;
            this.label = label;
            this.favorite = favorite;
        }
    }

    static class HistoryData {
        boolean configured;
        boolean unlocked;
        long minMessageId;
    }

    static class SessionData {
        HistoryData history;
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
        String email;
        String phone;
        String displayName;
        String avatarUrl;
        String coverUrl;
        String bio;
        String dateOfBirth;
        String gender;
        String lastSeenAt;
        String customStatusText;
        String customStatusEmoji;
        String presenceStatus;
        String statusExpiresAt;
        String friendsSince;
        String alias;
        String label;
        boolean favorite;
        boolean isSelf;
        boolean isFriend;
        int mutualCount;
        int sharedSpaceCount;
        String reason;
    }

    static final class PrivacyDto {
        boolean discoverableByPhone;
        boolean discoverableByEmail;
        boolean discoverableByUsername;
        boolean discoverableByQr;
        boolean showOnlineStatus;
        boolean showReadReceipts;
        String profilePhotoAudience;
        String friendRequestAudience;
        String birthDateAudience;
        String bioAudience;
        String statusAudience;
        String mutualFriendsAudience;
        boolean twoFactorEnabled;
    }

    static final class BlockedUserDto {
        String reason;
        String blockedAt;
        UserDto user;
    }

    static final class MutualFriendsDto {
        boolean visible;
        int count;
        List<UserDto> friends;
    }

    static final class DeviceDto {
        long id;
        String deviceName;
        String platform;
        String appVersion;
        String lastActiveAt;
        String createdAt;
        boolean isCurrent;
    }

    static final class ProfileLinkDto {
        long id;
        String token;
        String url;
        String createdAt;
        String expiresAt;
    }

    static final class NotificationDto {
        java.util.Map<String, String> data;
        long id;
        String type;
        String title;
        String body;
        String readAt;
        String createdAt;
    }

    static final class FriendPreferenceDto {
        String alias;
        String label;
        boolean favorite;
    }

    static final class FriendRequestDto {
        long id;
        String source;
        String message;
        String createdAt;
        UserDto requester;
        UserDto addressee;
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
