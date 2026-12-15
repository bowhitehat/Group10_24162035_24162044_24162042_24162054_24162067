package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageView;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NetworkImageView extends AppCompatImageView {
    private static final ExecutorService IMAGES = Executors.newFixedThreadPool(3);
    private String requestedUrl;
    private int requestVersion;

    public NetworkImageView(Context context) { super(context); }
    public NetworkImageView(Context context, @Nullable AttributeSet attrs) { super(context, attrs); }
    public NetworkImageView(Context context, @Nullable AttributeSet attrs, int style) {
        super(context, attrs, style);
    }

    public void setImageUrl(@Nullable String value) {
        String resolvedUrl = ImageUrlResolver.resolve(value,
                UiUtils.apiUrl(getContext()));
        requestedUrl = resolvedUrl;
        final int version = ++requestVersion;
        ZoloApi api = ZoloApi.get(getContext());
        final long generation = api.sessionGeneration();
        final boolean authenticated = ImageUrlResolver.isAuthenticatedProfile(resolvedUrl, UiUtils.apiUrl(getContext()));
        final ZoloApi.Session captured = authenticated
                ? api.sessionFor(ChatCacheRepository.accountIdFromToken(api.getAccessToken()), generation) : null;
        setImageDrawable(null);
        setVisibility(View.INVISIBLE);
        if (resolvedUrl == null) return;
        IMAGES.execute(() -> {
            HttpURLConnection connection = null;
            try {
                if (authenticated && captured != null && !api.isSessionCurrent(captured)) return;
                connection = openImage(resolvedUrl, captured);
                if (connection.getResponseCode() == 401 && captured != null) {
                    connection.disconnect();
                    ZoloApi.Session refreshed = api.refreshImageSession(captured);
                    if (refreshed == null) return;
                    connection = openImage(resolvedUrl, refreshed);
                }
                try (InputStream stream = connection.getInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(stream);
                    post(() -> {
                        if (version == requestVersion && resolvedUrl.equals(requestedUrl) && bitmap != null
                                && generation == api.sessionGeneration()) {
                            setImageBitmap(bitmap);
                            setVisibility(View.VISIBLE);
                        }
                    });
                }
            } catch (Exception ignored) {
                // Fallback initials/gradient remain visible when the remote image cannot load.
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    /** Cancel any pending remote preview before displaying a private, unsaved draft. */
    public void setDraftBitmap(Bitmap bitmap) {
        requestVersion++;
        requestedUrl = null;
        setImageBitmap(bitmap);
        setVisibility(bitmap == null ? View.INVISIBLE : View.VISIBLE);
    }

    private HttpURLConnection openImage(String url, @Nullable ZoloApi.Session session) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(5_000);
        connection.setReadTimeout(8_000);
        connection.setInstanceFollowRedirects(false);
        connection.setUseCaches(false);
        connection.setRequestProperty("Accept", "image/*");
        if (session != null) connection.setRequestProperty("Authorization", "Bearer " + session.accessToken());
        return connection;
    }
}
