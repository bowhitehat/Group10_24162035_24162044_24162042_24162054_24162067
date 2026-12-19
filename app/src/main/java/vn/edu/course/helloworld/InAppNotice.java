package vn.edu.course.helloworld;

import android.app.Activity;
import com.google.android.material.snackbar.Snackbar;

/** Feedback remains inside the current screen, including in dark mode. */
final class InAppNotice {
    static final int LENGTH_SHORT = Snackbar.LENGTH_SHORT;
    static final int LENGTH_LONG = Snackbar.LENGTH_LONG;
    static Snackbar makeText(Activity activity, int text, int duration) {
        return makeText(activity, activity.getText(text), duration);
    }
    static Snackbar makeText(Activity activity, CharSequence text, int duration) {
        return Snackbar.make(activity.findViewById(android.R.id.content),
                text == null ? activity.getString(R.string.backend_unavailable) : text, duration)
                .setBackgroundTint(activity.getColor(R.color.zolo_surface))
                .setTextColor(activity.getColor(R.color.zolo_text));
    }
}
