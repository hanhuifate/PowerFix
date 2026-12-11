package com.operit.powerfix;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.UserManager;
import android.util.Log;

public final class PollingService extends Service {
    private static final String ENABLED = "polling_enabled";
    private static final String CHANNEL = "powerfix_guard";
    private static final int NOTIFICATION_ID = 42;
    private static final long INTERVAL_MS = 8000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::runPoll;
    private PowerManager power;
    private KeyguardManager keyguard;
    private boolean registered;
    private boolean polling;
    private int round;

    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                pausePolling();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                updatePolling();
            } else if (Intent.ACTION_USER_PRESENT.equals(action)) {
                String source = PowerFixSettings.broadcastSource(action);
                Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=begin source=screen_receiver");
                updatePolling();
                Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=end source=screen_receiver");
            }
        }
    };

    private static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("powerfix_preferences", Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context context) {
        return preferences(context).getBoolean(ENABLED, true);
    }

    static synchronized void setEnabled(Context context, boolean enabled) {
        // This preference is owned by the UI and boot receiver process.
        preferences(context).edit().putBoolean(ENABLED, enabled).apply();
        if (enabled) {
            ensureRunning(context, PowerFixSettings.RESUME_SOURCE);
        } else {
            context.stopService(new Intent(context, PollingService.class));
        }
    }

    @SuppressWarnings("deprecation") // Android keeps this API available for the calling app's own services.
    static synchronized void ensureRunning(Context context, String source) {
        if (!isEnabled(context) || !PowerFixSettings.hasPermission(context)
                || !context.getSystemService(UserManager.class).isUserUnlocked()) {
            return;
        }
        Intent request = new Intent(context, PollingService.class);
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(Integer.MAX_VALUE)) {
                if (PollingService.class.getName().equals(service.service.getClassName()) && service.started) {
                    return;
                }
            }
            if (Build.VERSION.SDK_INT >= 26) {
                context.startForegroundService(request);
            } else {
                context.startService(request);
            }
        } catch (IllegalStateException | SecurityException error) {
            Log.w(PowerFixSettings.TAG, "[reset] " + source
                    + " step=start_guard result=BLOCKED " + error.getClass().getSimpleName());
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        power = getSystemService(PowerManager.class);
        keyguard = getSystemService(KeyguardManager.class);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!registered) {
            startForeground(NOTIFICATION_ID, notification());
            IntentFilter events = new IntentFilter(Intent.ACTION_SCREEN_ON);
            events.addAction(Intent.ACTION_SCREEN_OFF);
            events.addAction(Intent.ACTION_USER_PRESENT);
            if (Build.VERSION.SDK_INT >= 33) {
                // All three actions are protected; USER_PRESENT is sent by System UI on some ROMs.
                registerReceiver(screenReceiver, events, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(screenReceiver, events);
            }
            registered = true;
        }
        updatePolling();
        return START_STICKY;
    }

    private Notification notification() {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(CHANNEL, "PowerFix 亮屏守护",
                    NotificationManager.IMPORTANCE_MIN);
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableVibration(false);
            manager.createNotificationChannel(channel);
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this).setPriority(Notification.PRIORITY_MIN);
        }
        return builder.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("PowerFix").setContentText("守护中")
                .setOngoing(true).setOnlyAlertOnce(true).setDefaults(0).build();
    }

    private boolean canPoll() {
        return power.isInteractive() && !keyguard.isKeyguardLocked();
    }

    private void updatePolling() {
        if (!canPoll()) {
            pausePolling();
        } else if (!polling) {
            polling = true;
            round = 0;
            handler.post(poll);
        }
    }

    private void pausePolling() {
        polling = false;
        handler.removeCallbacksAndMessages(null);
    }

    private void runPoll() {
        if (!polling) {
            return;
        }
        try {
            if (!canPoll()) {
                pausePolling();
                return;
            }
            round++;
            boolean heartbeat = round == 1 || round % 10 == 0;
            PowerFixSettings.poll(this, heartbeat);
        } catch (RuntimeException error) {
            Log.e(PowerFixSettings.TAG, "[reset] " + PowerFixSettings.POLL_SOURCE
                    + " step=verify result=FAILED", error);
        } finally {
            if (polling) {
                handler.postDelayed(poll, INTERVAL_MS);
            }
        }
    }

    @Override
    public void onDestroy() {
        pausePolling();
        if (registered) {
            unregisterReceiver(screenReceiver);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
