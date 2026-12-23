package vn.edu.course.helloworld;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import io.socket.client.IO;
import io.socket.client.Socket;
import io.socket.thread.EventThread;

/** One authenticated Socket.IO connection shared by Chat, Collaboration and calls. */
final class SharedSocketManager {
    private static final String TAG = "SharedSocket";
    private static volatile SharedSocketManager instance;

    private final String serverUrl;
    private final ZoloApi api;
    private final Context context;
    private volatile Socket socket;
    private final Map<String, String> auth = new ConcurrentHashMap<>();
    private volatile String requestedToken;
    private volatile boolean reauthenticating;
    private MessageListener messageListener;
    private TypingListener typingListener;
    private DeliveryListener deliveryListener;
    private ReadListener readListener;
    private volatile CallListener callListener;
    private volatile AccessListener accessListener;
    private volatile ConversationActivityListener conversationActivityListener;
    private volatile ThemeListener themeListener;
    private volatile BlockListener blockListener;
    private Object callOwner;
    private Long currentConversationId;
    private Object chatOwner;

    interface MessageListener { void onNewMessage(ChatApi.MessageDto message); }
    interface TypingListener { void onTyping(long userId, boolean isTyping); }
    interface DeliveryListener {
        void onDelivered(long conversationId, long userId, long lastDeliveredMessageId);
    }
    interface ReadListener {
        void onRead(long conversationId, long userId, long lastReadMessageId);
    }
    interface AccessListener { void onChanged(long conversationId, boolean revoked, boolean canSend); }
    interface ConversationActivityListener { void onActivity(long conversationId); }
    interface ThemeListener {
        void onThemeUpdated(long conversationId, Integer bgColor, Integer bubbleColor, String wallpaperUrl);
    }
    interface BlockListener {
        void onBlockChanged(long blockerId, long targetUserId, boolean blocked);
    }
    interface CallListener { void onIncomingCall(JSONObject call, JSONObject caller); }

    static SharedSocketManager get(Context context) {
        if (instance == null) {
            synchronized (SharedSocketManager.class) {
                if (instance == null) instance = new SharedSocketManager(
                        context.getApplicationContext());
            }
        }
        return instance;
    }

    static void reset() {
        synchronized (SharedSocketManager.class) {
            if (instance != null) instance.disconnectAll();
            instance = null;
        }
    }

    static boolean hasActiveCallScreen() {
        SharedSocketManager current = instance;
        return current != null && current.callListener != null && current.isConnected();
    }

    static void sessionRefreshed(String token) {
        SharedSocketManager current = instance;
        if (current != null) current.updateToken(token);
    }

    private synchronized void updateToken(String token) {
        if (Objects.equals(requestedToken, token)) return;
        requestedToken = token;
        Socket current = socket;
        if (current == null) return;
        reauthenticating = true;
        EventThread.exec(() -> {
            if (socket != current || !Objects.equals(requestedToken, token) || !api.hasSession()) return;
            current.disconnect();
            auth.put("token", token);
            current.connect();
        });
    }

    private SharedSocketManager(Context context) {
        this.context = context.getApplicationContext();
        api = ZoloApi.get(context);
        serverUrl = UiUtils.apiUrl(context)
                .replaceAll("/api/v1.*$", "");
    }

    synchronized Socket connect() {
        String token = api.getAccessToken();
        if (token == null || token.isEmpty()) return null;
        if (socket != null) {
            updateToken(token);
            if (!reauthenticating && !socket.connected()) socket.connect();
            return socket;
        }
        try {
            requestedToken = token;
            auth.put("token", token);
            IO.Options options = IO.Options.builder()
                    .setForceNew(true)
                    .setAuth(auth)
                    .setReconnection(true)
                    .build();
            socket = IO.socket(URI.create(serverUrl), options);
            bindEvents(socket);
            socket.connect();
            return socket;
        } catch (Exception error) {
            Log.e(TAG, "Không thể tạo kết nối Socket.IO", error);
            socket = null;
            return null;
        }
    }

    synchronized Socket socket() {
        return connect();
    }

