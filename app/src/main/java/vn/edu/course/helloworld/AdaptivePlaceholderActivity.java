package vn.edu.course.helloworld;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;

/** Empty expanded inbox pane. It owns no conversation, session, or socket state. */
public final class AdaptivePlaceholderActivity extends AppCompatActivity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_adaptive_placeholder);
    }
}
