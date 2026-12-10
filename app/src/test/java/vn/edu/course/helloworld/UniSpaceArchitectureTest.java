package vn.edu.course.helloworld;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.SavedStateHandle;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import static org.junit.Assert.*;

public class UniSpaceArchitectureTest {
    private UniSpaceViewModel model;
    private SavedStateHandle saved;
    private QueueExecutor worker;
    private final List<String> calls=new ArrayList<>();
    private final Map<String,Object> responses=new HashMap<>();
    private JSONObject receivedBody;
    private IOException ioFailure;
    private boolean invalidJson,runtimeFailure,signedIn=true;
    private long owner=7;
    private UniSpaceRepository repository;
    @Before public void prepare() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            public void executeOnDiskIO(Runnable task){task.run();}
            public void postToMainThread(Runnable task){task.run();}
            public boolean isMainThread(){return true;}
        });
        repository=new UniSpaceRepository((method,path,body)->{
            calls.add(method+" "+path); receivedBody=body;
            if(ioFailure!=null)throw ioFailure;
            if(invalidJson)throw new JSONException("invalid");
            if(runtimeFailure)throw new IllegalStateException("unexpected");
            return responses.getOrDefault(method+" "+path,new JSONObject());
        },()->"Minh",uri->"data:image/png;base64,AA==",new UniSpaceRepository.Session(){
            public boolean signedIn(){return signedIn;}
            public long userId(){return owner;}
        });
        replace(new SavedStateHandle());
    }
    private void replace(SavedStateHandle handle) {
        if(model!=null)model.onCleared();
        saved=handle; worker=new QueueExecutor();
        model=new UniSpaceViewModel(saved,repository,worker,Runnable::run);
    }
    private Map<String,Object> snapshot() {
        Map<String,Object> values=new HashMap<>();
        for(String key:saved.keys())values.put(key,saved.get(key));
        return values;
    }
    @After public void finish(){model.onCleared();ArchTaskExecutor.getInstance().setDelegate(null);}
    private UniSpaceViewModel.Completion result(){return model.completions().getValue();}

    @Test public void mutationCopiesFormBeforeWorkerRunsAndRejectsDoubleTap() throws Exception {
        JSONObject body=new JSONObject().put("name","Original");
        long id=model.submit(UniSpaceCommand.request("PATCH","/42",body),false);
        body.put("name","Changed");
        assertTrue(model.isBusy()); assertTrue(model.loading().getValue());
        assertEquals(-1,model.submit(UniSpaceCommand.request("PATCH","/42",body),false));
        assertTrue(calls.isEmpty());
        worker.drain();
        assertEquals(List.of("PATCH /42"),calls); assertEquals("Original",receivedBody.getString("name"));
        assertEquals(id,result().id); assertFalse(model.isBusy()); assertFalse(model.loading().getValue());
    }
    @Test public void completionCanBeConsumedOnceByRecreatedUiWithoutRepeatingWrite() {
        model.submit(UniSpaceCommand.request("POST","/42/channels",null),false);
        worker.drain();
        assertTrue(model.hasWorkOrResult()); assertTrue(model.take(result())); assertFalse(model.take(result()));
        assertFalse(model.hasWorkOrResult()); assertEquals(1,calls.size());
    }
    @Test public void lastScreenIsDefensiveAndAvailableWithoutASecondFetch() throws Exception {
        responses.put("GET /42",new JSONObject().put("id",42).put("name","Team"));
        responses.put("GET ",new JSONArray());
        model.navigation.spaceId=42; model.navigation.selectedTab=2;
        model.submit(UniSpaceCommand.detail(42),false); worker.drain(); model.rememberScreen(result()); model.take(result());
        JSONObject copy=(JSONObject)model.screen().data();
        copy.getJSONObject("space").put("name","Mutated View");
        assertEquals("Team",((JSONObject)model.screen().data()).getJSONObject("space").getString("name"));
        assertEquals(2,model.navigation.selectedTab); assertFalse(model.hasWorkOrResult()); assertEquals(2,calls.size());
    }
    @Test public void savedNavigationRetainsFiltersPaginationIconAndInviteWithoutServerData() {
        UniSpaceNavigation n=model.navigation;
        n.spaceId=42;n.selectedTab=3;n.memberRoleId=12;n.memberQuery="bao";n.channelQuery="study";n.spaceQuery="project";
        n.viewingJoinRequests=true;n.joinReviewSpaceId=42;n.joinRequestsBefore=99;n.joinRequestsAll=true;
        n.viewingMemberInvitations=true;n.memberInvitationsBefore=88;n.viewingAudit=true;
        n.iconEditSpaceId=42;n.pendingIconUri="content://test/icon";n.pendingInvite="invitation-token";
        model.saveNavigation();Map<String,Object> values=snapshot();replace(new SavedStateHandle(values));n=model.navigation;
        assertEquals(42,n.spaceId);assertEquals(3,n.selectedTab);assertEquals(12,n.memberRoleId);
        assertEquals("bao",n.memberQuery);assertEquals("study",n.channelQuery);assertEquals("project",n.spaceQuery);
        assertTrue(n.viewingJoinRequests);assertTrue(n.viewingMemberInvitations);assertTrue(n.viewingAudit);
        assertEquals(99,n.joinRequestsBefore);assertEquals(88,n.memberInvitationsBefore);assertTrue(n.joinRequestsAll);
        assertEquals(42,n.joinReviewSpaceId);assertEquals("content://test/icon",n.pendingIconUri);assertEquals(42,n.iconEditSpaceId);
        assertEquals("invitation-token",n.pendingInvite);assertFalse(values.containsKey("unispace.screen"));assertTrue(calls.isEmpty());
    }
    @Test public void processRestoreDoesNotReplayAnInterruptedMutation() {
        model.navigation.spaceId=42;
        model.submit(UniSpaceCommand.request("POST","/42/channels",null),false);
        Map<String,Object> values=snapshot();
        assertEquals(true,values.get("unispace.pending"));
        replace(new SavedStateHandle(values));
        assertTrue(model.consumeInterrupted()); assertFalse(model.consumeInterrupted());
        assertFalse(model.isBusy());assertFalse(model.hasWorkOrResult());assertEquals(42,model.navigation.spaceId);
        worker.drain();assertTrue(calls.isEmpty());
    }
    @Test public void accessRevocationDiscardsInflightResponseAndClearsCache() throws Exception {
        model.navigation.spaceId=42;model.submit(UniSpaceCommand.detail(42),false);
        model.invalidateAccess();worker.drain();
        assertEquals(UniSpaceViewModel.Error.INVALIDATED,result().error);assertNull(result().data);
        assertNull(model.screen());assertFalse(model.isBusy());
    }
    @Test public void changedAccountRejectsOldResponseAndProtectedNavigation() {
        model.navigation.spaceId=42;model.navigation.memberQuery="Private name";
        model.submit(UniSpaceCommand.detail(42),false);owner=8;worker.drain();
        assertEquals(UniSpaceViewModel.Error.SESSION_CHANGED,result().error);
        assertNull(result().data);assertEquals(0,model.navigation.spaceId);assertEquals("",model.navigation.memberQuery);
    }
    @Test public void logoutDropsCachedDataEvenWithoutAnotherRequest() {
        model.submit(UniSpaceCommand.detail(42),false);worker.drain();model.rememberScreen(result());
        signedIn=false;assertNull(model.screen());assertEquals(0,model.navigation.spaceId);
    }
    @Test public void restoredNavigationBelongsToTheSavedAccount() {
        model.navigation.spaceId=42;model.saveNavigation();Map<String,Object> values=snapshot();
        owner=8;replace(new SavedStateHandle(values));assertEquals(0,model.navigation.spaceId);assertNull(model.screen());
    }
    @Test public void staleBackgroundResponseCannotReplaceAnotherTab() {
        model.navigation.spaceId=42;model.submit(UniSpaceCommand.detail(42),true);
        model.navigation.selectedTab=2;worker.drain();
        assertEquals(UniSpaceViewModel.Error.INVALIDATED,result().error);assertFalse(model.backgroundLoading());
    }
    @Test public void newerForegroundRequestSupersedesBackgroundRead() {
        model.submit(UniSpaceCommand.detail(42),true);
        model.submit(UniSpaceCommand.list(),false);
        worker.runNext();assertEquals(UniSpaceViewModel.Error.INVALIDATED,result().error);
        worker.runNext();assertNull(result().error);assertEquals(UniSpaceCommand.Kind.LIST,result().command.kind);
    }
    @Test public void unchangedRealtimeDataDoesNotNeedAnotherRender() {
        model.submit(UniSpaceCommand.detail(42),false);worker.drain();model.rememberScreen(result());model.take(result());
        model.submit(UniSpaceCommand.detail(42),true);worker.drain();
        assertTrue(model.unchanged(result()));assertFalse(model.backgroundLoading());assertFalse(model.isBusy());
    }
    @Test public void serverErrorKeepsItsStableCodeAndReleasesBusyState() {
        ioFailure=new UniSpaceApi.ApiException(409,"ROLE_IN_USE","server message");
        model.submit(UniSpaceCommand.request("DELETE","/42/roles/5",null),false);worker.drain();
        assertEquals(UniSpaceViewModel.Error.API,result().error);assertEquals("ROLE_IN_USE",result().code);assertFalse(model.isBusy());
    }
    @Test public void networkAndInvalidDataFailuresReleaseBusyState() {
        ioFailure=new IOException("offline");model.submit(UniSpaceCommand.list(),false);worker.drain();
        assertEquals(UniSpaceViewModel.Error.NETWORK,result().error);assertFalse(model.isBusy());
        ioFailure=null;invalidJson=true;model.submit(UniSpaceCommand.list(),false);worker.drain();
        assertEquals(UniSpaceViewModel.Error.DATA,result().error);assertFalse(model.isBusy());
    }
    @Test public void unexpectedTransportFailureDoesNotLeaveControlsPermanentlyBusy() {
        runtimeFailure=true;model.submit(UniSpaceCommand.list(),false);worker.drain();
        assertEquals(UniSpaceViewModel.Error.UNKNOWN,result().error);assertFalse(model.isBusy());
    }
    @Test public void clearedViewModelCancelsQueuedWorkAndDoesNotDeliverToOldUi() {
        model.submit(UniSpaceCommand.list(),false);model.onCleared();worker.drain();
        assertTrue(worker.isShutdown());assertTrue(calls.isEmpty());assertNull(result());
        assertEquals(-1,model.submit(UniSpaceCommand.list(),false));
    }
    @Test public void repositoryPreservesSharedSpaceAndChannelAccessContracts() throws Exception {
        responses.put("GET ",new JSONArray());repository.execute(UniSpaceCommand.list());
        assertEquals(List.of("GET ","GET /member-invitations"),calls);calls.clear();
        repository.execute(UniSpaceCommand.channelPolicy(42,9));
        assertEquals(List.of("GET /42","GET /42/channels/9/access"),calls);calls.clear();
        repository.execute(UniSpaceCommand.audit(42,77));assertEquals(List.of("GET /42/audit?limit=20&before=77"),calls);
        calls.clear();repository.execute(UniSpaceCommand.joinRequests(42,77,false));
        assertEquals(List.of("GET /42/join-requests?status=PENDING&before=77"),calls);
    }
    @Test public void imageReadIsDataOnlyAndHasItsOwnFailureCategory() throws Exception {
        Object data=repository.execute(UniSpaceCommand.icon(42,"content://image"));
        assertTrue(((JSONObject)data).getString("dataUrl").startsWith("data:image/"));
        UniSpaceRepository badImages=new UniSpaceRepository((m,p,b)->null,()->"",uri->{throw new IOException("bad image");},
                new UniSpaceRepository.Session(){public boolean signedIn(){return true;}public long userId(){return 7;}});
        model.onCleared();worker=new QueueExecutor();
        model=new UniSpaceViewModel(saved,badImages,worker,Runnable::run);
        model.submit(UniSpaceCommand.icon(42,"content://bad"),false);worker.drain();
        assertEquals(UniSpaceViewModel.Error.IMAGE,result().error);assertFalse(model.isBusy());
    }
    @Test public void realtimeRecoveryKeepsMutationErrorsUntilUserRetries() {
        model.reportFailure(UniSpaceViewModel.Error.API,"CHANNEL_NAME_EXISTS");
        model.backgroundRecovered();
        assertEquals("CHANNEL_NAME_EXISTS",model.statusFailure().code);
        model.submit(UniSpaceCommand.detail(42),false);
        assertNull(model.statusFailure());worker.drain();
        model.reportFailure(UniSpaceViewModel.Error.NETWORK,null);
        model.backgroundRecovered();assertNull(model.statusFailure());
    }
    private static final class QueueExecutor extends AbstractExecutorService {
        final Deque<Runnable> tasks=new ArrayDeque<>();boolean stopped;
        public void execute(Runnable task){if(stopped)throw new java.util.concurrent.RejectedExecutionException();tasks.add(task);}
        void runNext(){tasks.remove().run();}
        void drain(){while(!tasks.isEmpty())runNext();}
        public void shutdown(){stopped=true;}
        public List<Runnable> shutdownNow(){stopped=true;List<Runnable> remaining=new ArrayList<>(tasks);tasks.clear();return remaining;}
        public boolean isShutdown(){return stopped;}
        public boolean isTerminated(){return stopped;}
        public boolean awaitTermination(long timeout,TimeUnit unit){return stopped;}
    }
}
