package vn.edu.course.helloworld;

import android.os.SystemClock;
import androidx.lifecycle.ViewModel;

/** OTP stays in memory only; rotation must not restart the resend cooldown. */
public class OtpUiViewModel extends ViewModel {
    String demoOtp;
    long resendAt = SystemClock.elapsedRealtime() + 60_000;
    boolean initialized;
    int remaining() {
        return (int) Math.max(0, (resendAt - SystemClock.elapsedRealtime() + 999) / 1000);
    }
    void resetCooldown() { resendAt = SystemClock.elapsedRealtime() + 60_000; }
}
