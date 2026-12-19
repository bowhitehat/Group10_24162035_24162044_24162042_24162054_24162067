package vn.edu.course.helloworld;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.recyclerview.widget.RecyclerView;
import org.junit.Test;
import static org.junit.Assert.*;

public class OfflineConversationDeviceTest {
    @Test public void cachedListSurvivesUnavailableBackendAndRecreation() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("offlineDemo")));
        android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ZoloApi api = ZoloApi.get(context);
        long account = ChatCacheRepository.accountIdFromToken(api.getAccessToken());
        int cached = ChatDatabase.get(context).chatCacheDao().listedConversationIds(account).size();
        try (android.database.Cursor cursor = ChatDatabase.get(context).getOpenHelper().getReadableDatabase()
                .query("SELECT COUNT(*), COUNT(DISTINCT conversationId) FROM messages WHERE accountId = ?", new Object[]{account})) {
            cursor.moveToFirst();
            System.out.println("Offline diagnostics: account=" + account + ", conversations=" + cached
                    + ", cachedMessages=" + cursor.getLong(0) + ", chatsWithMessages=" + cursor.getLong(1)
                    + ", historyLocked=" + HistoryPinState.locked(context, api.getAccessToken()));
        }
        assertTrue("Previously synchronized Room rows must exist", cached >= 100);
        try (ActivityScenario<ConversationListActivity> scenario = ActivityScenario.launch(ConversationListActivity.newIntent(context))) {
            assertRows(scenario, cached);
            scenario.recreate();
            assertRows(scenario, cached);
        }
        assertEquals(cached, ChatDatabase.get(context).chatCacheDao().listedConversationIds(account).size());
    }
    private void assertRows(ActivityScenario<ConversationListActivity> scenario, int expected) throws Exception {
        int[] count = {0};
        for (int attempt = 0; attempt < 20 && count[0] != expected; attempt++) {
            Thread.sleep(200);
            scenario.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.convListRecycler);
                count[0] = list.getAdapter().getItemCount();
            });
        }
        assertEquals("Room must render without waiting for network", expected, count[0]);
    }
}
