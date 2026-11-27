package vn.edu.course.helloworld;

import android.app.Application;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.google.android.gms.common.moduleinstall.InstallStatusListener;
import com.google.android.gms.common.moduleinstall.ModuleInstall;
import com.google.android.gms.common.moduleinstall.ModuleInstallClient;
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest;
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenter;
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Keeps selected photos and work across rotation; never uploads the user's photo. */
public final class StickerMakerViewModel extends AndroidViewModel {
    enum Phase { IDLE, READING, DOWNLOADING, PROCESSING, READY, ERROR, SAVING, SAVED }

    static final class State {
        final Phase phase;
        final Bitmap original;
        final Bitmap result;
        final int message;
        final String savedId;
        final boolean outline;

        State(Phase phase, Bitmap original, Bitmap result, int message, String savedId, boolean outline) {
            this.phase = phase; this.original = original; this.result = result;
            this.message = message; this.savedId = savedId; this.outline = outline;
        }

        boolean busy() { return phase == Phase.READING || phase == Phase.DOWNLOADING
                || phase == Phase.PROCESSING || phase == Phase.SAVING; }
    }

    private final MutableLiveData<State> state = new MutableLiveData<>(
            new State(Phase.IDLE, null, null, R.string.sticker_intro, null, true));
    private final ExecutorService images = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final SubjectSegmenter segmenter;
    private final ModuleInstallClient modules;
    private InstallStatusListener installListener;
    private Runnable timeout;
    private Bitmap original, cutout, result;
    private long owner;
    private int generation;
    private int startedGeneration = -1;
    private boolean busy, cleared, outline = true;

    public StickerMakerViewModel(@NonNull Application app) {
        super(app);
        segmenter = SubjectSegmentation.getClient(new SubjectSegmenterOptions.Builder().enableForegroundBitmap().build());
        modules = ModuleInstall.getClient(app);
    }

    LiveData<State> state() { return state; }
    void setOwner(long owner) { if (this.owner == 0) this.owner = owner; }

    private boolean active(int request) { return !cleared && generation == request; }
    private void emit(Phase phase, int message) {
        state.setValue(new State(phase, original, result, message, null, outline));
    }

    void choose(Uri uri) {
        if (busy || cleared) return;
        busy = true;
        int request = ++generation;
        original = cutout = result = null;
        emit(Phase.READING, R.string.sticker_reading);
        images.execute(() -> {
            try {
                Bitmap decoded = StickerBitmapProcessor.decode(getApplication(), uri);
                main.post(() -> {
                    if (!active(request)) return;
                    original = decoded;
                    prepareModel(request);
                });
            } catch (Exception | OutOfMemoryError error) {
                main.post(() -> fail(request, R.string.sticker_bad_image));
            }
        });
    }

    void retry() {
        if (busy || original == null || cleared) return;
        busy = true;
        prepareModel(++generation);
    }

    private void prepareModel(int request) {
        emit(Phase.DOWNLOADING, R.string.sticker_preparing);
        timeout = () -> fail(request, R.string.sticker_model_unavailable);
        main.postDelayed(timeout, 180_000);
        modules.areModulesAvailable(segmenter).addOnSuccessListener(available -> {
            if (!active(request)) return;
            if (available.areModulesAvailable()) { process(request); return; }
            installListener = update -> {
                if (!active(request)) return;
                int installState = update.getInstallState();
                if (installState == ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED) process(request);
                else if (installState == ModuleInstallStatusUpdate.InstallState.STATE_FAILED
                        || installState == ModuleInstallStatusUpdate.InstallState.STATE_CANCELED) {
                    android.util.Log.w("StickerMaker", "Model installation state=" + installState + " error=" + update.getErrorCode());
                    fail(request, R.string.sticker_model_unavailable);
                }
            };
            modules.installModules(ModuleInstallRequest.newBuilder().addApi(segmenter).setListener(installListener).build())
                    .addOnSuccessListener(response -> {
                        if (active(request) && response.areModulesAlreadyInstalled()) process(request);
                    }).addOnFailureListener(error -> modelFailure(request, error));
        }).addOnFailureListener(error -> modelFailure(request, error));
    }

