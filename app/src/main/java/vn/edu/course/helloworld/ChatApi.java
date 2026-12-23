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

    List<ConversationDto> listArchivedConversations() throws IOException, JSONException {
        JSONObject resp = get("/conversations?archived=true");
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

    ConversationDto renameGroup(long convId, String name) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("name", name);
        Object data = zoloApi.authenticated("PATCH", "/conversations/" + convId, body);
        return ConversationDto.from((JSONObject) data);
    }

    ConversationDto addGroupMembers(long convId, List<Long> memberIds) throws IOException, JSONException {
        JSONArray membersArr = new JSONArray();
        for (Long id : memberIds) membersArr.put(id);
        JSONObject body = new JSONObject().put("memberIds", membersArr);
        JSONObject resp = post("/conversations/" + convId + "/members", body);
        return ConversationDto.from(resp.getJSONObject("data"));
    }

    ConversationDto removeGroupMember(long convId, long memberId) throws IOException, JSONException {
        JSONObject resp = delete("/conversations/" + convId + "/members/" + memberId);
        return ConversationDto.from(resp.getJSONObject("data"));
    }

    ConversationDto changeGroupMemberRole(long convId, long memberId, String role) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("role", role);
        Object data = zoloApi.authenticated("PATCH", "/conversations/" + convId + "/members/" + memberId + "/role", body);
        return ConversationDto.from((JSONObject) data);
    }

    void leaveGroup(long convId, Long newOwnerId) throws IOException, JSONException {
        JSONObject body = new JSONObject();
        if (newOwnerId != null && newOwnerId > 0) body.put("newOwnerId", newOwnerId);
        post("/conversations/" + convId + "/leave", body);
    }

    ConversationDto setGroupLocked(long convId, boolean locked) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("locked", locked);
        Object data = zoloApi.authenticated("PATCH", "/conversations/" + convId + "/lock", body);
        return ConversationDto.from((JSONObject) data);
    }

    void archiveGroup(long convId) throws IOException, JSONException {
        post("/conversations/" + convId + "/archive", new JSONObject());
    }

    ConversationDto restoreGroup(long convId) throws IOException, JSONException {
        JSONObject resp = post("/conversations/" + convId + "/restore", new JSONObject());
        return ConversationDto.from(resp.getJSONObject("data"));
    }

    void deleteGroup(long convId) throws IOException, JSONException {
        delete("/conversations/" + convId);
    }

    ConversationDto promoteGroupToUniSpace(long convId) throws IOException, JSONException {
        JSONObject resp = post("/conversations/" + convId + "/promote-to-unispace", new JSONObject());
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
        return sendMessage(null, convId, content, clientMessageId, replyTo, type, attachmentId);
    }

    MessageDto sendMessage(ZoloApi.Session session, long convId, String content,
                           String clientMessageId, Long replyTo, String type, Long attachmentId)
            throws IOException, JSONException {
        JSONObject body = new JSONObject()
                .put("content", content)
                .put("clientMessageId", clientMessageId)
                .put("type", type != null ? type : "TEXT");
        if (replyTo != null) body.put("replyToMessageId", replyTo);
        if (attachmentId != null) body.put("attachmentId", attachmentId);
        Object data = session == null
                ? zoloApi.authenticated("POST", "/conversations/" + convId + "/messages", body)
                : zoloApi.authenticated(session, "POST", "/conversations/" + convId + "/messages", body);
        return MessageDto.from((JSONObject) data);
    }

    JSONObject uploadMedia(java.io.File file, String type) throws IOException, JSONException {
        return uploadMedia(null, file, type);
    }

    JSONObject uploadMedia(ZoloApi.Session session, java.io.File file, String type)
            throws IOException, JSONException {
        JSONObject result = uploadMedia(file, type, session == null ? zoloApi.getAccessToken() : session.accessToken());
        if (result.optInt("_httpStatus", 200) == 401 && session != null) {
            ZoloApi.Session refreshed = zoloApi.refreshSession(session);
            if (refreshed == null) throw new IOException("Phiên đăng nhập đã thay đổi");
            result = uploadMedia(file, type, refreshed.accessToken());
        }
        int status = result.optInt("_httpStatus", 200);
        if (status < 200 || status >= 300 || !result.optBoolean("success")) {
            JSONObject error = result.optJSONObject("error");
            throw new CollaborationApi.ApiException(status,
                    error == null ? "HTTP_" + status : error.optString("code", "HTTP_" + status),
                    error == null ? "Upload thất bại" : error.optString("message", "Upload thất bại"), null);
        }
        return result.getJSONObject("data");
    }

    private JSONObject uploadMedia(java.io.File file, String type, String accessToken)
            throws IOException, JSONException {
          String name = file.getName().toLowerCase(java.util.Locale.ROOT);
          String mime = name.endsWith(".wav") ? "audio/wav"
                  : name.endsWith(".m4a") ? "audio/mp4"
                  : file.getName().endsWith(".png") ? "image/png"
                : file.getName().endsWith(".webp") ? "image/webp" : "application/octet-stream";
        okhttp3.RequestBody fileBody = okhttp3.RequestBody.create(file, okhttp3.MediaType.parse(mime));
        okhttp3.MultipartBody requestBody = new okhttp3.MultipartBody.Builder()
                .setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("file", file.getName().replaceFirst("^upload_[0-9]+_", ""), fileBody)
                .addFormDataPart("type", type != null ? type : "FILE")
                .build();
        Request request = new Request.Builder()
                .url(baseUrl + "/media/upload")
                .header("Authorization", "Bearer " + accessToken)
                .post(requestBody)
                .build();
        try (Response response = http.newCall(request).execute()) {
            String text = response.body() == null ? "{}" : response.body().string();
            JSONObject json = new JSONObject(text);
            json.put("_httpStatus", response.code());
            return json;
        }
    }

    void markRead(long convId, long lastReadMessageId) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("lastReadMessageId", lastReadMessageId);
        patch("/conversations/" + convId + "/read", body);
    }

    void updateConversationTheme(long convId, Integer bgColor, Integer bubbleColor, String wallpaperUrl)
            throws IOException, JSONException {
        JSONObject body = new JSONObject()
                .put("bgColor", bgColor == null ? JSONObject.NULL : bgColor)
                .put("bubbleColor", bubbleColor == null ? JSONObject.NULL : bubbleColor)
                .put("wallpaperUrl", wallpaperUrl == null ? JSONObject.NULL : wallpaperUrl);
        patch("/conversations/" + convId + "/theme", body);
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
        long channelId;
        boolean canSend = true;
        boolean isLocked;
        boolean isArchived;
        String myRole = "MEMBER";
        boolean isMessageBlocked;
        boolean isBlockedByMe;
        boolean isBlockedByOther;
        Integer themeBgColor;
        Integer themeBubbleColor;
        String wallpaperUrl;
        MessageDto lastMessage;
        List<MemberDto> otherMembers = new ArrayList<>();
        List<MemberDto> members = new ArrayList<>();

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
            d.channelId = j.optLong("channelId", 0);
            d.canSend = j.optBoolean("canSend", true);
            d.isLocked = j.optBoolean("isLocked", false);
            d.isArchived = j.optBoolean("isArchived", false);
            d.myRole = j.optString("myRole", "MEMBER");
            d.isMessageBlocked = j.optBoolean("isBlocked", false);
            d.isBlockedByMe = j.optBoolean("isBlockedByMe", false);
            d.isBlockedByOther = j.optBoolean("isBlockedByOther", false);
            d.themeBgColor = j.has("themeBgColor") && !j.isNull("themeBgColor") ? j.optInt("themeBgColor") : null;
            d.themeBubbleColor = j.has("themeBubbleColor") && !j.isNull("themeBubbleColor") ? j.optInt("themeBubbleColor") : null;
            String rawWallpaper = j.has("wallpaperUrl") && !j.isNull("wallpaperUrl") ? j.optString("wallpaperUrl", null) : null;
            d.wallpaperUrl = (rawWallpaper != null && !rawWallpaper.trim().isEmpty() && !"null".equalsIgnoreCase(rawWallpaper.trim()))
                    ? rawWallpaper.trim() : null;
            if (!j.isNull("lastMessage")) d.lastMessage = MessageDto.from(j.getJSONObject("lastMessage"));
            JSONArray otherArr = j.optJSONArray("otherMembers");
            if (otherArr != null) {
                for (int i = 0; i < otherArr.length(); i++) d.otherMembers.add(MemberDto.from(otherArr.getJSONObject(i)));
            }
            JSONArray membersArr = j.optJSONArray("members");
            if (membersArr != null) {
                for (int i = 0; i < membersArr.length(); i++) d.members.add(MemberDto.from(membersArr.getJSONObject(i)));
            }
            return d;
        }

        boolean isManager() {
            return "OWNER".equals(myRole) || "ADMIN".equals(myRole);
        }

        boolean isOwner() {
            return "OWNER".equals(myRole);
        }

        boolean sameContent(ConversationDto o) {
            if (o == null) return false;
            return id == o.id
                    && unreadCount == o.unreadCount
                    && spaceId == o.spaceId
                    && channelId == o.channelId
                    && canSend == o.canSend
                    && isLocked == o.isLocked
                    && isArchived == o.isArchived
                    && java.util.Objects.equals(type, o.type)
                    && java.util.Objects.equals(name, o.name)
                    && java.util.Objects.equals(myRole, o.myRole)
                    && java.util.Objects.equals(lastMessageAt, o.lastMessageAt)
                    && java.util.Objects.equals(displayName(), o.displayName())
                    && (lastMessage == null ? o.lastMessage == null : lastMessage.sameContent(o.lastMessage));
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
        long lastReadMessageId;
        String displayName;
        String avatarUrl;
        String username;
        String role = "MEMBER";

        static MemberDto from(JSONObject j) throws JSONException {
            MemberDto m = new MemberDto();
            m.id = j.getLong("id");
            m.lastReadMessageId = j.optLong("lastReadMessageId", 0);
            String rawDisplayName = j.has("displayName") && !j.isNull("displayName") ? j.optString("displayName", null) : null;
            m.displayName = (rawDisplayName != null && !rawDisplayName.trim().isEmpty() && !"null".equalsIgnoreCase(rawDisplayName.trim()))
                    ? rawDisplayName.trim() : null;
            String rawAvatar = j.has("avatarUrl") && !j.isNull("avatarUrl") ? j.optString("avatarUrl", null) : null;
            m.avatarUrl = (rawAvatar != null && !rawAvatar.trim().isEmpty() && !"null".equalsIgnoreCase(rawAvatar.trim()))
                    ? rawAvatar.trim() : null;
            String rawUsername = j.has("username") && !j.isNull("username") ? j.optString("username", null) : null;
            m.username = (rawUsername != null && !rawUsername.trim().isEmpty() && !"null".equalsIgnoreCase(rawUsername.trim()))
                    ? rawUsername.trim() : null;
            m.role = j.optString("role", "MEMBER");
            return m;
        }
    }

    static final class MessageDto {
        String deliveryState;
        int deliveryAttempt;
        String localFilePath;
        String lastError;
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

        boolean sameItem(MessageDto o) {
            if (o == null) return false;
            if (id > 0 && o.id > 0) return id == o.id;
            if (clientMessageId != null && o.clientMessageId != null) {
                return clientMessageId.equals(o.clientMessageId);
            }
            return id == o.id;
        }

        boolean sameContent(MessageDto o) {
            if (o == null) return false;
            return id == o.id
                    && deleted == o.deleted
                    && deliveryAttempt == o.deliveryAttempt
                    && java.util.Objects.equals(deliveryState, o.deliveryState)
                    && java.util.Objects.equals(content, o.content)
                    && java.util.Objects.equals(localFilePath, o.localFilePath)
                    && java.util.Objects.equals(lastError, o.lastError)
                    && java.util.Objects.equals(type, o.type)
                    && java.util.Objects.equals(senderName, o.senderName)
                    && java.util.Objects.equals(createdAt, o.createdAt);
        }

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
            m.deliveryState = j.optString("deliveryState", null);
            return m;
        }
    }
}
