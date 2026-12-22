package com.operit.powerfix;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Restore an opted-in relay with an already paired local identity. */
public final class RelayRestore extends JobService {
    private static final int JOB = 2701;
    private static final String ENABLED = "relay_enabled";
    private static final String STARTED = "relay_started";
    private static final String ATTEMPTS = "relay_attempts";
    private static final String SESSION = "relay_session";
    private static final int MAX_TRIES = 3;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WirelessAdbSetup connection;
    private FutureTask<Void> task;
    private JobParameters current;
    private static volatile boolean restoring;
    private boolean temporary;

    static boolean enabled(Context context) {
        return Maintenance.preferences(context).getBoolean(ENABLED, false);
    }

    private static String session(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1)
                + ":" + context.getApplicationInfo().sourceDir;
    }

    static void remember(Context context) {
        Maintenance.preferences(context).edit().putBoolean(ENABLED, true)
                .putString(STARTED, session(context)).remove(ATTEMPTS).apply();
    }

    static void waitForDetector(Context context) {
        Maintenance.preferences(context).edit().putBoolean(ENABLED, true)
                .remove(STARTED).remove(ATTEMPTS).apply();
        schedule(context);
    }

    static void cancelJob(Context context) {
        context.getSystemService(JobScheduler.class).cancel(JOB);
        TemporaryWireless.close(context);
    }

    static void disable(Context context) {
        SharedPreferences.Editor e = Maintenance.preferences(context).edit().putBoolean(ENABLED, false)
                .remove(STARTED).remove(ATTEMPTS);
        TemporaryWireless.clearOption(e);
        e.apply();
        cancelJob(context);
        XiaoAiRelay.requestStop();
    }

    static boolean needsStart(boolean enabled, boolean unlocked, boolean paired,
                              boolean granted, boolean started, int attempts) {
        return enabled && unlocked && paired && granted && !started && attempts < MAX_TRIES;
    }

    private static int attempts(Context context) {
        SharedPreferences prefs = Maintenance.preferences(context);
        return session(context).equals(prefs.getString(SESSION, "")) ? prefs.getInt(ATTEMPTS, 0) : 0;
    }

    private static boolean eligible(Context c) {
        if (!XiaoAiRelay.supported() || !enabled(c)
                || !c.getSystemService(UserManager.class).isUserUnlocked()) return false;
        return needsStart(true, true, AdbIdentity.saved(c), PowerFixSettings.hasPermission(c),
                session(c).equals(Maintenance.preferences(c).getString(STARTED, "")), attempts(c));
    }

    static synchronized void schedule(Context c) {
        TemporaryWireless.recover(c);
        if (restoring || !eligible(c)) return;
        if (XiaoAiRelay.voiceEnabled(c)) DetectorBinding.onUnlock(c);
        JobScheduler jobs = c.getSystemService(JobScheduler.class);
        boolean off = PairingPanel.wirelessOff(c);
        boolean automatic = off && TemporaryWireless.due(c);
        boolean waiting = off && !automatic;
        JobInfo existing = jobs.getPendingJob(JOB);
        if (existing != null && (existing.getTriggerContentUris() != null) == waiting
                && (existing.getRequiredNetwork() != null) == automatic) return;
        JobInfo.Builder job = new JobInfo.Builder(JOB, new ComponentName(c, RelayRestore.class));
        if (automatic) {
            job.setRequiredNetwork(new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build());
            job.setMinimumLatency(1500);
        } else if (waiting) {
            job.addTriggerContentUri(new JobInfo.TriggerContentUri(
                    Settings.Global.getUriFor("adb_wifi_enabled"), 0))
                    .setTriggerContentUpdateDelay(1000).setTriggerContentMaxDelay(3000);
        } else {
            job.setMinimumLatency(attempts(c) == 0 ? 1500 : 15_000);
        }
        int result = jobs.schedule(job.build());
        Log.i(PowerFixSettings.TAG, "trigger=relay_restore step=schedule result="
                + (result == JobScheduler.RESULT_SUCCESS ? (automatic ? "AUTO_WIFI" :
                waiting ? "WAIT_DEBUG" : "QUEUED") : "FAILED"));
    }

    @Override public boolean onStartJob(JobParameters params) {
        TemporaryWireless.recover(this);
        if (restoring || !eligible(this) || PairingSetup.get(this).running()) return false;
        boolean needsOpen = PairingPanel.wirelessOff(this);
        if (needsOpen && (params.getNetwork() == null || !TemporaryWireless.due(this))) {
            main.postDelayed(() -> schedule(this), 1000);
            return false;
        }
        int attempt = attempts(this) + 1;
        Maintenance.preferences(this).edit().putString(SESSION, session(this)).putInt(ATTEMPTS, attempt).apply();
        current = params;
        restoring = true;
        temporary = needsOpen;
        WirelessAdbSetup request = new WirelessAdbSetup(true, true);
        connection = request;
        task = new FutureTask<>(() -> {
            WirelessAdbSetup.Selection result = null;
            try {
                if (XiaoAiRelay.canStart(this)
                        && (!needsOpen || TemporaryWireless.open(this, params.getNetwork(), request))) {
                    request.checkActive();
                    result = request.authorize(this, null, 0, 0, stage -> {});
                }
            } catch (Exception error) {
                WirelessAdbSetup.log("restore", error.getClass().getSimpleName());
            } finally {
                if (needsOpen) TemporaryWireless.release(this, request);
            }
            WirelessAdbSetup.Selection outcome = result;
            main.post(() -> finish(params, outcome));
        }, null);
        main.postDelayed(timeout, TimeUnit.SECONDS.toMillis(needsOpen ? 25 : 32));
        new Thread(task, "PowerFix-Restore").start();
        return true;
    }

    private final Runnable timeout = () -> {
        if (current == null) return;
        connection.cancel();
        task.cancel(true);
        finish(current, null);
    };

    private void finish(JobParameters params, WirelessAdbSetup.Selection outcome) {
        if (params != current) return;
        main.removeCallbacks(timeout);
        if (temporary) TemporaryWireless.release(this, connection);
        current = null;
        connection = null;
        task = null;
        boolean started = outcome == WirelessAdbSetup.Selection.RELAY
                || outcome == WirelessAdbSetup.Selection.WAITING_DETECTOR;
        if (outcome == WirelessAdbSetup.Selection.RELAY && enabled(this)) remember(this);
        if (started && !enabled(this)) XiaoAiRelay.requestStop();
        restoring = false;
        WirelessAdbSetup.log("restore", outcome == null ? "UNAVAILABLE" : outcome.name());
        jobFinished(params, false);
        if ((outcome == null || outcome == WirelessAdbSetup.Selection.WAITING_DETECTOR)
                && enabled(this)) main.postDelayed(() -> schedule(this), 1000);
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (current != params) return false;
        main.removeCallbacks(timeout);
        current = null;
        connection.cancel();
        if (temporary) TemporaryWireless.release(this, connection);
        task.cancel(true);
        connection = null;
        task = null;
        restoring = false;
        return eligible(this);
    }
}
