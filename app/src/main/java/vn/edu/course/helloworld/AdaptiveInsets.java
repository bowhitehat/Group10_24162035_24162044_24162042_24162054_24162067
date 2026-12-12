package vn.edu.course.helloworld;

import android.graphics.Rect;
import android.view.View;
import androidx.activity.ComponentActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.util.Consumer;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter;
import androidx.window.layout.DisplayFeature;
import androidx.window.layout.FoldingFeature;
import androidx.window.layout.WindowInfoTracker;
import androidx.window.layout.WindowLayoutInfo;

/** Insets for the actual Activity pane. Continuous forms/chat never cross an occluding hinge. */
final class AdaptiveInsets {
    private AdaptiveInsets() { }
    static void observe(ComponentActivity activity, View root) {
        WindowInfoTrackerCallbackAdapter tracker=new WindowInfoTrackerCallbackAdapter(
                WindowInfoTracker.getOrCreate(activity));
        Consumer<WindowLayoutInfo> listener=info->{
            Rect separating=null;
            for(DisplayFeature feature:info.getDisplayFeatures()) {
                if(feature instanceof FoldingFeature && ((FoldingFeature)feature).isSeparating()) {
                    separating=new Rect(feature.getBounds()); break;
                }
            }
            root.setTag(R.id.adaptive_hinge,separating);
            ViewCompat.requestApplyInsets(root);
        };
        activity.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            @Override public void onStart(LifecycleOwner owner) {
                tracker.addWindowLayoutInfoListener(activity, ContextCompat.getMainExecutor(activity),listener);
            }
            @Override public void onStop(LifecycleOwner owner) { tracker.removeWindowLayoutInfoListener(listener); }
        });
    }
    static Insets safe(View root, Insets bars) {
        Object tag=root.getTag(R.id.adaptive_hinge);
        if(!(tag instanceof Rect) || root.getWidth()==0 || root.getHeight()==0) return bars;
        Rect hinge=new Rect((Rect)tag);
        int[] location=new int[2]; root.getLocationInWindow(location);
        hinge.offset(-location[0],-location[1]);
        int left=bars.left,top=bars.top,right=bars.right,bottom=bars.bottom;
        // A hinge already outside an embedded pane must not add padding again.
        if(hinge.height()>=root.getHeight()/2 && hinge.left>left && hinge.right<root.getWidth()-right) {
            if(hinge.left-left>=root.getWidth()-right-hinge.right) right=root.getWidth()-hinge.left;
            else left=hinge.right;
        } else if(hinge.width()>=root.getWidth()/2 && hinge.top>top && hinge.bottom<root.getHeight()-bottom) {
            if(hinge.top-top>=root.getHeight()-bottom-hinge.bottom) bottom=root.getHeight()-hinge.top;
            else top=hinge.bottom;
        }
        return Insets.of(left,top,right,bottom);
    }
}
