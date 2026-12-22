package com.operit.powerfix;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.UUID;

/** The waiting notification needs no live process. Only submitting a request starts this service. */
public final class PairingService extends Service {
    private static final String CHANNEL = "local_pairing";
    private static final int ID = 2601;
    private static final String LOCAL = "com.operit.powerfix.LOCAL";
    private static final String REPLY = "com.operit.powerfix.REPLY";
    private static final String CODE = "pair_code";
    private static final long MAX_WAIT = 10 * 60_000L;
    private PairingSetup setup;

    private static SharedPreferences ticket(Context c) {
        return c.getSharedPreferences("pending_pairing", Context.MODE_PRIVATE);
    }

    static boolean allowed(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (!nm.areNotificationsEnabled()) return false;
        NotificationChannel channel = nm.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static Notification.Builder notice(Context c, String title, String text) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "无线调试配对",
                NotificationManager.IMPORTANCE_DEFAULT);
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
        nm.createNotificationChannel(channel);
        Intent open = new Intent(c, BootActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_pair)
                .setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setOnlyAlertOnce(true).setLocalOnly(true)
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setAllowSystemGeneratedContextualActions(false);
    }

    static void prompt(Context c, boolean relay, int port, int connect) {
        prompt(c, relay, port, connect, null);
    }

    private static void prompt(Context c, boolean relay, int port, int connect, String hint) {
        String token = UUID.randomUUID().toString();
        // Only a one-use request description survives process death, never the code.
        ticket(c).edit().clear().putString("token", token).putBoolean("relay", relay)
                .putInt("port", port).putInt("connect", connect)
                .putInt("boot", Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1))
                .putLong("time", SystemClock.elapsedRealtime()).apply();
        Intent request = new Intent(c, Reply.class).setAction(REPLY)
                .setData(Uri.fromParts("powerfix", token, null));
        int flags = PendingIntent.FLAG_ONE_SHOT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent send = PendingIntent.getBroadcast(c, 0, request, flags);
        String label = "输入配对码";
        Notification.Action.Builder action = new Notification.Action.Builder(
                (android.graphics.drawable.Icon) null, label, send).setAllowGeneratedReplies(false);
        RemoteInput input = new RemoteInput.Builder(CODE).setLabel("六位配对码")
                .setAllowFreeFormInput(true).build();
        action.addRemoteInput(input).setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY);
        if (Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
        String title = relay ? "设置电源键和小爱转接" : "设置电源键";
        String body = "保留系统配对弹窗，在此输入六位码。发送后自动应用。";
        Notification n = notice(c, title, hint == null ? body : hint)
                .addAction(action.build()).setTimeoutAfter(MAX_WAIT).build();
        c.getSystemService(NotificationManager.class).notify(ID, n);
    }

    static void dismiss(Context c) {
        ticket(c).edit().clear().apply();
        c.getSystemService(NotificationManager.class).cancel(ID);
    }

    // Only the non-exported service's private in-app action accepts these extras.
    static void start(Context c, boolean relay, String code, int port, int connect) {
        if (PairingSetup.get(c).running()) return;
        dismiss(c);
        c.startForegroundService(new Intent(c, PairingService.class).setAction(LOCAL)
                .putExtra("relay", relay).putExtra(CODE, code)
                .putExtra("port", port).putExtra("connect", connect));
    }

    static String parseCode(CharSequence input) {
        if (input == null || input.length() > 32) return null;
        String code = input.toString().trim();
        return code.matches("[0-9]{6}") ? code : null;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    public static final class Reply extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            if (!REPLY.equals(intent.getAction()) || PairingSetup.get(context).running()) return;
            SharedPreferences prefs = ticket(context);
            String token = prefs.getString("token", null);
            long age = SystemClock.elapsedRealtime() - prefs.getLong("time", -MAX_WAIT);
            if (token == null || !Uri.fromParts("powerfix", token, null).equals(intent.getData())
                    || age < 0 || age >= MAX_WAIT || prefs.getInt("boot", -1)
                    != Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1)
                    || context.getSystemService(KeyguardManager.class).isDeviceLocked()) return;
            boolean relay = prefs.getBoolean("relay", false);
            int port = prefs.getInt("port", 0);
            int connect = prefs.getInt("connect", 0);
            prefs.edit().clear().apply();
            Bundle reply = RemoteInput.getResultsFromIntent(intent);
            String code = parseCode(reply == null ? null : reply.getCharSequence(CODE));
            if (code == null) {
                prompt(context, relay, port, connect, "请只输入弹窗中的六位数字。");
                return;
            }
            try {
                start(context, relay, code, port, connect);
            } catch (IllegalStateException | SecurityException denied) {
                context.getSystemService(NotificationManager.class).notify(ID,
                        notice(context, "系统限制后台连接", "请回到 PowerFix 使用手动输入。")
                                .setAutoCancel(true).setTimeoutAfter(60_000).build());
            }
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        setup = PairingSetup.get(this);
        if (setup.running()) return START_NOT_STICKY;
        if (intent == null || !LOCAL.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        boolean relay = intent.getBooleanExtra("relay", false);
        int port = intent.getIntExtra("port", 0);
        int connect = intent.getIntExtra("connect", 0);
        String code = intent.getStringExtra(CODE);
        Notification.Builder active = notice(this, relay ? "正在设置电源键和小爱转接" : "正在设置电源键",
                PairingPanel.wirelessOff(this) ? "请打开无线调试，随后自动应用。" : "连接完成后会自动应用。").setOngoing(true);
        if (Build.VERSION.SDK_INT >= 31) {
            active.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        startForeground(ID, active.build());
        setup.setRelay(relay);
        setup.setServiceListener(this::changed);
        setup.start(code, port, connect);
        return START_NOT_STICKY;
    }

    private void changed() {
        if (setup.running()) return;
        setup.setServiceListener(null);
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (allowed(this)) {
            Notification result = notice(this, setup.failed() ? "操作未完成" : "PowerFix", setup.status())
                    .setAutoCancel(true).setTimeoutAfter(60_000).build();
            getSystemService(NotificationManager.class).notify(ID, result);
        }
        stopSelf();
    }

    @Override public void onDestroy() {
        if (setup != null) {
            setup.setServiceListener(null);
            if (setup.running()) setup.cancel("连接已中断，请重试。");
        }
        super.onDestroy();
    }
}
