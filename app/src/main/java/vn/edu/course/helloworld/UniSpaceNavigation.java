package vn.edu.course.helloworld;

import org.json.JSONException;
import org.json.JSONObject;

/** Small restorable navigation/filter state; no sessions, Views or server lists in SavedState. */
final class UniSpaceNavigation {
    long spaceId, iconEditSpaceId, joinReviewSpaceId, joinRequestsBefore, memberInvitationsBefore, memberRoleId;
    boolean viewingAudit, viewingJoinRequests, joinRequestsAll, viewingMemberInvitations;
    int selectedTab;
    String pendingIconUri, pendingInvite, spaceQuery="",channelQuery="",memberQuery="";
    void clearProtected() {
        spaceId=0; iconEditSpaceId=0; pendingIconUri=null; pendingInvite=null;
        viewingAudit=false; viewingJoinRequests=false; viewingMemberInvitations=false;
        joinReviewSpaceId=0; joinRequestsBefore=0; memberInvitationsBefore=0; joinRequestsAll=false;
        selectedTab=0; spaceQuery=""; channelQuery=""; memberQuery=""; memberRoleId=0;
    }
    String key() {
        return spaceId+":"+selectedTab+":"+viewingAudit+":"+viewingMemberInvitations+":"+viewingJoinRequests+":"+joinReviewSpaceId;
    }
    String serialize() {
        try { return new JSONObject()
            .put("spaceId",spaceId).put("iconEditSpaceId",iconEditSpaceId).put("pendingIconUri",pendingIconUri)
            .put("viewingAudit",viewingAudit).put("viewingJoinRequests",viewingJoinRequests)
            .put("joinReviewSpaceId",joinReviewSpaceId).put("joinRequestsBefore",joinRequestsBefore)
            .put("joinRequestsAll",joinRequestsAll).put("viewingMemberInvitations",viewingMemberInvitations)
            .put("memberInvitationsBefore",memberInvitationsBefore).put("selectedTab",selectedTab)
            .put("spaceQuery",spaceQuery).put("channelQuery",channelQuery).put("memberQuery",memberQuery)
            .put("memberRoleId",memberRoleId).put("pendingInvite",pendingInvite).toString();
        } catch(JSONException impossible) { throw new IllegalStateException(impossible); }
    }
    static UniSpaceNavigation restore(String encoded) {
        UniSpaceNavigation n=new UniSpaceNavigation();
        if(encoded==null) return n;
        try {
            JSONObject j=new JSONObject(encoded);
            n.spaceId=j.optLong("spaceId"); n.iconEditSpaceId=j.optLong("iconEditSpaceId");
            n.pendingIconUri=j.isNull("pendingIconUri")?null:j.optString("pendingIconUri");
            n.viewingAudit=j.optBoolean("viewingAudit"); n.viewingJoinRequests=j.optBoolean("viewingJoinRequests");
            n.joinReviewSpaceId=j.optLong("joinReviewSpaceId"); n.joinRequestsBefore=j.optLong("joinRequestsBefore");
            n.joinRequestsAll=j.optBoolean("joinRequestsAll"); n.viewingMemberInvitations=j.optBoolean("viewingMemberInvitations");
            n.memberInvitationsBefore=j.optLong("memberInvitationsBefore"); n.selectedTab=Math.max(0,Math.min(3,j.optInt("selectedTab")));
            n.spaceQuery=j.optString("spaceQuery"); n.channelQuery=j.optString("channelQuery"); n.memberQuery=j.optString("memberQuery");
            n.memberRoleId=j.optLong("memberRoleId"); n.pendingInvite=j.isNull("pendingInvite")?null:j.optString("pendingInvite");
        } catch(JSONException invalid) { return new UniSpaceNavigation(); }
        return n;
    }
}
