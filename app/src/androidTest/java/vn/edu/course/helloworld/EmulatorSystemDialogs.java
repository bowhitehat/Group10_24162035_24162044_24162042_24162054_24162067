package vn.edu.course.helloworld;

import android.app.UiAutomation;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.platform.app.InstrumentationRegistry;

/** Opt-in integration tests only: recover known emulator system-app ANR overlays. */
final class EmulatorSystemDialogs implements AutoCloseable {
    private volatile boolean active = true;
    private final Thread watcher;

    EmulatorSystemDialogs() {
        UiAutomation ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        watcher = new Thread(() -> {
            while (active) {
                try {
                    AccessibilityNodeInfo root = ui.getRootInActiveWindow();
                    if (root != null && "android".contentEquals(root.getPackageName())
                            && (contains(root, "System UI isn't responding") || contains(root, "Digital Wellbeing isn't responding")
                            || contains(root, "Launcher3 isn't responding") || contains(root, "Quickstep isn't responding")
                            || contains(root, "Pixel Launcher isn't responding")
                            || contains(root, "Launcher isn't responding"))) {
                        java.util.List<AccessibilityNodeInfo> buttons = root.findAccessibilityNodeInfosByText("Close app");
                        if (!buttons.isEmpty()) {
                            AccessibilityNodeInfo button = buttons.get(0);
                            while (button != null && !button.isClickable()) button = button.getParent();
                            if (button != null && button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                                Log.w("TV3EmulatorTest", "Dismissed known emulator system-app ANR overlay");
                        }
                    }
                    Thread.sleep(400);
                } catch (InterruptedException stopped) { return; }
                catch (RuntimeException staleWindow) { /* The active window may change between reads. */ }
            }
        }, "tv3-emulator-system-dialogs");
        watcher.setDaemon(true);
        watcher.start();
    }

    private static boolean contains(AccessibilityNodeInfo root, String text) {
        CharSequence value = root.getText();
        if (value != null && value.toString().replace('\u2019', '\'').contains(text)) return true;
        for (int i = 0; i < root.getChildCount(); i++) {
            AccessibilityNodeInfo child = root.getChild(i);
            if (child != null && contains(child, text)) return true;
        }
        return false;
    }

    @Override public void close() {
        active = false;
        watcher.interrupt();
        try { watcher.join(1000); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
    }
}
