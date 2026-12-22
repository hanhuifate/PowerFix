package com.operit.powerfix;

import android.app.KeyguardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

final class SettingsObserver {
    private final Context context;
    private final Runnable onChecked;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ContentObserver observer;

    SettingsObserver(Context context) {
        this(context, null);
    }

    SettingsObserver(Context context, Runnable onChecked) {
        this.context = context;
        this.onChecked = onChecked;
    }

    private boolean canObserve() {
        return Maintenance.isEnabled(context) && PowerFixSettings.hasPermission(context)
                && context.getSystemService(PowerManager.class).isInteractive()
                && !context.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    boolean update() {
        if (!canObserve()) {
            stop();
            return false;
        }
        if (observer != null) {
            return true;
        }
        observer = new ContentObserver(handler) {
            @Override
            public void onChange(boolean selfChange) {
                if (observer == this && canObserve()) {
                    PowerFixSettings.checkObservedSettings(context, PowerFixSettings.OBSERVE_SOURCE);
                    if (onChecked != null) {
                        onChecked.run();
                    }
                }
            }
        };
        ContentResolver resolver = context.getContentResolver();
        try {
            resolver.registerContentObserver(Settings.Secure.getUriFor(PowerFixSettings.VOICE_SERVICE),
                    false, observer);
            resolver.registerContentObserver(Settings.Global.getUriFor(PowerFixSettings.POWER_BUTTON),
                    false, observer);
            if (PowerFixSettings.isHyperOs()) {
                try {
                    resolver.registerContentObserver(Settings.System.getUriFor(PowerFixSettings.XIAOAI_KEY),
                            false, observer);
                    resolver.registerContentObserver(Settings.Secure.getUriFor("assistant"), false, observer);
                } catch (SecurityException restricted) {
                    Log.w(PowerFixSettings.TAG, "step=xiaoai_key result=OBSERVE_RESTRICTED");
                }
            }
        } catch (RuntimeException error) {
            stop();
            Log.e(PowerFixSettings.TAG, "[reset] " + PowerFixSettings.OBSERVE_SOURCE
                    + " step=register result=FAILED", error);
            return false;
        }
        return true;
    }

    void stop() {
        ContentObserver registered = observer;
        observer = null;
        if (registered != null) {
            context.getContentResolver().unregisterContentObserver(registered);
        }
        handler.removeCallbacksAndMessages(null);
    }
}
