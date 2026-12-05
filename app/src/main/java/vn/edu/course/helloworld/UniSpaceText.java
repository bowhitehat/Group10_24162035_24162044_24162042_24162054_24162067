package vn.edu.course.helloworld;

import android.content.Context;
import org.json.JSONObject;

/** Present server events/errors in the current Activity locale; never translate user content. */
final class UniSpaceText {
    private UniSpaceText() {}
    static String error(Context context, String code) {
        int resource;
        switch (code == null ? "" : code) {
            case "AUTH_REQUIRED": resource = R.string.us_error_auth_required; break;
            case "UNAUTHORIZED": resource = R.string.us_error_unauthorized; break;
            case "FORBIDDEN": resource = R.string.us_error_forbidden; break;
            case "VALIDATION_ERROR": resource = R.string.us_error_validation_error; break;
            case "SPACE_NOT_FOUND": resource = R.string.us_error_space_not_found; break;
            case "SPACE_FORBIDDEN": resource = R.string.us_error_space_forbidden; break;
            case "SPACE_OWNER_REQUIRED": resource = R.string.us_error_space_owner_required; break;
            case "SPACE_OWNER_PROTECTED": resource = R.string.us_error_space_owner_protected; break;
            case "SPACE_ROLES_REQUIRED": resource = R.string.us_error_space_roles_required; break;
            case "USER_NOT_FOUND": resource = R.string.us_error_user_not_found; break;
            case "MEMBER_NOT_FOUND": resource = R.string.us_error_member_not_found; break;
            case "ROLE_NOT_FOUND": resource = R.string.us_error_role_not_found; break;
            case "ROLE_IN_USE": resource = R.string.us_error_role_in_use; break;
            case "ROLE_NAME_EXISTS": resource = R.string.us_error_role_name_exists; break;
            case "ROLE_LIMIT": resource = R.string.us_error_role_limit; break;
            case "ROLE_ORDER_STALE": resource = R.string.us_error_role_order_stale; break;
            case "ROLE_HIERARCHY_REQUIRED": resource = R.string.us_error_role_hierarchy_required; break;
            case "SYSTEM_ROLE_PROTECTED": resource = R.string.us_error_system_role_protected; break;
            case "INVALID_ROLE": resource = R.string.us_error_invalid_role; break;
            case "INVALID_NEW_OWNER": resource = R.string.us_error_invalid_new_owner; break;
            case "INVALID_REPLACEMENT_ROLE": resource = R.string.us_error_invalid_replacement_role; break;
            case "CHANNEL_NOT_FOUND": resource = R.string.us_error_channel_not_found; break;
            case "CHANNEL_NAME_EXISTS": resource = R.string.us_error_channel_name_exists; break;
            case "CHANNEL_NOT_LINKED": resource = R.string.us_error_channel_not_linked; break;
            case "CHANNEL_RULE_DUPLICATE": resource = R.string.us_error_channel_rule_duplicate; break;
            case "CHANNEL_RULE_TARGET_INVALID": resource = R.string.us_error_channel_rule_target_invalid; break;
            case "CATEGORY_NOT_FOUND": resource = R.string.us_error_category_not_found; break;
            case "CATEGORY_NAME_EXISTS": resource = R.string.us_error_category_name_exists; break;
            case "CATEGORY_LIMIT": resource = R.string.us_error_category_limit; break;
            case "CATEGORY_ORDER_STALE": resource = R.string.us_error_category_order_stale; break;
            case "CHANNEL_ORDER_STALE": resource = R.string.us_error_channel_order_stale; break;
            case "ALREADY_SPACE_MEMBER": resource = R.string.us_error_already_space_member; break;
            case "CANNOT_INVITE_SELF": resource = R.string.us_error_cannot_invite_self; break;
            case "INVITATION_FRIEND_REQUIRED": resource = R.string.us_error_invitation_friend_required; break;
            case "INVITATION_SEND_FAILED": resource = R.string.us_error_invitation_send_failed; break;
            case "MEMBER_INVITATION_NOT_FOUND": resource = R.string.us_error_member_invitation_not_found; break;
            case "MEMBER_INVITATION_EXPIRED": resource = R.string.us_error_member_invitation_expired; break;
            case "MEMBER_INVITATION_RESOLVED": resource = R.string.us_error_member_invitation_resolved; break;
            case "MEMBER_INVITATION_REVOKED": resource = R.string.us_error_member_invitation_revoked; break;
            case "INVITE_NOT_FOUND": resource = R.string.us_error_invite_not_found; break;
            case "INVITE_EXPIRED": resource = R.string.us_error_invite_expired; break;
            case "INVITE_EXHAUSTED": resource = R.string.us_error_invite_exhausted; break;
            case "INVITE_REVOKED": resource = R.string.us_error_invite_revoked; break;
            case "INVITE_USER_INACTIVE": resource = R.string.us_error_invite_user_inactive; break;
            case "JOIN_APPROVAL_REQUIRED": resource = R.string.us_error_join_approval_required; break;
            case "JOIN_APPROVAL_DISABLED": resource = R.string.us_error_join_approval_disabled; break;
            case "JOIN_QUESTIONS_REQUIRED": resource = R.string.us_error_join_questions_required; break;
            case "JOIN_QUESTION_DUPLICATE": resource = R.string.us_error_join_question_duplicate; break;
            case "JOIN_POLICY_CHANGED": resource = R.string.us_error_join_policy_changed; break;
            case "JOIN_ANSWERS_INVALID": resource = R.string.us_error_join_answers_invalid; break;
            case "JOIN_ANSWERS_REQUIRED":
            case "JOIN_ANSWER_REQUIRED": resource = R.string.us_error_join_answer_required; break;
            case "JOIN_QUEUE_FULL": resource = R.string.us_error_join_queue_full; break;
            case "JOIN_REQUEST_NOT_FOUND": resource = R.string.us_error_join_request_not_found; break;
            case "JOIN_REQUEST_EXPIRED": resource = R.string.us_error_join_request_expired; break;
            case "JOIN_REQUEST_RESOLVED": resource = R.string.us_error_join_request_resolved; break;
            case "JOIN_REQUEST_PENDING":
            case "JOIN_REQUEST_EXISTS": resource = R.string.us_error_join_request_exists; break;
            case "TEMPLATE_NOT_FOUND": resource = R.string.us_error_template_not_found; break;
            case "TEMPLATE_INVALID": resource = R.string.us_error_template_invalid; break;
            case "TEMPLATE_LIMIT": resource = R.string.us_error_template_limit; break;
            case "INVALID_SPACE_ICON":
            case "SPACE_ICON_INVALID": resource = R.string.us_error_space_icon_invalid; break;
            case "SPACE_ICON_TOO_LARGE": resource = R.string.us_error_space_icon_too_large; break;
            case "RATE_LIMITED": resource = R.string.us_error_rate_limited; break;
            case "TOO_MANY_REQUESTS": resource = R.string.us_error_too_many_requests; break;
            case "INTERNAL_ERROR": resource = R.string.us_error_internal_error; break;
            case "TEMPLATE_PROTECTED": resource = R.string.us_error_template_protected; break;
            default: resource = R.string.us_error_generic;
        }
        return context.getString(resource);
    }
    static String audit(Context context, JSONObject entry) {
        int resource;
        switch (entry.optString("action")) {
            case "SPACE_UPDATED": resource = R.string.us_audit_space_updated; break;
            case "SPACE_ICON_UPDATED": resource = R.string.us_audit_space_icon_updated; break;
            case "SPACE_ARCHIVED": resource = R.string.us_audit_space_archived; break;
            case "MEMBER_INVITATION_SENT": resource = R.string.us_audit_member_invitation_sent; break;
            case "MEMBER_INVITATION_REVOKED": resource = R.string.us_audit_member_invitation_revoked; break;
            case "MEMBER_INVITATION_ACCEPTED": resource = R.string.us_audit_member_invitation_accepted; break;
            case "MEMBER_INVITATION_DECLINED": resource = R.string.us_audit_member_invitation_declined; break;
            case "INVITE_CREATED": resource = R.string.us_audit_invite_created; break;
            case "INVITE_REVOKED": resource = R.string.us_audit_invite_revoked; break;
            case "MEMBER_JOINED_BY_INVITE": resource = R.string.us_audit_member_joined_by_invite; break;
            case "OWNER_TRANSFERRED": resource = R.string.us_audit_owner_transferred; break;
            case "CHANNEL_CREATED": resource = R.string.us_audit_channel_created; break;
            case "CHANNEL_UPDATED": resource = R.string.us_audit_channel_updated; break;
            case "CHANNEL_ARCHIVED": resource = R.string.us_audit_channel_archived; break;
            case "CHANNEL_RESTORED": resource = R.string.us_audit_channel_restored; break;
            case "CHANNEL_ACCESS_UPDATED": resource = R.string.us_audit_channel_access_updated; break;
            case "CHANNEL_CATEGORY_CHANGED": resource = R.string.us_audit_channel_category_changed; break;
            case "CHANNEL_ORDER_CHANGED": resource = R.string.us_audit_channel_order_changed; break;
            case "ROLE_ORDER_CHANGED": resource = R.string.us_audit_role_order_changed; break;
            case "ROLE_CREATED": resource = R.string.us_audit_role_created; break;
            case "ROLE_UPDATED": resource = R.string.us_audit_role_updated; break;
            case "ROLE_DELETED": resource = R.string.us_audit_role_deleted; break;
            case "MEMBER_ADDED": resource = R.string.us_audit_member_added; break;
            case "MEMBER_ROLE_CHANGED": resource = R.string.us_audit_member_role_changed; break;
            case "MEMBER_LEFT": resource = R.string.us_audit_member_left; break;
            case "MEMBER_REMOVED": resource = R.string.us_audit_member_removed; break;
            case "CATEGORY_CREATED": resource = R.string.us_audit_category_created; break;
            case "CATEGORY_UPDATED": resource = R.string.us_audit_category_updated; break;
            case "CATEGORY_DELETED": resource = R.string.us_audit_category_deleted; break;
            case "CATEGORY_ORDER_CHANGED": resource = R.string.us_audit_category_order_changed; break;
            case "JOIN_POLICY_UPDATED": resource = R.string.us_audit_join_policy_updated; break;
            case "JOIN_REQUEST_SUBMITTED": resource = R.string.us_audit_join_request_submitted; break;
            case "JOIN_REQUEST_WITHDRAWN": resource = R.string.us_audit_join_request_withdrawn; break;
            case "JOIN_REQUEST_APPROVED": resource = R.string.us_audit_join_request_approved; break;
            case "JOIN_REQUEST_REJECTED": resource = R.string.us_audit_join_request_rejected; break;
            default: resource = R.string.us_audit_generic;
        }
        String text = context.getString(resource);
        JSONObject details = entry.optJSONObject("details");
        if (details != null) {
            String username = details.optString("username");
            if (!username.isEmpty()) text += " · @" + username;
            JSONObject before = details.optJSONObject("before"), after = details.optJSONObject("after");
            String oldName = before == null ? "" : before.optString("name");
            String newName = after == null ? "" : after.optString("name");
            if (!oldName.isEmpty() || !newName.isEmpty())
                text += " · " + (oldName.isEmpty() ? newName : newName.isEmpty() || oldName.equals(newName)
                        ? oldName : oldName + " → " + newName);
        }
        return context.getString(R.string.us_audit_target, text, entry.optLong("targetId"));
    }
    static String templateName(Context context, JSONObject item) {
        if (!item.optBoolean("builtIn")) return item.optString("name");
        switch (item.optString("id")) {
            case "classroom": return context.getString(R.string.us_template_classroom);
            case "club": return context.getString(R.string.us_template_club);
            case "project": return context.getString(R.string.us_template_project);
            default: return item.optString("name");
        }
    }
    static String templateDescription(Context context, JSONObject item) {
        if (!item.optBoolean("builtIn")) return item.optString("description");
        switch (item.optString("id")) {
            case "classroom": return context.getString(R.string.us_template_classroom_description);
            case "club": return context.getString(R.string.us_template_club_description);
            case "project": return context.getString(R.string.us_template_project_description);
            default: return item.optString("description");
        }
    }
}