    private void modelFailure(int request, Exception error) {
        android.util.Log.w("StickerMaker", "Model unavailable", error);
        fail(request, R.string.sticker_model_unavailable);
    }

    private void stopWaiting() {
        if (timeout != null) main.removeCallbacks(timeout);
        timeout = null;
        if (installListener != null) modules.unregisterListener(installListener);
        installListener = null;
    }

    private void process(int request) {
        if (!active(request) || startedGeneration == request) return;
        startedGeneration = request;
        if (installListener != null) modules.unregisterListener(installListener);
        installListener = null;
        emit(Phase.PROCESSING, R.string.sticker_processing);
        segmenter.process(InputImage.fromBitmap(original, 0)).addOnSuccessListener(segmentation -> {
            if (!active(request)) return;
            Bitmap foreground = segmentation.getForegroundBitmap();
            if (foreground == null) { fail(request, R.string.sticker_no_subject); return; }
            images.execute(() -> {
                try {
                    Bitmap base = StickerBitmapProcessor.prepare(foreground, false);
                    Bitmap finished = outline ? StickerBitmapProcessor.prepare(base, true) : base;
                    main.post(() -> {
                        if (!active(request)) return;
                        stopWaiting();
                        cutout = base; result = finished; busy = false;
                        emit(Phase.READY, R.string.sticker_ready);
                    });
                } catch (IllegalArgumentException noSubject) {
                    main.post(() -> fail(request, R.string.sticker_no_subject));
                } catch (OutOfMemoryError memory) {
                    main.post(() -> fail(request, R.string.sticker_bad_image));
                }
            });
        }).addOnFailureListener(error -> {
            android.util.Log.w("StickerMaker", "Segmentation failed", error);
            fail(request, R.string.sticker_processing_failed);
        });
    }

    void setOutline(boolean enabled) {
        if (busy || cutout == null || enabled == outline) return;
        outline = enabled;
        busy = true;
        int request = ++generation;
        emit(Phase.PROCESSING, R.string.sticker_processing);
        images.execute(() -> {
            try {
                Bitmap finished = enabled ? StickerBitmapProcessor.prepare(cutout, true) : cutout;
                main.post(() -> {
                    if (!active(request)) return;
                    result = finished; busy = false; emit(Phase.READY, R.string.sticker_ready);
                });
            } catch (Exception | OutOfMemoryError error) { main.post(() -> fail(request, R.string.sticker_bad_image)); }
        });
    }

    void save() {
        if (busy || result == null || cleared) return;
        busy = true;
        int request = ++generation;
        emit(Phase.SAVING, R.string.sticker_saving);
        images.execute(() -> {
            try {
                if (owner != LocalStickerStore.currentOwner(getApplication())) throw new IllegalStateException("OWNER_CHANGED");
                String id = new LocalStickerStore(getApplication(), owner).save(result);
                main.post(() -> {
                    if (!active(request)) return;
                    busy = false;
                    state.setValue(new State(Phase.SAVED, original, result, R.string.sticker_saved, id, outline));
                });
            } catch (Exception error) {
                int message = "STICKER_LIMIT".equals(error.getMessage()) ? R.string.sticker_limit
                        : "OWNER_CHANGED".equals(error.getMessage()) ? R.string.sticker_session_changed : R.string.sticker_save_failed;
                main.post(() -> fail(request, message));
            }
        });
    }

    private void fail(int request, int message) {
        if (!active(request)) return;
        stopWaiting(); generation++; busy = false;
        emit(Phase.ERROR, message);
    }

    @Override protected void onCleared() {
        cleared = true; generation++; stopWaiting(); segmenter.close(); images.shutdown();
    }
}
