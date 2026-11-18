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

    public NetworkImageView(Context context) { super(context); }
    public NetworkImageView(Context context, @Nullable AttributeSet attrs) { super(context, attrs); }
    public NetworkImageView(Context context, @Nullable AttributeSet attrs, int style) {
        super(context, attrs, style);
    }

    public void setImageUrl(@Nullable String value) {
        String resolvedUrl = ImageUrlResolver.resolve(value,
                getContext().getString(R.string.zolo_api_url));
        requestedUrl = resolvedUrl;
        setImageDrawable(null);
        setVisibility(View.INVISIBLE);
        if (resolvedUrl == null) return;
        IMAGES.execute(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(resolvedUrl).openConnection();
                connection.setConnectTimeout(5_000);
                connection.setReadTimeout(8_000);
                connection.setRequestProperty("Accept", "image/*");
                try (InputStream stream = connection.getInputStream()) {
                    Bitmap bitmap = BitmapFactory.decodeStream(stream);
                    post(() -> {
                        if (resolvedUrl.equals(requestedUrl) && bitmap != null) {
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
}
