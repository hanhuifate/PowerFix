package com.operit.powerfix;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Short-lived request to the exported Xiaomi wake-word service, made on the setup worker. */
final class DetectorBinding implements ServiceConnection, AutoCloseable {
    private static final String LAST_BOOT = "native_wake_boot";
    private final Context app;
    private final CountDownLatch completed = new CountDownLatch(1);
    private boolean requested;
    private volatile boolean connected;

    DetectorBinding(Context context) {
        app = context.getApplicationContext();
    }

    // Xiaomi's detector can come up independently of the optional shell relay.
    // Only request initialization for an already enabled and enrolled device.
    static synchronized void onUnlock(Context context) {
        Context app = context.getApplicationContext();
        int boot = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (boot < 0 || Maintenance.preferences(app).getInt(LAST_BOOT, -1) == boot) return;
        Maintenance.preferences(app).edit().putInt(LAST_BOOT, boot).apply();
        PowerFixSettings.WORKER.execute(() -> {
            if (!RelayRestore.enabled(app)) return;
            try (DetectorBinding binding = new DetectorBinding(app)) {
                if (Settings.Global.getInt(app.getContentResolver(), "voice_trigger_enabled", 0) != 1
                        || Settings.Secure.getInt(app.getContentResolver(), "global_voice_trigger_enabled", 0) != 1) {
                    WirelessAdbSetup.log("native_wake", "SWITCH_OFF");
                    return;
                }
                WirelessAdbSetup.log("native_wake", binding.connect() ? "BOUND" : "UNAVAILABLE");
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException blocked) {
                Log.w(PowerFixSettings.TAG, "step=native_wake result=BLOCKED type=" + blocked.getClass().getSimpleName());
            }
        });
    }

    boolean connect() throws InterruptedException {
        // Both callers check the native voice trigger switch before requesting initialization.
        if (!XiaoAiRelay.canStart(app) || !app.getSystemService(UserManager.class).isUserUnlocked()) {
            return false;
        }
        Intent request = new Intent("com.miui.voicetrigger.action.WAKE_WORD_SERVICE")
                .setClassName("com.miui.voicetrigger", "com.miui.voicetrigger.external.WakeWordExternalService");
        requested = true;
        return app.bindService(request, this, Context.BIND_AUTO_CREATE)
                && completed.await(3, TimeUnit.SECONDS) && connected;
    }

    @Override public void onServiceConnected(ComponentName name, IBinder binder) {
        connected = true;
        completed.countDown();
    }

    @Override public void onServiceDisconnected(ComponentName name) {
        connected = false;
        completed.countDown();
    }

    @Override public void onNullBinding(ComponentName name) { completed.countDown(); }
    @Override public void onBindingDied(ComponentName name) { onServiceDisconnected(name); }

    @Override public void close() {
        if (requested) {
            try { app.unbindService(this); } catch (IllegalArgumentException notBound) { }
            requested = false;
        }
    }
}
