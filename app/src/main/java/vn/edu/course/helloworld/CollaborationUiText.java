package vn.edu.course.helloworld;

import android.content.Context;

/** Resolve at the View, so pending errors follow the current locale after recreation. */
final class CollaborationUiText {
    final int resource;
    final String code;
    CollaborationUiText(int resource) { this(resource, ""); }
    CollaborationUiText(int resource, String code) { this.resource = resource; this.code = code == null ? "" : code; }
    String resolve(Context context) { return context.getString(resource); }

    static CollaborationUiText failure(Exception error) {
        if (error instanceof CollaborationApi.ApiException) {
            CollaborationApi.ApiException api = (CollaborationApi.ApiException) error;
            int resource;
            if (api.status == 401) resource = R.string.collab_session_expired;
            else if (api.status == 403) resource = R.string.collab_permission_error;
            else if (api.status == 404) resource = R.string.collab_not_found;
            else if (api.status == 409) resource = R.string.collab_conflict;
            else if (api.status == 429) resource = R.string.collab_rate_limited;
            else if (api.status == 400 || api.status == 422) resource = R.string.collab_validation_error;
            else resource = R.string.collab_server_error;
            return new CollaborationUiText(resource, api.code);
        }
        return new CollaborationUiText(error instanceof java.io.IOException
                ? R.string.collab_connection_error : R.string.collab_data_error);
    }
}
