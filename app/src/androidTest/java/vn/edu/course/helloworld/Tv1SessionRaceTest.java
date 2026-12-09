package vn.edu.course.helloworld;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.lang.reflect.Field;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.*;

/** Isolated client and fake transport: never modifies the user's stored accounts. */
@RunWith(AndroidJUnit4.class)
public class Tv1SessionRaceTest {
    private void field(ZoloApi api, String name, Object value) throws Exception {
        Field f = ZoloApi.class.getDeclaredField(name); f.setAccessible(true); f.set(api, value);
    }

    @Test public void sharedModulesRejectResponsesFromPreviousAccount() throws Exception {
        for (String path : new String[]{"conversations", "spaces", "collaboration/groups"}) {
            java.lang.reflect.Constructor<ZoloApi> constructor = ZoloApi.class.getDeclaredConstructor(android.content.Context.class);
            constructor.setAccessible(true);
            ZoloApi api = constructor.newInstance(InstrumentationRegistry.getInstrumentation().getTargetContext());
            field(api, "credentials", new SecureSessionStore.Credentials("account-a", "refresh-a"));
            CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
            AtomicReference<String> header = new AtomicReference<>();
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
                header.set(chain.request().header("Authorization"));
                entered.countDown();
                try { if (!release.await(5, TimeUnit.SECONDS)) throw new java.io.IOException("Test timeout"); }
                catch (InterruptedException e) { throw new java.io.IOException(e); }
                return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(ResponseBody.create(
                                "{\"success\":true,\"data\":[]}", MediaType.get("application/json"))).build();
            }).build();
            field(api, "client", client);
            ExecutorService executor = Executors.newSingleThreadExecutor();
            try {
                Future<Object> result = executor.submit(() -> api.authenticated("GET", path, null));
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                synchronized (api) {
                    field(api, "credentials", new SecureSessionStore.Credentials("account-b", "refresh-b"));
                    field(api, "sessionEpoch", api.sessionGeneration() + 1);
                }
                release.countDown();
                try { result.get(5, TimeUnit.SECONDS); fail("Old account data must be discarded"); }
                catch (ExecutionException expected) { assertTrue(expected.getCause() instanceof java.io.IOException); }
                assertEquals("Bearer account-a", header.get());
            } finally { release.countDown(); executor.shutdownNow(); client.connectionPool().evictAll(); }
        }
    }
}
