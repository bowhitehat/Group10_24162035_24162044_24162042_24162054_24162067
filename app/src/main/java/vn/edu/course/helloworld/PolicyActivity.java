package vn.edu.course.helloworld;

import android.os.Bundle;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

/** Available before authentication and offline; reading never grants consent automatically. */
public class PolicyActivity extends AppCompatActivity {
    @Override protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_policy);
        UiUtils.applyEdgeToEdge(this, findViewById(R.id.policyRoot));
        findViewById(R.id.backButton).setOnClickListener(view -> finish());
    }
}
