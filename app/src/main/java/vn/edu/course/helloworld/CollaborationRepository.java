package vn.edu.course.helloworld;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.util.Objects;

/** Android data layer. The supplied transport owns TV1's existing session and refresh policy. */
final class CollaborationRepository {
    private static final String GROUPS = "/collaboration/groups";
    private final CollaborationApi.AuthenticatedTransport transport;

    CollaborationRepository(CollaborationApi.AuthenticatedTransport transport) {
        this.transport = Objects.requireNonNull(transport);
    }

    private Object send(String method, String path, JSONObject body) throws IOException, JSONException {
        try { return transport.send(method, path, body); }
        catch (ZoloApi.ApiException error) {
            throw new CollaborationApi.ApiException(error.status, error.code, error.getMessage(), null);
        }
    }

    JSONObject capabilities() throws IOException, JSONException {
        try { return (JSONObject) send("GET", GROUPS + "/capabilities", null); }
        catch (CollaborationApi.ApiException error) {
            if (error.status == 404 || error.status == 422) return new JSONObject();
            throw error;
        }
    }

    JSONArray groups() throws IOException, JSONException { return (JSONArray) send("GET", GROUPS, null); }
    JSONObject group(long id) throws IOException, JSONException { return (JSONObject) send("GET", GROUPS + "/" + id, null); }
    JSONArray friends() throws IOException, JSONException { return (JSONArray) send("GET", "/friends", null); }
    JSONObject createGroup(JSONObject body) throws IOException, JSONException { return (JSONObject) send("POST", GROUPS, body); }
    void mutate(String method, long id, String suffix, JSONObject body) throws IOException, JSONException {
        send(method, GROUPS + "/" + id + suffix, body);
    }
    JSONObject source(long spaceId, long messageId) throws IOException, JSONException {
        return (JSONObject) send("GET", GROUPS + "/" + spaceId + "/source-messages/" + messageId, null);
    }
}
