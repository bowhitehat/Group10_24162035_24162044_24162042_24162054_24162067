package vn.edu.course.helloworld;

import org.json.JSONException;
import org.json.JSONObject;

/** Immutable request data. Never retains a View, Activity, callback or lazy form reader. */
final class UniSpaceCommand {
    enum Kind { REQUEST, LIST, DETAIL, INBOX, AUDIT, JOIN_REQUESTS, CHANNEL_POLICY, ICON }
    final Kind kind;
    final String method, path, body, uri;
    final long spaceId, before;
    final boolean all;
    private UniSpaceCommand(Kind kind, String method, String path, JSONObject body,
                            long spaceId, long before, boolean all, String uri) {
        this.kind=kind; this.method=method; this.path=path;
        this.body=body==null ? null : body.toString();
        this.spaceId=spaceId; this.before=before; this.all=all; this.uri=uri;
    }
    static UniSpaceCommand request(String method,String path,JSONObject body) {
        return new UniSpaceCommand(Kind.REQUEST,method,path,body,0,0,false,null);
    }
    interface JsonPayload { JSONObject read() throws JSONException; }
    static JSONObject payload(JsonPayload reader) {
        try { return reader.read(); } catch (JSONException invalid) { throw new IllegalArgumentException(invalid); }
    }
    static UniSpaceCommand list() { return special(Kind.LIST,0,0,false,null); }
    static UniSpaceCommand detail(long id) { return special(Kind.DETAIL,id,0,false,null); }
    static UniSpaceCommand inbox(long before) { return special(Kind.INBOX,0,before,false,null); }
    static UniSpaceCommand audit(long id,long before) { return special(Kind.AUDIT,id,before,false,null); }
    static UniSpaceCommand joinRequests(long id,long before,boolean all) { return special(Kind.JOIN_REQUESTS,id,before,all,null); }
    static UniSpaceCommand channelPolicy(long id,long channelId) { return special(Kind.CHANNEL_POLICY,id,channelId,false,null); }
    static UniSpaceCommand icon(long id,String uri) { return special(Kind.ICON,id,0,false,uri); }
    private static UniSpaceCommand special(Kind kind,long id,long before,boolean all,String uri) {
        return new UniSpaceCommand(kind,"GET","",null,id,before,all,uri);
    }
    boolean rootScreen() {
        return kind==Kind.LIST || kind==Kind.DETAIL || kind==Kind.INBOX || kind==Kind.AUDIT || kind==Kind.JOIN_REQUESTS;
    }
    boolean mutation() { return kind==Kind.REQUEST && !method.equals("GET") && !path.equals("/invites/preview"); }
    String key() { return kind+":"+method+":"+path+":"+spaceId+":"+before+":"+all; }
    JSONObject jsonBody() throws JSONException { return body==null ? null : new JSONObject(body); }
}