    private void bindEvents(Socket target) {
        target.on(Socket.EVENT_CONNECT, args -> {
            if (socket != target) return;
            reauthenticating = !Objects.equals(auth.get("token"), api.getAccessToken());
            if (reauthenticating) return;
            Log.d(TAG, "Connected");
            Long conversation = currentConversationId;
            if (conversation != null) emitConversation("join_conversation", conversation);
            // User-room activity events are not replayed after a network outage.
            // The visible inbox must REST-sync on every successful reconnect.
            ConversationActivityListener listener = conversationActivityListener;
            if (listener != null) listener.onActivity(0);
        });
        target.on(Socket.EVENT_DISCONNECT, args -> Log.d(TAG, "Disconnected"));
        target.on(Socket.EVENT_CONNECT_ERROR,
                args -> Log.e(TAG, "Connect error: " + (args.length == 0 ? "" : args[0])));
        target.on("new_message", args -> {
            MessageListener listener = messageListener;
            if (listener == null || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            try {
                JSONObject data = (JSONObject) args[0];
                listener.onNewMessage(ChatApi.MessageDto.from(data.getJSONObject("message")));
            } catch (JSONException error) {
                Log.e(TAG, "new_message parse error", error);
            }
        });
        target.on("conversation_activity", args -> {
            ConversationActivityListener listener = conversationActivityListener;
            if (listener == null || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            listener.onActivity(((JSONObject) args[0]).optLong("conversationId"));
        });
        target.on("typing_indicator", args -> {
            TypingListener listener = typingListener;
            if (listener == null || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject data = (JSONObject) args[0];
            listener.onTyping(data.optLong("userId"), data.optBoolean("isTyping"));
        });
        target.on("message_read", args -> {
            ReadListener listener = readListener;
            if (listener == null || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject data = (JSONObject) args[0];
            listener.onRead(data.optLong("conversationId"), data.optLong("userId"),
                    data.optLong("lastReadMessageId"));
        });
        target.on("message_delivered", args -> {
            DeliveryListener listener = deliveryListener;
            if (listener == null || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject data = (JSONObject) args[0];
            listener.onDelivered(data.optLong("conversationId"), data.optLong("userId"),
                    data.optLong("lastDeliveredMessageId"));
        });
        target.on("conversation_access_revoked", args -> notifyAccess(target, true, args));
        target.on("conversation_access_changed", args -> notifyAccess(target, false, args));
        target.on("conversation_theme_updated", args -> {
            ThemeListener listener = themeListener;
            if (listener == null || socket != target || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject data = (JSONObject) args[0];
            long convId = data.optLong("conversationId");
            Integer bg = data.has("themeBgColor") && !data.isNull("themeBgColor") ? data.optInt("themeBgColor") : null;
            Integer bubble = data.has("themeBubbleColor") && !data.isNull("themeBubbleColor") ? data.optInt("themeBubbleColor") : null;
            String wp = data.has("wallpaperUrl") && !data.isNull("wallpaperUrl") ? data.optString("wallpaperUrl", null) : null;
            listener.onThemeUpdated(convId, bg, bubble, wp);
        });
        target.on("message_block_changed", args -> {
            BlockListener listener = blockListener;
            if (listener == null || socket != target || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject data = (JSONObject) args[0];
            listener.onBlockChanged(data.optLong("blockerId"), data.optLong("targetUserId"), data.optBoolean("blocked"));
        });
        target.on("chat_access_cache_invalidate", args -> {
            if (socket == target) refreshConversationCache(target,
                    ChatCacheRepository.noteAccessChange());
        });
        target.on("call:incoming", args -> {
            if (socket != target || args.length == 0 || !(args[0] instanceof JSONObject)) return;
            JSONObject data = (JSONObject) args[0];
            JSONObject call = data.optJSONObject("call");
            JSONObject caller = data.optJSONObject("caller");
            CallListener listener = callListener;
            if (listener != null) listener.onIncomingCall(call, caller);
            else IncomingCallAlerts.show(context, call, caller);
        });
        target.on("call:ended", args -> {
            if (args.length > 0 && args[0] instanceof JSONObject) {
                JSONObject call = ((JSONObject) args[0]).optJSONObject("call");
                if (call != null) IncomingCallAlerts.cancel(context, call.optLong("id"));
            }
        });
    }

    private void notifyAccess(Socket target, boolean revoked, Object[] args) {
        AccessListener listener = accessListener;
        if (socket != target || args.length == 0 || !(args[0] instanceof JSONObject)) return;
        JSONObject data = (JSONObject) args[0];
        long conversationId = data.optLong("conversationId");
        if (revoked && conversationId > 0) {
            String token = api.getAccessToken();
            if (token != null && !token.isEmpty()) {
                ChatCacheRepository cache = new ChatCacheRepository(context, token);
                long revision = cache.markConversationRevoked(conversationId);
                ChatCacheRepository.IO.execute(() -> cache.clearRevokedConversation(conversationId, revision));
            }
        }
        if (listener != null) listener.onChanged(conversationId, revoked, data.optBoolean("canSend"));
    }

    /** A committed UniSpace membership/access change invalidates the account's Room chat list. */
    private void refreshConversationCache(Socket target, long requestGeneration) {
        String token = api.getAccessToken();
        long accountId = ChatCacheRepository.accountIdFromToken(token);
        long generation = api.sessionGeneration();
        if (accountId <= 0 || token == null || token.isEmpty()) return;
        ChatCacheRepository cache = new ChatCacheRepository(context, token);
        ZoloApi.IO.execute(() -> {
            if (socket != target || api.sessionFor(accountId, generation) == null) return;
            try {
                List<ChatApi.ConversationDto> conversations =
                        new ChatApi(UiUtils.apiUrl(context), api).listConversations();
                if (socket == target && api.sessionFor(accountId, generation) != null) {
                    cache.replaceConversations(conversations, requestGeneration);
                }
            } catch (IOException | org.json.JSONException error) {
                Log.w(TAG, "Could not refresh chat cache after UniSpace access change", error);
            }
        });
    }

    void setAccessListener(AccessListener listener) { accessListener = listener; }
    void setConversationActivityListener(ConversationActivityListener listener) {
        conversationActivityListener = listener;
    }
    void setThemeListener(ThemeListener listener) { themeListener = listener; }
    void setBlockListener(BlockListener listener) { blockListener = listener; }
    void claimChat(Object owner) { chatOwner = owner; }
    void setMessageListener(MessageListener listener) { messageListener = listener; }
    void setTypingListener(TypingListener listener) { typingListener = listener; }
    void setDeliveryListener(DeliveryListener listener) { deliveryListener = listener; }
    void setReadListener(ReadListener listener) { readListener = listener; }
    void setCallListener(Object owner, CallListener listener) {
        callOwner = owner;
        callListener = listener;
    }

    void clearCallListener(Object owner) {
        if (callOwner != owner) return;
        callListener = null;
        callOwner = null;
    }

    void clearChatListeners(Object owner) {
        if (chatOwner != owner) return;
        chatOwner = null;
        messageListener = null;
        typingListener = null;
        deliveryListener = null;
        readListener = null;
        accessListener = null;
        conversationActivityListener = null;
        themeListener = null;
        blockListener = null;
    }

    void joinConversation(Object owner, long conversationId) {
        chatOwner = owner;
        currentConversationId = conversationId;
        emitConversation("join_conversation", conversationId);
    }

    void leaveConversation(Object owner, long conversationId) {
        if (chatOwner != owner) return;
        emitConversation("leave_conversation", conversationId);
        if (currentConversationId != null && currentConversationId == conversationId) {
            currentConversationId = null;
        }
    }

    private void emitConversation(String event, long conversationId) {
        Socket current = socket;
        if (!isConnected()) return;
        try {
            current.emit(event, new JSONObject().put("conversationId", conversationId));
        } catch (JSONException error) {
            Log.e(TAG, event + " error", error);
        }
    }

    void sendMessage(long conversationId, String content, String clientMessageId,
                     Long replyTo, String type, Long attachmentId) {
        Socket current = socket;
        if (!isConnected()) return;
        try {
            JSONObject payload = new JSONObject()
                    .put("conversationId", conversationId)
                    .put("content", content)
                    .put("clientMessageId", clientMessageId)
                    .put("type", type == null ? "TEXT" : type);
            if (replyTo != null) payload.put("replyToMessageId", replyTo);
            if (attachmentId != null) payload.put("attachmentId", attachmentId);
            current.emit("send_message", payload);
        } catch (JSONException error) {
            Log.e(TAG, "send error", error);
        }
    }

    void sendTyping(long conversationId, boolean isTyping) {
        Socket current = socket;
        if (!isConnected()) return;
        try {
            current.emit("typing", new JSONObject().put("conversationId", conversationId)
                    .put("isTyping", isTyping));
        } catch (JSONException error) {
            Log.e(TAG, "typing error", error);
        }
    }

    void sendMessageConfirmed(JSONObject message, Consumer<JSONObject> completion) {
        SocketMessageSender.send(socket, isConnected(), message, completion);
    }

    void markRead(long conversationId, long lastReadMessageId) {
        Socket current = socket;
        if (!isConnected()) return;
        try {
            current.emit("mark_read", new JSONObject().put("conversationId", conversationId)
                    .put("lastReadMessageId", lastReadMessageId));
        } catch (JSONException error) {
            Log.e(TAG, "read error", error);
        }
    }

    void markDelivered(long conversationId, long lastDeliveredMessageId) {
        Socket current = socket;
        if (!isConnected()) return;
        try {
            current.emit("mark_delivered", new JSONObject().put("conversationId", conversationId)
                    .put("lastDeliveredMessageId", lastDeliveredMessageId));
        } catch (JSONException error) {
            Log.e(TAG, "delivery error", error);
        }
    }

    boolean isConnected() {
        Socket current = socket;
        return current != null && current.connected() && !reauthenticating
                && Objects.equals(auth.get("token"), api.getAccessToken());
    }

    private synchronized void disconnectAll() {
        Object owner = chatOwner;
        if (owner != null) clearChatListeners(owner);
        currentConversationId = null;
        if (socket != null) {
            Socket previous = socket;
            socket = null;
            requestedToken = null;
            reauthenticating = false;
            EventThread.exec(() -> {
                previous.io().reconnection(false);
                previous.disconnect();
                previous.off();
                auth.clear();
            });
        }
    }
}
