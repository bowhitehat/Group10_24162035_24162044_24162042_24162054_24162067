package vn.edu.course.helloworld;

import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.IOException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Retains requests/results across recreation without retaining Activity rendering callbacks. */
public final class UniSpaceViewModel extends ViewModel {
    enum Error { API, NETWORK, DATA, IMAGE, UNKNOWN, SESSION_CHANGED, INVALIDATED }
    static final class Completion {
        final long id,access,view;
        final UniSpaceCommand command;
        final boolean background,wasSignedIn;
        final String screen;
        final Object data;
        final Error error;
        final String code;
        Completion(long id,UniSpaceCommand command,boolean background,boolean signedIn,long access,long view,
                   String screen,Object data,Error error,String code) {
            this.id=id; this.command=command; this.background=background; this.wasSignedIn=signedIn;
            this.access=access; this.view=view; this.screen=screen; this.data=data; this.error=error; this.code=code;
        }
    }
    static final class Screen {
        final UniSpaceCommand command;
        private final String json;
        Screen(UniSpaceCommand command,Object data) { this.command=command; json=data.toString(); }
        Object data() {
            try { return json.startsWith("[")?new JSONArray(json):new JSONObject(json); }
            catch(JSONException invalid) { throw new IllegalStateException(invalid); }
        }
        boolean matches(Completion c) { return command.key().equals(c.command.key()) && json.equals(String.valueOf(c.data)); }
    }
    private final UniSpaceRepository repository;
    private final SavedStateHandle saved;
    private final ExecutorService worker;
    private final Executor main;
    private final MutableLiveData<Boolean> loading=new MutableLiveData<>(false);
    private final MutableLiveData<Completion> completion=new MutableLiveData<>();
    final UniSpaceNavigation navigation;
    private volatile boolean cleared;
    private long nextId,foregroundId,backgroundId,accessRevision,viewRevision;
    private long consumedId,accountUser;
    private boolean accountSignedIn;
    static final class Failure {
        final Error error;
        final String code;
        Failure(Error error,String code) { this.error=error; this.code=code; }
    }
    private Failure statusFailure;
    private Screen screen;
    private boolean interrupted,initialized;
    static ViewModelProvider.Factory factory(UniSpaceRepository repository) {
        return new ViewModelProvider.Factory() {
            @Override public <T extends ViewModel> T create(Class<T> type,androidx.lifecycle.viewmodel.CreationExtras extras) {
                SavedStateHandle handle=androidx.lifecycle.SavedStateHandleSupport.createSavedStateHandle(extras);
                return type.cast(new UniSpaceViewModel(handle,repository,Executors.newSingleThreadExecutor(),
                        new Handler(Looper.getMainLooper())::post));
            }
        };
    }
    UniSpaceViewModel(SavedStateHandle saved,UniSpaceRepository repository,ExecutorService worker,Executor main) {
        this.saved=saved; this.repository=repository; this.worker=worker; this.main=main;
        navigation=UniSpaceNavigation.restore(saved.get("unispace.navigation"));
        initialized=saved.contains("unispace.navigation");
        accountUser=repository.userId(); accountSignedIn=repository.signedIn();
        Number previousOwner=saved.get("unispace.owner");
        if(previousOwner!=null && (previousOwner.longValue()!=accountUser || !accountSignedIn)) navigation.clearProtected();
        interrupted=Boolean.TRUE.equals(saved.get("unispace.pending"));
        saved.set("unispace.pending",false);
    }
    LiveData<Boolean> loading() { return loading; }
    LiveData<Completion> completions() { return completion; }
    boolean isBusy() { return foregroundId!=0; }
    boolean backgroundLoading() { return backgroundId!=0; }
    boolean initialized() { return initialized; }
    boolean consumeInterrupted() { boolean value=interrupted; interrupted=false; return value; }
    boolean hasWorkOrResult() { Completion value=completion.getValue(); return isBusy() || backgroundLoading() || (value!=null&&value.id>consumedId); }
    Screen screen() { syncSession(); return screen; }
    boolean syncSession() {
        if(accountUser==repository.userId() && accountSignedIn==repository.signedIn())return false;
        accountUser=repository.userId(); accountSignedIn=repository.signedIn();
        invalidateAccess(); navigation.clearProtected(); saveNavigation(); return true;
    }
    void saveNavigation() { initialized=true; saved.set("unispace.navigation",navigation.serialize()); saved.set("unispace.owner",repository.userId()); }
    boolean take(Completion value) { if(value.id<=consumedId) return false; consumedId=value.id; return true; }
    Failure statusFailure() { return statusFailure; }
    void reportFailure(Error error,String code) { statusFailure=new Failure(error,code); }
    void backgroundRecovered() {
        if(statusFailure!=null && (statusFailure.error==Error.NETWORK || statusFailure.error==Error.DATA)) statusFailure=null;
    }
    boolean unchanged(Completion value) { return value.background && screen!=null && screen.matches(value); }
    void rememberScreen(Completion value) { screen=new Screen(value.command,value.data); saveNavigation(); }
    void invalidateAccess() { accessRevision++; screen=null; statusFailure=null; }
    long submit(UniSpaceCommand command,boolean background) {
        if(cleared || isBusy() || (background&&backgroundLoading())) return -1;
        saveNavigation();
        long id=++nextId;
        if(background) backgroundId=id;
        else { foregroundId=id; viewRevision++; statusFailure=null; loading.setValue(true); saved.set("unispace.pending",true); }
        long access=accessRevision,view=viewRevision,owner=repository.userId();
        boolean signedIn=repository.signedIn();
        String key=navigation.key();
        worker.execute(()->{
            Object data=null; Error error=null; String code=null;
            try { data=repository.execute(command); }
            catch(UniSpaceApi.ApiException failure) { error=Error.API; code=failure.code; }
            catch(UniSpaceRepository.ImageException failure) { error=Error.IMAGE; }
            catch(IOException failure) { error=Error.NETWORK; }
            catch(JSONException failure) { error=Error.DATA; }
            catch(RuntimeException failure) { error=Error.UNKNOWN; }
            Completion result=new Completion(id,command,background,signedIn,access,view,key,data,error,code);
            main.execute(()->{
                if(cleared) return;
                if(background) { if(backgroundId==id) backgroundId=0; }
                else { if(foregroundId==id) foregroundId=0; loading.setValue(false); saved.set("unispace.pending",false); }
                Error rejected=null;
                if(repository.signedIn()!=signedIn || repository.userId()!=owner) { rejected=Error.SESSION_CHANGED; syncSession(); }
                else if(access!=accessRevision || (background && (view!=viewRevision || !key.equals(navigation.key())))) rejected=Error.INVALIDATED;
                Completion delivered=rejected==null?result:new Completion(id,command,background,signedIn,access,view,key,null,rejected,null);
                if(rejected==null && command.mutation() && result.error==null) screen=null;
                completion.setValue(delivered);
            });
        });
        return id;
    }
    @Override protected void onCleared() { cleared=true; worker.shutdownNow(); screen=null; }
}
