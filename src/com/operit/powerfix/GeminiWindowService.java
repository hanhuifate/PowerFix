package com.operit.powerfix;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import java.util.HashSet;
import java.util.Set;

public final class GeminiWindowService extends AccessibilityService {
    private final Set<Integer> geminiWindows = new HashSet<>();
    private volatile int generation;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (Build.VERSION.SDK_INT < 28 || !PowerFixSettings.isHyperOs()) {
            return;
        }
        int window = event.getWindowId();
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && window >= 0 && isGeminiWindow(event)) {
            geminiWindows.add(window);
            generation++;
        } else if (event.getEventType() == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && (event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0
                && geminiWindows.remove(window) && geminiWindows.isEmpty()) {
            int closed = ++generation;
            PowerFixSettings.WORKER.execute(() -> {
                try {
                    if (closed == generation && PowerFixSettings.hasPermission(this)
                            && PowerFixSettings.googleIsSelected(this)) {
                        PowerFixSettings.rebindGoogle(getApplicationContext());
                    }
                } catch (RuntimeException error) {
                    Log.w("PowerFix", "Could not reset the Gemini session after window removal", error);
                }
            });
        }
    }

    private static boolean isGeminiWindow(AccessibilityEvent event) {
        CharSequence activity = event.getClassName();
        CharSequence owner = event.getPackageName();
        if (activity == null || owner == null || !PowerFixSettings.GOOGLE_PACKAGE.contentEquals(owner)) {
            return false;
        }
        String name = activity.toString();
        return name.endsWith(".robin.ui.floaty.activity.FloatyActivity")
                || name.endsWith(".robin.main.MainActivity");
    }

    @Override
    public void onInterrupt() {
        geminiWindows.clear();
        generation++;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        onInterrupt();
        return super.onUnbind(intent);
    }
}
