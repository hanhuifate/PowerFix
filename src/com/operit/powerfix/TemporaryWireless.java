package com.operit.powerfix;

import android.app.AlarmManager;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

/** Opt-in, one opening per boot. Trust and pairing decisions remain with Android. */
public final class TemporaryWireless extends BroadcastReceiver {
    private static final String AUTO = "auto_relay_wifi";
    private static final String TRIED = "auto_relay_attempted_boot";
    private static final String OWNER = "auto_relay_owned_boot";
    private static final String WIFI_ADB = "adb_wifi_enabled";
    private static WirelessAdbSetup active;

    private static void log(String step, String result) {
        Log.i(PowerFixSettings.TAG, "trigger=relay_restore step=" + step + " result=" + result);
    }

    static boolean optedIn(Context c) {
        return Maintenance.preferences(c).getBoolean(AUTO, false);
    }

    static void configure(Context c, boolean enable) {
        SharedPreferences.Editor e = Maintenance.preferences(c).edit().putBoolean(AUTO, enable);
        if (enable) e.remove(TRIED);
        e.apply();
        RelayRestore.cancelJob(c);
        RelayRestore.schedule(c);
    }

    static void clearOption(SharedPreferences.Editor e) {
        e.remove(AUTO).remove(TRIED);
    }

    private static int boot(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    static boolean due(boolean opted, int currentBoot, int lastAttempt) {
        return opted && currentBoot >= 0 && currentBoot != lastAttempt;
    }

    static boolean due(Context c) {
        return due(optedIn(c), boot(c), Maintenance.preferences(c).getInt(TRIED, -1));
    }

    static boolean mayOpen(int state, boolean unlocked, boolean wifi, boolean developer,
                           boolean wantsVoice, boolean voiceEnabled, boolean eligible) {
        return state == 0 && unlocked && wifi && developer && (!wantsVoice || voiceEnabled) && eligible;
    }

    static boolean owns(int marker, int currentBoot) {
        return currentBoot >= 0 && marker == currentBoot;
    }

    private static int state(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), WIFI_ADB, -1);
    }

    private static PendingIntent alarm(Context c) {
        return PendingIntent.getBroadcast(c, 2902, new Intent(c, TemporaryWireless.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static synchronized boolean busy() { return active != null; }

    // Called only by the restore job on this device, never by the normal pairing flow.
    static synchronized boolean open(Context c, Network network, WirelessAdbSetup request)
            throws InterruptedException {
        request.checkActive();
        if (active != null || network == null || !due(c)) return false;
        SharedPreferences p = Maintenance.preferences(c);
        if (p.contains(OWNER)) return false;
        int id = boot(c);
        try {
            NetworkCapabilities caps = c.getSystemService(ConnectivityManager.class)
                    .getNetworkCapabilities(network);
            boolean wifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
            boolean unlocked = !c.getSystemService(KeyguardManager.class).isKeyguardLocked();
            boolean dev = Settings.Global.getInt(c.getContentResolver(),
                    Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
            // Circle-only and power-only restores do not need either Xiaomi setting.
            boolean wantsVoice = XiaoAiRelay.voiceEnabled(c);
            boolean voice = wantsVoice && Settings.Global.getInt(c.getContentResolver(), "voice_trigger_enabled", 0) == 1
                    && Settings.Secure.getInt(c.getContentResolver(), "global_voice_trigger_enabled", 0) == 1;
            if (!mayOpen(state(c), unlocked, wifi, dev, wantsVoice, voice, RelayRestore.enabled(c)
                    && PowerFixSettings.hasPermission(c) && AdbIdentity.saved(c) && XiaoAiRelay.canStart(c))) {
                log("wifi_guard", "SKIP");
                return false;
            }
            // Persist ownership and arm recovery before the write. No periodic background work.
            if (!p.edit().putInt(TRIED, id).putInt(OWNER, id).commit()) {
                p.edit().remove(OWNER).apply();
                return false;
            }
            c.getSystemService(AlarmManager.class).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 45_000, alarm(c));
            if (state(c) != 0) {
                forget(c);
                return false;
            }
            active = request;
            if (Settings.Global.putInt(c.getContentResolver(), WIFI_ADB, 1) && state(c) == 1) {
                log("wifi_open", "ON");
                return true;
            }
            log("wifi_open", "REFUSED");
        } catch (RuntimeException e) {
            log("wifi_open", e.getClass().getSimpleName());
        }
        if (active != null) close(c);
        else if (p.contains(OWNER)) forget(c);
        return false;
    }

    private static void forget(Context c) {
        if (Maintenance.preferences(c).edit().remove(OWNER).commit()) {
            c.getSystemService(AlarmManager.class).cancel(alarm(c));
        }
    }

    static synchronized void recover(Context c) {
        if (active == null && Maintenance.preferences(c).contains(OWNER)) close(c);
    }

    static synchronized void release(Context c, WirelessAdbSetup request) {
        if (active == request) close(c);
    }

    static synchronized void close(Context c) {
        active = null;
        SharedPreferences p = Maintenance.preferences(c);
        if (!p.contains(OWNER)) return;
        try {
            if (!owns(p.getInt(OWNER, -1), boot(c))) {
                forget(c);
                return;
            }
            int before = state(c);
            if (before == 1) Settings.Global.putInt(c.getContentResolver(), WIFI_ADB, 0);
            if (state(c) == 0) {
                log("wifi_close", before == 0 ? "ALREADY_OFF" : "OFF");
                forget(c);
            } else {
                log("wifi_close", "CHECK_REQUIRED");
            }
        } catch (RuntimeException denied) {
            log("wifi_close", denied.getClass().getSimpleName());
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        log("wifi_cleanup", "ALARM");
        close(context);
    }
}
