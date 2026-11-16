package vn.edu.course.helloworld;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;

import io.socket.client.IO;
import io.socket.client.Socket;
import io.socket.emitter.Emitter;

final class ChatSocketManager {
    private static final String TAG = "ChatSocket";
    private Socket socket;
    private final String serverUrl;
    private final String accessToken;
    private MessageListener messageListener;
    private TypingListener typingListener;
    private ReadListener readListener;
    private CallListener callListener;
    private Long currentConversationId = null;

    interface MessageListener {
        void onNewMessage(ChatApi.MessageDto message);
    }
    interface TypingListener {
        void onTyping(long userId, boolean isTyping);
    }
    interface ReadListener {
        void onRead(long conversationId, long userId, long lastReadMessageId);
    }
    interface CallListener {
        void onIncomingCall(JSONObject call, JSONObject caller);
    }

    ChatSocketManager(String apiBaseUrl, String accessToken) {
        // Convert http://10.0.2.2:3000/api/v1 -> http://10.0.2.2:3000
        String url = apiBaseUrl.replaceAll("/api/v1.*$", "");
        this.serverUrl = url;
        this.accessToken = accessToken;
    }

    void setMessageListener(MessageListener l) { this.messageListener = l; }
    void setTypingListener(TypingListener l) { this.typingListener = l; }
    void setReadListener(ReadListener l) { this.readListener = l; }
    void setCallListener(CallListener l) { this.callListener = l; }

    void connect() {
        try {
            IO.Options opts = IO.Options.builder()
                    .setAuth(java.util.Collections.singletonMap("token", accessToken))
                    .setReconnection(true)
                    .build();
            socket = IO.socket(URI.create(serverUrl), opts);

            socket.on(Socket.EVENT_CONNECT, args -> {
                Log.d(TAG, "Connected to socket");
                if (currentConversationId != null) {
                    try {
                        socket.emit("join_conversation", new JSONObject().put("conversationId", currentConversationId));
                        Log.d(TAG, "Auto-joined conversation " + currentConversationId);
                    } catch (JSONException e) {
                        Log.e(TAG, "join error on connect", e);
                    }
                }
            });
            socket.on(Socket.EVENT_DISCONNECT, args -> Log.d(TAG, "Disconnected"));
            socket.on(Socket.EVENT_CONNECT_ERROR, args -> Log.e(TAG, "Connect error: " + args[0]));

            socket.on("new_message", args -> {
                if (messageListener == null) return;
                try {
                    JSONObject data = (JSONObject) args[0];
                    ChatApi.MessageDto msg = ChatApi.MessageDto.from(data.getJSONObject("message"));
                    messageListener.onNewMessage(msg);
                } catch (JSONException e) {
                    Log.e(TAG, "new_message parse error", e);
                }
            });

            socket.on("typing_indicator", args -> {
                if (typingListener == null) return;
                try {
                    JSONObject data = (JSONObject) args[0];
                    typingListener.onTyping(data.getLong("userId"), data.getBoolean("isTyping"));
                } catch (JSONException e) {
                    Log.e(TAG, "typing parse error", e);
                }
            });

            socket.on("message_read", args -> {
                if (readListener == null) return;
                try {
                    JSONObject data = (JSONObject) args[0];
                    readListener.onRead(data.getLong("conversationId"),
                            data.getLong("userId"), data.getLong("lastReadMessageId"));
                } catch (JSONException e) {
                    Log.e(TAG, "read parse error", e);
                }
            });

            socket.on("call:incoming", args -> {
                if (callListener == null) return;
                try {
                    JSONObject data = (JSONObject) args[0];
                    JSONObject call = data.getJSONObject("call");
                    JSONObject caller = data.getJSONObject("caller");
                    callListener.onIncomingCall(call, caller);
                } catch (JSONException e) {
                    Log.e(TAG, "call:incoming error", e);
                }
            });

            socket.connect();
        } catch (Exception e) {
            Log.e(TAG, "Invalid URL", e);
        }
    }

    void joinConversation(long conversationId) {
        this.currentConversationId = conversationId;
        if (socket == null || !socket.connected()) return;
        try {
            socket.emit("join_conversation", new JSONObject().put("conversationId", conversationId));
        } catch (JSONException e) { Log.e(TAG, "join error", e); }
    }

    void leaveConversation(long conversationId) {
        if (socket == null) return;
        try {
            socket.emit("leave_conversation", new JSONObject().put("conversationId", conversationId));
        } catch (JSONException e) { Log.e(TAG, "leave error", e); }
    }

    void sendMessage(long conversationId, String content, String clientMessageId, Long replyTo) {
        sendMessage(conversationId, content, clientMessageId, replyTo, "TEXT", null);
    }

    void sendMessage(long conversationId, String content, String clientMessageId, Long replyTo, String type, Long attachmentId) {
        if (socket == null || !socket.connected()) return;
        try {
            JSONObject payload = new JSONObject()
                    .put("conversationId", conversationId)
                    .put("content", content)
                    .put("clientMessageId", clientMessageId)
                    .put("type", type != null ? type : "TEXT");
            if (replyTo != null) payload.put("replyToMessageId", replyTo);
            if (attachmentId != null) payload.put("attachmentId", attachmentId);
            socket.emit("send_message", payload);
        } catch (JSONException e) { Log.e(TAG, "send error", e); }
    }

    void sendTyping(long conversationId, boolean isTyping) {
        if (socket == null || !socket.connected()) return;
        try {
            socket.emit("typing", new JSONObject()
                    .put("conversationId", conversationId)
                    .put("isTyping", isTyping));
        } catch (JSONException e) { Log.e(TAG, "typing error", e); }
    }

    void markRead(long conversationId, long lastReadMessageId) {
        if (socket == null || !socket.connected()) return;
        try {
            socket.emit("mark_read", new JSONObject()
                    .put("conversationId", conversationId)
                    .put("lastReadMessageId", lastReadMessageId));
        } catch (JSONException e) { Log.e(TAG, "read error", e); }
    }

    void disconnect() {
        if (socket != null) {
            socket.disconnect();
            socket.off();
            socket = null;
        }
    }

    boolean isConnected() {
        return socket != null && socket.connected();
    }
}
