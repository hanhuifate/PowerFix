package com.operit.powerfix;

import android.accessibilityservice.AccessibilityService;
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
    private SharedPreferences preferences;
    private boolean watchingScreen;

    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (preferences, key) -> {
        if (Maintenance.ENABLED.equals(key)) {
            updateWatch();
            check(SOURCE);
        }
    };

    private final BroadcastReceiver screenEvents = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                observer.stop();
            } else if ((Intent.ACTION_SCREEN_ON.equals(action) || Intent.ACTION_USER_PRESENT.equals(action))
                    && observer.update()) {
                check("trigger=accessibility action=" + action);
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
        updateWatch();
        check(SOURCE);
        try {
            Maintenance.updateAlarm(this);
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

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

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
