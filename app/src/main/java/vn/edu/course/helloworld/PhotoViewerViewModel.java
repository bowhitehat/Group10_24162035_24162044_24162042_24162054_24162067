package vn.edu.course.helloworld;

/** Retains only the already-authorized bitmap and viewport across rotation. */
public class PhotoViewerViewModel extends androidx.lifecycle.ViewModel {
    android.graphics.Bitmap bitmap;
    int description;
    float zoom = 1, centerX = .5f, centerY = .5f;
    void clear() { bitmap = null; description = 0; zoom = 1; centerX = centerY = .5f; }
    @Override protected void onCleared() { clear(); }
}
