package vn.edu.course.helloworld;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatImageView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

/** Shows only the photo already loaded under the current user's access rights. */
final class ProfilePhotoViewer {
    private static final java.util.WeakHashMap<AppCompatActivity, Long> closedAt = new java.util.WeakHashMap<>();
    private ProfilePhotoViewer() { }

    static boolean justClosed(AppCompatActivity activity) {
        Long time = closedAt.get(activity);
        return time != null && android.os.SystemClock.uptimeMillis() - time < 500;
    }

    static void bind(AppCompatActivity activity, NetworkImageView source, int description) {
        PhotoViewerViewModel state = new androidx.lifecycle.ViewModelProvider(activity).get(PhotoViewerViewModel.class);
        activity.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onStart(LifecycleOwner owner) {
                if (state.bitmap != null && state.description == description) {
                    show(activity, new BitmapDrawable(activity.getResources(), state.bitmap), description);
                }
            }
        });
        source.setContentDescription(activity.getString(description));
        source.setOnClickListener(v -> {
            if (!(source.getDrawable() instanceof BitmapDrawable) || activity.isFinishing()) return;
            show(activity, (BitmapDrawable) source.getDrawable(), description);
        });
    }

    private static void show(AppCompatActivity activity, BitmapDrawable photo, int description) {
        PhotoViewerViewModel state = new androidx.lifecycle.ViewModelProvider(activity).get(PhotoViewerViewModel.class);
        state.bitmap = photo.getBitmap();
        state.description = description;
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar) {
            @Override public void dismiss() {
                // Record before removing the window; onDismiss is posted later.
                closedAt.put(activity, android.os.SystemClock.uptimeMillis());
                super.dismiss();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            androidx.core.graphics.Insets bars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        LinearLayout toolbar = new LinearLayout(activity);
        toolbar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = new TextView(activity);
        title.setText(description);
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        int padding = (int) (16 * activity.getResources().getDisplayMetrics().density);
        title.setPadding(padding, padding / 2, padding, padding / 2);
        Button close = button(activity, R.string.action_close);
        close.setOnClickListener(v -> dialog.dismiss());
        toolbar.addView(close);
        toolbar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(toolbar);
        ZoomImage image = new ZoomImage(activity);
        // A new drawable shares the immutable bitmap, but not the thumbnail's bounds.
        image.setImageBitmap(photo.getBitmap());
        image.viewport = state;
        image.setContentDescription(activity.getString(description));
        root.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView hint = new TextView(activity);
        hint.setText(R.string.profile_photo_hint);
        hint.setTextColor(Color.WHITE);
        hint.setGravity(android.view.Gravity.CENTER);
        hint.setPadding(padding, padding / 2, padding, padding / 2);
        root.addView(hint);
        LinearLayout controls = new LinearLayout(activity);
        for (int label : new int[]{R.string.profile_photo_zoom_out, R.string.profile_photo_zoom_in}) {
            Button control = button(activity, label);
            control.setOnClickListener(v -> image.zoom(label == R.string.profile_photo_zoom_in ? 1.5f : 1 / 1.5f,
                    image.getWidth() / 2f, image.getHeight() / 2f));
            controls.addView(control, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(controls);
        dialog.setContentView(root);
        DefaultLifecycleObserver observer = new DefaultLifecycleObserver() {
            @Override public void onStop(LifecycleOwner owner) {
                if (activity.isChangingConfigurations()) image.captureViewport();
                else state.clear();
                dialog.dismiss();
            }
        };
        activity.getLifecycle().addObserver(observer);
        dialog.setOnDismissListener(d -> {
            if (!activity.isChangingConfigurations()) state.clear();
            activity.getLifecycle().removeObserver(observer);
            image.setImageDrawable(null);
        });
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
            window.setStatusBarColor(Color.BLACK);
            window.setNavigationBarColor(Color.BLACK);
            window.getDecorView().setSystemUiVisibility(0);
        }
        ViewCompat.requestApplyInsets(root);
    }

    private static Button button(Context context, int label) {
        Button button = new Button(context);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setBackgroundTintList(ColorStateList.valueOf(Color.rgb(40, 40, 40)));
        button.setMinHeight((int) (48 * context.getResources().getDisplayMetrics().density));
        return button;
    }

    private static final class ZoomImage extends AppCompatImageView {
        private final Matrix transform = new Matrix();
        private final RectF bounds = new RectF();
        private final ScaleGestureDetector pinch;
        private final GestureDetector gestures;
        private float zoom = 1;
        private PhotoViewerViewModel viewport;
        void captureViewport() {
            if (viewport == null || getDrawable() == null) return;
            Matrix inverse = new Matrix();
            if (!transform.invert(inverse)) return;
            float[] center = {getWidth() / 2f, getHeight() / 2f};
            inverse.mapPoints(center);
            viewport.zoom = zoom;
            viewport.centerX = center[0] / getDrawable().getIntrinsicWidth();
            viewport.centerY = center[1] / getDrawable().getIntrinsicHeight();
        }

        ZoomImage(Context context) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            setClickable(true);
            pinch = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(ScaleGestureDetector detector) {
                    zoom(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                    return true;
                }
            });
            gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) { return performClick(); }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    zoom(zoom > 1.01f ? 1 / zoom : 2.5f, e.getX(), e.getY());
                    return true;
                }
                @Override public boolean onScroll(MotionEvent first, MotionEvent current, float dx, float dy) {
                    if (!pinch.isInProgress() && zoom > 1) {
                        transform.postTranslate(-dx, -dy);
                        constrain();
                    }
                    return true;
                }
            });
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (getDrawable() == null || w <= 0 || h <= 0) return;
            zoom = 1;
            transform.setRectToRect(new RectF(0, 0, getDrawable().getIntrinsicWidth(),
                    getDrawable().getIntrinsicHeight()), new RectF(0, 0, w, h), Matrix.ScaleToFit.CENTER);
            if (viewport != null) {
                zoom = viewport.zoom;
                transform.postScale(zoom, zoom, w / 2f, h / 2f);
                float[] center = {viewport.centerX * getDrawable().getIntrinsicWidth(),
                        viewport.centerY * getDrawable().getIntrinsicHeight()};
                transform.mapPoints(center);
                transform.postTranslate(w / 2f - center[0], h / 2f - center[1]);
            }
            constrain();
        }

        void zoom(float factor, float x, float y) {
            if (getDrawable() == null) return;
            float next = Math.max(1, Math.min(5, zoom * factor));
            transform.postScale(next / zoom, next / zoom, x, y);
            zoom = next;
            constrain();
        }

        private void constrain() {
            if (getDrawable() == null) return;
            bounds.set(0, 0, getDrawable().getIntrinsicWidth(), getDrawable().getIntrinsicHeight());
            transform.mapRect(bounds);
            float dx = bounds.width() <= getWidth() ? getWidth() / 2f - bounds.centerX()
                    : bounds.left > 0 ? -bounds.left : bounds.right < getWidth() ? getWidth() - bounds.right : 0;
            float dy = bounds.height() <= getHeight() ? getHeight() / 2f - bounds.centerY()
                    : bounds.top > 0 ? -bounds.top : bounds.bottom < getHeight() ? getHeight() - bounds.bottom : 0;
            transform.postTranslate(dx, dy);
            setImageMatrix(transform);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            pinch.onTouchEvent(event);
            gestures.onTouchEvent(event);
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
