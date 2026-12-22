package com.operit.powerfix;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

public final class AssistantAccessibilityService extends AccessibilityService {
    private static final String SOURCE = "trigger=accessibility action=null";
    private final SettingsObserver observer = new SettingsObserver(this);
    private final WakeFeedback feedback = new WakeFeedback();
    private SharedPreferences preferences;
    private boolean watchingScreen;

    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (preferences, key) -> {
        if (Maintenance.ENABLED.equals(key)) {
            updateWatch();
            check(SOURCE);
        } else if (WakeFeedback.ENABLED.equals(key)) {
            updateFeedback();
        }
    };

    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                observer.stop();
            } else if (Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)
                    || Intent.ACTION_USER_UNLOCKED.equals(action)) {
                if (observer.update()) check("trigger=accessibility action=" + action);
                if (!Intent.ACTION_SCREEN_ON.equals(action)) RelayRestore.schedule(getApplicationContext());
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        if (preferences == null) {
            preferences = Maintenance.preferences(this);
            preferences.registerOnSharedPreferenceChangeListener(listener);
        }
        Log.i(PowerFixSettings.TAG, "[reset] " + SOURCE + " step=connected");
        updateFeedback();
        updateWatch();
        check(SOURCE);
        try {
            Maintenance.updateAlarm(this);
            RelayRestore.schedule(getApplicationContext());
        } catch (RuntimeException error) {
            Log.e(PowerFixSettings.TAG, "[reset] " + SOURCE + " step=schedule result=FAILED", error);
        }
    }

    private void updateWatch() {
        if (!Maintenance.isEnabled(this)) {
            stopWatch();
            return;
        }
        if (!watchingScreen) {
            IntentFilter events = new IntentFilter(Intent.ACTION_SCREEN_ON);
            events.addAction(Intent.ACTION_SCREEN_OFF);
            events.addAction(Intent.ACTION_USER_PRESENT);
            events.addAction(Intent.ACTION_USER_UNLOCKED);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenEvents, events, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(screenEvents, events);
            }
            watchingScreen = true;
        }
        observer.update();
    }

    private void check(String source) {
        if (Maintenance.isEnabled(this) && PowerFixSettings.hasPermission(this)) {
            PowerFixSettings.checkObservedSettings(this, source);
        }
    }

    private void stopWatch() {
        observer.stop();
        if (watchingScreen) {
            unregisterReceiver(screenEvents);
            watchingScreen = false;
        }
    }

    private void updateFeedback() {
        AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) {
            return;
        }
        info.packageNames = new String[]{PowerFixSettings.GOOGLE_PACKAGE};
        info.eventTypes = WakeFeedback.enabled(this) ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED : 0;
        setServiceInfo(info);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        feedback.onWindow(this, event);
    }

    @Override
    public void onInterrupt() { }

    @Override
    public void onDestroy() {
        if (preferences != null) {
            preferences.unregisterOnSharedPreferenceChangeListener(listener);
        }
        stopWatch();
        super.onDestroy();
    }
}
