package vn.edu.course.helloworld;

import org.json.JSONObject;

/** Immutable queue item. Acknowledgement belongs to the ViewModel, not mutable LiveData in the View. */
final class CollaborationUiEvent {
    static final String MESSAGE = "message", FRIENDS = "friends", SOURCE = "source";
    final long id;
    final String type;
    final CollaborationUiText text;
    final String payload;
    CollaborationUiEvent(long id, String type, CollaborationUiText text, String payload) {
        this.id = id; this.type = type; this.text = text; this.payload = payload;
    }
    JSONObject json() {
        JSONObject result = new JSONObject();
        try {
            String persistedPayload = payload;
            if (FRIENDS.equals(type)) persistedPayload = "";
            if (SOURCE.equals(type)) {
                JSONObject source = new JSONObject(payload);
                persistedPayload = new JSONObject().put("id", source.optLong("id"))
                        .put("spaceId", source.optLong("spaceId")).toString();
            }
            result.put("id", id).put("type", type).put("payload", persistedPayload);
            if (text != null) result.put("resource", text.resource).put("code", text.code);
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        return result;
    }
    static CollaborationUiEvent from(JSONObject value) {
        return new CollaborationUiEvent(value.optLong("id"), value.optString("type"),
                value.has("resource") ? new CollaborationUiText(value.optInt("resource"), value.optString("code")) : null,
                value.optString("payload", ""));
    }
}
