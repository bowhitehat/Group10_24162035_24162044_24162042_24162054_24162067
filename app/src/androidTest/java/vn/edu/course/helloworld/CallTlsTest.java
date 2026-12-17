package vn.edu.course.helloworld;

import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.Assume;
import java.net.URL;
import javax.net.ssl.HttpsURLConnection;
import static org.junit.Assert.assertEquals;

public class CallTlsTest {
    @Test public void debugDeviceTrustsLocalCallPage() throws Exception {
        // Only run against a configured demo server, never depend on a LAN endpoint in CI.
        Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("checkLanTls")));
        URL api = new URL(UiUtils.apiUrl(InstrumentationRegistry.getInstrumentation().getTargetContext()));
        URL page = new URL("https", api.getHost(), api.getPort() == 3000 ? 3443 : api.getPort(), "/web/call.html");
        HttpsURLConnection connection = (HttpsURLConnection) page.openConnection();
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(6000);
        connection.setReadTimeout(6000);
        try {
            assertEquals(200, connection.getResponseCode());
        } finally {
            connection.disconnect();
        }
    }
}
