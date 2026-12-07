package vn.edu.course.helloworld;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Instrumentation;
import android.net.http.SslError;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public class LanCallTlsTest {
    @Test
    public void debugWebViewLoadsCallPageOverVerifiedTls() throws Exception {
        String url = InstrumentationRegistry.getArguments().getString("zoloLanCallUrl");
        assumeTrue(url != null && url.startsWith("https://"));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        AtomicReference<WebView> webView = new AtomicReference<>();
        AtomicReference<String> result = new AtomicReference<>();
        CountDownLatch finished = new CountDownLatch(1);
        instrumentation.runOnMainSync(() -> {
            WebView view = new WebView(instrumentation.getTargetContext());
            webView.set(view);
            view.setWebViewClient(new WebViewClient() {
                @Override
                public void onReceivedSslError(WebView page, SslErrorHandler handler, SslError error) {
                    handler.cancel();
                    result.compareAndSet(null, "Certificate error " + error.getPrimaryError());
                    finished.countDown();
                }

                @Override
                public void onReceivedError(WebView page, WebResourceRequest request, WebResourceError error) {
                    if (!request.isForMainFrame()) return;
                    result.compareAndSet(null, error.getDescription().toString());
                    finished.countDown();
                }

                @Override
                public void onPageFinished(WebView page, String loadedUrl) {
                    if (!url.equals(loadedUrl)) return;
                    result.compareAndSet(null, page.getTitle());
                    finished.countDown();
                }
            });
            view.loadUrl(url);
        });
        try {
            assertTrue("The call page did not finish loading", finished.await(25, TimeUnit.SECONDS));
            assertEquals("Zolo Call", result.get());
        } finally {
            instrumentation.runOnMainSync(() -> webView.get().destroy());
        }
    }
}
