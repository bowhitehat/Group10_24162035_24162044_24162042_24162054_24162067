package vn.edu.course.helloworld;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class ChatApi {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final OkHttpClient http = new OkHttpClient();
    private final String baseUrl;
    private final ZoloApi zoloApi;

    ChatApi(String baseUrl, ZoloApi zoloApi) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.zoloApi = zoloApi;
    }

    List<ConversationDto> listConversations() throws IOException, JSONException {
        JSONObject resp = get("/conversations");
        JSONArray arr = resp.getJSONArray("data");
        List<ConversationDto> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) list.add(ConversationDto.from(arr.getJSONObject(i)));
        return list;
    }

    ConversationDto getOrCreateDirect(long targetUserId) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("targetUserId", targetUserId);
        JSONObject resp = post("/conversations/direct", body);
        return ConversationDto.from(resp.getJSONObject("data"));
    }

    ConversationDto createGroup(String name, List<Long> memberIds) throws IOException, JSONException {
        JSONArray membersArr = new JSONArray();
        for (Long id : memberIds) membersArr.put(id);
        JSONObject body = new JSONObject()
                .put("name", name)
                .put("memberIds", membersArr);
        JSONObject resp = post("/conversations/group", body);
        return ConversationDto.from(resp.getJSONObject("data"));
    }

    List<MessageDto> getMessages(long convId, Long before, int limit) throws IOException, JSONException {
        String path = "/conversations/" + convId + "/messages?limit=" + limit
                + (before != null ? "&before=" + before : "");
        JSONObject resp = get(path);
        JSONArray arr = resp.getJSONArray("data");
        List<MessageDto> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) list.add(MessageDto.from(arr.getJSONObject(i)));
        return list;
    }

    List<MessageDto> getMessageContext(long convId, long messageId) throws IOException, JSONException {
        JSONObject data = (JSONObject) zoloApi.authenticated("GET",
                "/conversations/" + convId + "/messages/" + messageId + "/context", null);
        JSONArray messages = data.getJSONArray("messages");
        List<MessageDto> result = new ArrayList<>();
        for (int i = 0; i < messages.length(); i++) result.add(MessageDto.from(messages.getJSONObject(i)));
        return result;
    }

    MessageDto sendMessage(long convId, String content, String clientMessageId, Long replyTo)
            throws IOException, JSONException {
        return sendMessage(convId, content, clientMessageId, replyTo, "TEXT", null);
    }

    MessageDto sendMessage(long convId, String content, String clientMessageId, Long replyTo, String type, Long attachmentId)
            throws IOException, JSONException {
        JSONObject body = new JSONObject()
                .put("content", content)
                .put("clientMessageId", clientMessageId)
                .put("type", type != null ? type : "TEXT");
        if (replyTo != null) body.put("replyToMessageId", replyTo);
        if (attachmentId != null) body.put("attachmentId", attachmentId);
        JSONObject resp = post("/conversations/" + convId + "/messages", body);
        return MessageDto.from(resp.getJSONObject("data"));
    }

    JSONObject uploadMedia(java.io.File file, String type) throws IOException, JSONException {
        String mime = file.getName().endsWith(".png") ? "image/png"
                : file.getName().endsWith(".webp") ? "image/webp" : "application/octet-stream";
        okhttp3.RequestBody fileBody = okhttp3.RequestBody.create(file, okhttp3.MediaType.parse(mime));
        okhttp3.MultipartBody requestBody = new okhttp3.MultipartBody.Builder()
                .setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("file", file.getName(), fileBody)
                .addFormDataPart("type", type != null ? type : "FILE")
                .build();
        Request request = new Request.Builder()
                .url(baseUrl + "/media/upload")
                .header("Authorization", "Bearer " + zoloApi.getAccessToken())
                .post(requestBody)
                .build();
        try (Response response = http.newCall(request).execute()) {
            String text = response.body() == null ? "{}" : response.body().string();
            JSONObject json = new JSONObject(text);
            if (!json.optBoolean("success")) {
                throw new IOException(json.optJSONObject("error") != null
                        ? json.getJSONObject("error").optString("message", "Upload thất bại")
                        : "Lỗi " + response.code());
            }
            return json.getJSONObject("data");
        }
    }

    void markRead(long convId, long lastReadMessageId) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("lastReadMessageId", lastReadMessageId);
        patch("/conversations/" + convId + "/read", body);
    }

    private JSONObject get(String path) throws IOException, JSONException {
        return new JSONObject().put("data", zoloApi.authenticated("GET", path, null));
    }

    private JSONObject post(String path, JSONObject body) throws IOException, JSONException {
        return new JSONObject().put("data", zoloApi.authenticated("POST", path, body));
    }
    ConversationDto getConversation(long convId) throws IOException, JSONException {
        JSONObject resp = get("/conversations/" + convId);
        return ConversationDto.from(resp.getJSONObject("data"));
    }

    void blockMessages(long targetUserId) throws IOException, JSONException {
        post("/message-blocks/" + targetUserId, new JSONObject());
    }

    void unblockMessages(long targetUserId) throws IOException, JSONException {
        delete("/message-blocks/" + targetUserId);
    }

    MessageBlockStatus getMessageBlockStatus(long targetUserId) throws IOException, JSONException {
        JSONObject resp = get("/message-blocks/status/" + targetUserId);
        return MessageBlockStatus.from(resp.getJSONObject("data"));
    }

    private JSONObject delete(String path) throws IOException, JSONException {
        return new JSONObject().put("data", zoloApi.authenticated("DELETE", path, null));
    }

    private void patch(String path, JSONObject body) throws IOException, JSONException {
        zoloApi.authenticated("PATCH", path, body);
    }
    // --- DTOs ---

    static final class ConversationDto {
        long id;
        String type;         // "DIRECT" | "GROUP"
        String name;
        String lastMessageAt;
        int unreadCount;
        long spaceId;
        boolean canSend = true;
        boolean isMessageBlocked;
        boolean isBlockedByMe;
        boolean isBlockedByOther;
        MessageDto lastMessage;
        List<MemberDto> otherMembers = new ArrayList<>();

        static ConversationDto from(JSONObject j) throws JSONException {
            ConversationDto d = new ConversationDto();
            d.id = j.getLong("id");
            d.type = j.optString("type", "DIRECT");
            String rawName = j.has("name") && !j.isNull("name") ? j.optString("name", null) : null;
            if (rawName == null || rawName.trim().isEmpty() || "null".equalsIgnoreCase(rawName.trim())) {
                rawName = j.has("title") && !j.isNull("title") ? j.optString("title", null) : null;
            }
            d.name = (rawName != null && !rawName.trim().isEmpty() && !"null".equalsIgnoreCase(rawName.trim()))
                    ? rawName.trim() : null;
            d.lastMessageAt = j.optString("lastMessageAt", null);
            d.unreadCount = j.optInt("unreadCount", 0);
            d.spaceId = j.optLong("spaceId", 0);
            d.canSend = j.optBoolean("canSend", true);
            d.isMessageBlocked = j.optBoolean("isBlocked", false);
            d.isBlockedByMe = j.optBoolean("isBlockedByMe", false);
            d.isBlockedByOther = j.optBoolean("isBlockedByOther", false);
            if (!j.isNull("lastMessage")) d.lastMessage = MessageDto.from(j.getJSONObject("lastMessage"));
            JSONArray members = j.optJSONArray("otherMembers");
            if (members != null) {
                for (int i = 0; i < members.length(); i++) d.otherMembers.add(MemberDto.from(members.getJSONObject(i)));
            }
            return d;
        }

        String displayName() {
            if (name != null && !name.trim().isEmpty() && !"null".equalsIgnoreCase(name.trim())) {
                return name.trim();
            }
            if (!otherMembers.isEmpty()) {
                String memberName = otherMembers.get(0).displayName;
                if (memberName != null && !memberName.trim().isEmpty() && !"null".equalsIgnoreCase(memberName.trim())) {
                    return memberName.trim();
                }
                String memberUsername = otherMembers.get(0).username;
                if (memberUsername != null && !memberUsername.trim().isEmpty() && !"null".equalsIgnoreCase(memberUsername.trim())) {
                    return memberUsername.trim();
                }
            }
            return "Hội thoại " + id;
        }

        String avatarUrl() {
            if (!otherMembers.isEmpty()) return otherMembers.get(0).avatarUrl;
            return null;
        }
    }

    static final class MessageBlockStatus {
        boolean isBlocked;
        boolean isBlockedByMe;
        boolean isBlockedByOther;

        static MessageBlockStatus from(JSONObject j) {
            MessageBlockStatus s = new MessageBlockStatus();
            s.isBlocked = j.optBoolean("isBlocked", false);
            s.isBlockedByMe = j.optBoolean("isBlockedByMe", false);
            s.isBlockedByOther = j.optBoolean("isBlockedByOther", false);
            return s;
        }
    }

    static final class MemberDto {
        long id;
        String displayName;
        String avatarUrl;
        String username;

        static MemberDto from(JSONObject j) throws JSONException {
            MemberDto m = new MemberDto();
            m.id = j.getLong("id");
            String rawDisplayName = j.has("displayName") && !j.isNull("displayName") ? j.optString("displayName", null) : null;
            m.displayName = (rawDisplayName != null && !rawDisplayName.trim().isEmpty() && !"null".equalsIgnoreCase(rawDisplayName.trim()))
                    ? rawDisplayName.trim() : null;
            String rawAvatar = j.has("avatarUrl") && !j.isNull("avatarUrl") ? j.optString("avatarUrl", null) : null;
            m.avatarUrl = (rawAvatar != null && !rawAvatar.trim().isEmpty() && !"null".equalsIgnoreCase(rawAvatar.trim()))
                    ? rawAvatar.trim() : null;
            String rawUsername = j.has("username") && !j.isNull("username") ? j.optString("username", null) : null;
            m.username = (rawUsername != null && !rawUsername.trim().isEmpty() && !"null".equalsIgnoreCase(rawUsername.trim()))
                    ? rawUsername.trim() : null;
            return m;
        }
    }

    static final class MessageDto {
        String deliveryState;
        int deliveryAttempt;
        long id;
        long conversationId;
        long senderId;
        String senderName;
        String senderAvatar;
        String content;
        boolean deleted;
        String clientMessageId;
        Long replyToMessageId;
        String type;
        Long attachmentId;
        String createdAt;

        static MessageDto from(JSONObject j) throws JSONException {
            MessageDto m = new MessageDto();
            m.id = j.optLong("id", 0);
            m.conversationId = j.optLong("conversationId", 0);
            m.senderId = j.optLong("senderId", 0);
            m.senderName = j.optString("senderName", "");
            m.senderAvatar = j.optString("senderAvatar", null);
            m.content = j.isNull("content") ? null : j.optString("content", null);
            m.deleted = j.optBoolean("deleted", false);
            m.clientMessageId = j.optString("clientMessageId", null);
            m.replyToMessageId = j.isNull("replyToMessageId") ? null : j.optLong("replyToMessageId", 0);
            m.type = j.optString("type", "TEXT");
            m.attachmentId = j.isNull("attachmentId") ? null : j.optLong("attachmentId", 0);
            m.createdAt = j.optString("createdAt", null);
            return m;
        }
    }
}
