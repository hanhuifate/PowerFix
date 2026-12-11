package com.operit.powerfix;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class PairingService extends Service {
    private static final String REPLY = "com.operit.powerfix.PAIRING_REPLY";
    private static final String MANUAL = "com.operit.powerfix.PAIRING_MANUAL";
    private static final String CHANNEL = "powerfix_setup";
    private static final String CODE = "pairing_code";
    private static final String PORT = "pairing_port";
    private static final String TOKEN = "pairing_token";
    private static final String ISSUED = "pairing_issued";
    private static final int PAIRING_NOTIFICATION = 40;
    private static final int WORK_NOTIFICATION = 41;
    private static final long REPLY_TTL_MS = 5 * 60_000;
    private static final long SETUP_TIMEOUT_MS = 75_000;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private WirelessAdbSetup activeSetup;
    private Future<?> task;
    private final Runnable timeout = () -> {
        WirelessAdbSetup.log("deadline", "TIMEOUT");
        cancelActiveSetup();
        finishSetup("配对超时，请重新打开系统配对码弹窗。");
    };

    static SharedPreferences state(Context context) {
        return context.getSharedPreferences("powerfix_setup", MODE_PRIVATE);
    }

    static void setStatus(Context context, String status) {
        state(context).edit().putString("status", status).apply();
    }

    static boolean canNotify(Context context) {
        return (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED)
                && context.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static void showPairingReply(Context context) {
        String token = UUID.randomUUID().toString();
        state(context).edit().putString(TOKEN, token).putLong(ISSUED, SystemClock.elapsedRealtime()).apply();
        Intent reply = new Intent(context, PairingService.class).setAction(REPLY).putExtra(TOKEN, token);
        PendingIntent submit = PendingIntent.getForegroundService(context, PAIRING_NOTIFICATION, reply,
                PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_CANCEL_CURRENT);
        RemoteInput input = new RemoteInput.Builder(CODE).setLabel("六位配对码").build();
        Notification.Action action = new Notification.Action.Builder(
                android.R.drawable.ic_menu_edit, "输入配对码并应用", submit)
                .setAllowGeneratedReplies(false).addRemoteInput(input).build();
        context.getSystemService(NotificationManager.class).notify(PAIRING_NOTIFICATION,
                notification(context, "PowerFix 无线调试配对", "打开系统配对码弹窗，在这条通知里填写六位码。")
                        .addAction(action).setOnlyAlertOnce(true).setTimeoutAfter(REPLY_TTL_MS).build());
    }

    static void startManual(Context context, String code, int port) {
        Intent request = new Intent(context, PairingService.class).setAction(MANUAL)
                .putExtra(CODE, code).putExtra(PORT, port);
        context.startForegroundService(request);
    }

    private static Notification.Builder notification(Context context, String title, String body) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "PowerFix 设置", NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent content = PendingIntent.getActivity(context, 0, new Intent(context, BootActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(body).setStyle(new Notification.BigTextStyle().bigText(body))
                .setContentIntent(content);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (activeSetup != null) {
            WirelessAdbSetup.log("start", "SKIP_IN_PROGRESS");
            return START_NOT_STICKY;
        }
        startForeground(WORK_NOTIFICATION, notification(this, "PowerFix", "正在配对并应用设置…")
                .setOngoing(true).build());
        String code = extractCode(intent);
        if (code == null || !code.matches("[0-9]{6}")) {
            WirelessAdbSetup.log("validate", "FAILED");
            finishSetup("配对码无效或已过期，请重新打开系统配对码弹窗。");
            return START_NOT_STICKY;
        }

        WirelessAdbSetup setup = new WirelessAdbSetup();
        activeSetup = setup;
        int port = intent.getIntExtra(PORT, 0);
        state(this).edit().remove(TOKEN).remove(ISSUED).apply();
        getSystemService(NotificationManager.class).cancel(PAIRING_NOTIFICATION);
        setStatus(this, "正在配对并应用设置…");
        WirelessAdbSetup.log("start", "OK");
        main.postDelayed(timeout, SETUP_TIMEOUT_MS);
        task = worker.submit(() -> runSetup(setup, code, port));
        return START_NOT_STICKY;
    }

    private void runSetup(WirelessAdbSetup setup, String code, int port) {
        String message = "设置未完成。请确认无线调试已开启，用新的配对码重试。";
        try {
            WirelessAdbSetup.Selection selection = setup.authorize(this, code, port);
            setup.checkActive();
            if (selection == WirelessAdbSetup.Selection.ROLE_CONFLICT) {
                message = "系统已经选了其他数字助理，已保留该选择。";
            } else {
                PowerFixSettings.apply(this);
                PollingService.ensureRunning(this, "trigger=pairing action=null");
                switch (selection) {
                    case GOOGLE:
                        message = "已将 Google 设为默认数字助理，并应用电源键设置。";
                        break;
                    case GOOGLE_NOT_INSTALLED:
                        message = "Google 助理服务不可用，已按当前默认助理应用设置。";
                        break;
                    case ROLE_NOT_CHANGED:
                        message = "系统未完成 Google 默认助理切换，已应用当前助理设置。";
                        break;
                    default:
                        message = "授权成功，已按当前默认助理应用设置。";
                }
            }
            WirelessAdbSetup.log("apply", selection.name());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            WirelessAdbSetup.log("setup", "CANCELLED");
        } catch (Exception error) {
            Log.e(PowerFixSettings.TAG, "[adb-setup] step=setup result=FAILED type="
                    + error.getClass().getSimpleName());
            if (PowerFixSettings.hasPermission(this) && PowerFixSettings.wantsGoogle(this)
                    && !PowerFixSettings.googleIsAvailable(this)) {
                message = "PowerFix 已获授权。请先安装或启用 Google 应用，再返回 PowerFix。";
            }
        } finally {
            String result = message;
            main.post(() -> {
                if (activeSetup == setup) {
                    activeSetup = null;
                    task = null;
                    finishSetup(result);
                }
            });
        }
    }

    private String extractCode(Intent intent) {
        if (intent == null) {
            return null;
        }
        if (MANUAL.equals(intent.getAction())) {
            return intent.getStringExtra(CODE);
        }
        if (!REPLY.equals(intent.getAction())) {
            return null;
        }
        SharedPreferences preferences = state(this);
        String expected = preferences.getString(TOKEN, null);
        long age = SystemClock.elapsedRealtime() - preferences.getLong(ISSUED, 0);
        if (expected == null || !expected.equals(intent.getStringExtra(TOKEN)) || age < 0 || age > REPLY_TTL_MS) {
            return null;
        }
        Bundle values = RemoteInput.getResultsFromIntent(intent);
        CharSequence code = values == null ? null : values.getCharSequence(CODE);
        return code == null ? null : code.toString().trim();
    }

    private void finishSetup(String message) {
        main.removeCallbacks(timeout);
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
            setStatus(this, message);
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.cancel(PAIRING_NOTIFICATION);
            state(this).edit().remove(TOKEN).remove(ISSUED).apply();
            if (canNotify(this)) {
                manager.notify(PAIRING_NOTIFICATION, notification(this, "PowerFix", message)
                        .setAutoCancel(true).setTimeoutAfter(60_000).build());
            }
        } finally {
            stopSelf();
            WirelessAdbSetup.log("stop_foreground", "DONE");
        }
    }

    private void cancelActiveSetup() {
        if (activeSetup != null) {
            activeSetup.cancel();
            activeSetup = null;
        }
        if (task != null) {
            task.cancel(true);
            task = null;
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        cancelActiveSetup();
        worker.shutdownNow();
        WirelessAdbSetup.log("destroy", "DONE");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
