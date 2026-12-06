package vn.edu.course.helloworld;

import android.content.Context;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;

/** The only UniSpace data layer: shared TV1 session, API composition and image IO. */
final class UniSpaceRepository {
    interface Transport { Object send(String method,String path,JSONObject body) throws IOException,JSONException; }
    interface Profile { String displayName() throws IOException,JSONException; }
    interface IconReader { String encode(String uri) throws IOException; }
    interface Session { boolean signedIn(); long userId(); }
    static final class ImageException extends IOException { ImageException(Throwable cause) { super(cause); } }
    private final Transport transport;
    private final Profile profile;
    private final IconReader images;
    private final Session session;
    UniSpaceRepository(Transport transport,Profile profile,IconReader images,Session session) {
        this.transport=transport; this.profile=profile; this.images=images; this.session=session;
    }
    static UniSpaceRepository create(Context context) {
        Context app=context.getApplicationContext();
        UniSpaceApi api=UniSpaceApi.INSTANCE;
        api.configure(app);
        return new UniSpaceRepository(api::spaces,()->ZoloApi.get(app).me().displayName,
                uri->SpaceIconImage.encode(app,android.net.Uri.parse(uri)),new Session() {
                    public boolean signedIn() { return api.isSignedIn(); }
                    public long userId() { return api.userId(); }
                });
    }
    boolean signedIn() { return session.signedIn(); }
    long userId() { return session.userId(); }
    Object execute(UniSpaceCommand command) throws IOException,JSONException {
        switch(command.kind) {
            case LIST: return new JSONObject().put("spaces",send("GET","",null))
                    .put("invitations",send("GET","/member-invitations",null)).put("displayName",profile.displayName());
            case DETAIL: return new JSONObject().put("space",send("GET","/"+command.spaceId,null))
                    .put("list",send("GET","",null));
            case INBOX: return new JSONObject().put("page",send("GET","/member-invitations"
                    +(command.before==0?"":"?before="+command.before),null)).put("displayName",profile.displayName());
            case AUDIT: return send("GET","/"+command.spaceId+"/audit?limit=20"+(command.before==0?"":"&before="+command.before),null);
            case JOIN_REQUESTS:
                String path=command.spaceId==0?"/join-requests/mine":"/"+command.spaceId+"/join-requests";
                path+=command.spaceId==0?"?":"?status="+(command.all?"ALL":"PENDING")+"&";
                if(command.before>0) path+="before="+command.before;
                return send("GET",path,null);
            case CHANNEL_POLICY: return new JSONObject().put("space",send("GET","/"+command.spaceId,null))
                    .put("policy",send("GET","/"+command.spaceId+"/channels/"+command.before+"/access",null));
            case ICON:
                try { return new JSONObject().put("dataUrl",images.encode(command.uri)); }
                catch(IOException|RuntimeException invalid) { throw new ImageException(invalid); }
            default: return send(command.method,command.path,command.jsonBody());
        }
    }
    private Object send(String method,String path,JSONObject body) throws IOException,JSONException {
        return transport.send(method,path,body);
    }
}
