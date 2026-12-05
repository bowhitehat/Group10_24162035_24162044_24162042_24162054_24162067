package vn.edu.course.helloworld;

import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;

/** TV4 transport contract. HTTP, tokens, login and refresh belong to TV1's shared ZoloApi. */
final class CollaborationApi {
    @FunctionalInterface
    interface AuthenticatedTransport {
        Object send(String method, String path, JSONObject body) throws IOException, JSONException;
    }

    static final class ApiException extends IOException {
        final int status;
        final String code;
        final String validationMessage;

        ApiException(int status, String message, String validationMessage) {
            this(status, "HTTP_" + status, message, validationMessage);
        }
        ApiException(int status, String code, String message, String validationMessage) {
            super(message);
            this.status = status;
            this.code = code;
            this.validationMessage = validationMessage;
        }
    }
}
