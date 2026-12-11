package com.operit.powerfix;

import android.Manifest;
import android.app.AlarmManager;
import android.app.ApplicationExitInfo;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class PowerFixSettings {
    static final String TAG = "PowerFix";
    static final String RESUME_SOURCE = "trigger=resume action=null";
    static final String POLL_SOURCE = "trigger=poll action=null";
    private static final String APPLY_SOURCE = "trigger=apply action=null";
    static final String GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox";
    private static final String GOOGLE_ASSISTANT =
            GOOGLE_PACKAGE + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    private static final ComponentName GOOGLE_COMPONENT =
            ComponentName.unflattenFromString(GOOGLE_ASSISTANT);
    private static final String VOICE_SERVICE = "voice_interaction_service";
    private static final String POWER_BUTTON = "power_button_long_press";
    private static final long SERVICE_SWITCH_DELAY_MS = 2500;
    private static final long RECOVERY_DELAY_MS = 4000;
    private static final String PENDING_REBIND = "pending_voice_service";
    private static final String HANDLED_EXIT = "handled_google_process_exit";
    private static final long SYSTEM_REBIND_INTERVAL_MS = 3000;
    private static boolean rebindInProgress;
    private static long lastSystemRebind = -SYSTEM_REBIND_INTERVAL_MS;
    static final ScheduledThreadPoolExecutor WORKER = new ScheduledThreadPoolExecutor(1,
            task -> new Thread(task, "PowerFix-Settings"));

    static {
        WORKER.setKeepAliveTime(5, TimeUnit.SECONDS);
        WORKER.allowCoreThreadTimeOut(true);
    }

    static boolean hasPermission(Context context) {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canChooseDefault(Context context) {
        UserManager userManager = context.getSystemService(UserManager.class);
        return userManager != null && userManager.isSystemUser();
    }

    static boolean googleIsAvailable(Context context) {
        try {
            ServiceInfo service = context.getPackageManager().getServiceInfo(
                    GOOGLE_COMPONENT, 0);
            return service.enabled && service.applicationInfo.enabled
                    && Manifest.permission.BIND_VOICE_INTERACTION.equals(service.permission);
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    static boolean isHyperOs() {
        String manufacturer = Build.MANUFACTURER;
        return ("Xiaomi".equalsIgnoreCase(manufacturer)
                || "Redmi".equalsIgnoreCase(manufacturer)
                || "POCO".equalsIgnoreCase(manufacturer))
                && (Build.VERSION.INCREMENTAL.startsWith("OS")
                || Build.VERSION.INCREMENTAL.startsWith("V816."));
    }

    private static boolean isGoogleComponent(String value) {
        return value != null && GOOGLE_COMPONENT.equals(ComponentName.unflattenFromString(value));
    }

    static boolean googleIsSelected(Context context) {
        return isGoogleComponent(Settings.Secure.getString(context.getContentResolver(), "assistant"));
    }

    static boolean isUnsetOrXiaomiAssistant(String value) {
        if (value == null || value.trim().isEmpty()) {
            return true;
        }
        String name = value.trim();
        int separator = name.indexOf('/');
        if (separator >= 0) {
            name = name.substring(0, separator);
        }
        return "com.miui.voiceassist".equals(name) || "com.xiaomi.voiceassistant".equals(name);
    }

    static boolean wantsGoogle(Context context) {
        return isUnsetOrXiaomiAssistant(Settings.Secure.getString(context.getContentResolver(), "assistant"));
    }

    static boolean allowsSelectingGoogle(Context context) {
        String selected = Settings.Secure.getString(context.getContentResolver(), "assistant");
        return isUnsetOrXiaomiAssistant(selected)
                || (selected != null && selected.startsWith(GOOGLE_PACKAGE + "/"));
    }

    static boolean syncAfterGoogleRoleSet(Context context) {
        ContentResolver resolver = context.getContentResolver();
        String current = Settings.Secure.getString(resolver, "assistant");
        if (!isUnsetOrXiaomiAssistant(current)) {
            return current != null && current.startsWith(GOOGLE_PACKAGE + "/");
        }
        if (!Settings.Secure.putString(resolver, "assistant", GOOGLE_ASSISTANT)
                || !GOOGLE_ASSISTANT.equals(Settings.Secure.getString(resolver, "assistant"))) {
            throw new IllegalStateException("系统没有保存 Google 的默认助理组件。");
        }
        return true;
    }

    static synchronized void apply(Context context) {
        if (!hasPermission(context)) {
            throw new IllegalStateException("PowerFix 还没有系统设置写入权限。");
        }
        if (rebindInProgress) {
            throw new IllegalStateException("正在恢复助理设置，请稍等几秒。");
        }
        ContentResolver resolver = context.getContentResolver();
        ensurePowerButton(resolver, APPLY_SOURCE);
        recoverPendingRebind(context, APPLY_SOURCE);
        String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
        writeTarget(resolver, current, resolveTargetService(context), APPLY_SOURCE);
    }

    static void poll(Context context, boolean heartbeat) {
        ContentResolver resolver = context.getContentResolver();
        try {
            if (isEmpty(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
                repairEmptyVoiceService(context, resolver);
            }
        } catch (RuntimeException error) {
            Log.e(TAG, "[reset] " + POLL_SOURCE + " step=fix result=FAILED", error);
        }
        try {
            String value = Settings.Global.getString(resolver, POWER_BUTTON);
            if (!"5".equals(value)) {
                ensurePowerButton(resolver, POLL_SOURCE);
            }
        } catch (RuntimeException error) {
            Log.e(TAG, "[reset] " + POLL_SOURCE + " step=power_button result=FAILED", error);
        }
        if (heartbeat) {
            Log.d(TAG, "[reset] " + POLL_SOURCE + " step=verify result=CHECKED");
        }
    }

    private static void repairEmptyVoiceService(Context context, ContentResolver resolver) {
        // Polling is in its own process. A confirmed v1.9 rebind may temporarily own the blank value.
        FileLock lock = tryVoiceLock(context, POLL_SOURCE);
        if (lock == null) {
            return;
        }
        try {
            String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
            if (!isEmpty(current)) {
                return;
            }
            String target = resolveTargetService(context);
            if (!Settings.Secure.putString(resolver, VOICE_SERVICE, target)
                    || !target.equals(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
                throw new IllegalStateException("系统没有保留语音助手服务设置。");
            }
            log(POLL_SOURCE, "fix", current, target, "FIXED");
        } finally {
            releaseVoiceLock(lock, POLL_SOURCE);
        }
    }

    private static String resolveTargetService(Context context) {
        ContentResolver resolver = context.getContentResolver();
        String selectedAssistant = Settings.Secure.getString(resolver, "assistant");
        if (isComponent(selectedAssistant)) {
            return selectedAssistant;
        }
        if (!isEmpty(selectedAssistant) || !googleIsAvailable(context)) {
            throw new IllegalStateException("请先在系统设置中选择可用的数字助理。");
        }
        return GOOGLE_ASSISTANT;
    }

    private static void ensurePowerButton(ContentResolver resolver, String source) {
        String original = Settings.Global.getString(resolver, POWER_BUTTON);
        if ("5".equals(original)) {
            log(source, "power_button", original, "5", "OK");
            return;
        }
        if (!Settings.Global.putString(resolver, POWER_BUTTON, "5")
                || !"5".equals(Settings.Global.getString(resolver, POWER_BUTTON))) {
            throw new IllegalStateException("系统没有保留长按电源键设置。");
        }
        log(source, "power_button", original, "5", "FIXED");
    }

    private static void writeTarget(ContentResolver resolver, String original, String target, String source) {
        if (target.equals(original)) {
            log(source, "verify", original, target, "OK_ALREADY_SET");
        } else if (!writeBackVerified(resolver, original, target, source)
                && !writeBackVerified(resolver, original, resolveRetryTarget(resolver, target), source)) {
            throw new IllegalStateException("系统没有保留语音助手服务设置。");
        }
    }

    private static String resolveRetryTarget(ContentResolver resolver, String fallback) {
        String currentAssistant = Settings.Secure.getString(resolver, "assistant");
        return isComponent(currentAssistant) ? currentAssistant : fallback;
    }

    static boolean isMaintenanceAction(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action) || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || Intent.ACTION_USER_UNLOCKED.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
    }

    static String broadcastSource(String action) {
        String trigger;
        if (Intent.ACTION_USER_PRESENT.equals(action) || Intent.ACTION_USER_UNLOCKED.equals(action)) {
            trigger = "unlock";
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            trigger = "install";
        } else {
            trigger = isMaintenanceAction(action) ? "boot" : "broadcast";
        }
        return "trigger=" + trigger + " action=" + action;
    }

    // Returns true when the delayed restore owns completion of the broadcast.
    static synchronized boolean onSystemEvent(Context context, String source, Runnable finish) {
        log(source, "begin", null, null, "OK");
        if (!hasPermission(context)) {
            log(source, "permission", null, null, "SKIP_NO_PERMISSION");
            return false;
        }
        ContentResolver resolver = context.getContentResolver();
        if (rebindInProgress) {
            ensurePowerButton(resolver, source);
            log(source, "reset", null, null, "SKIP_IN_PROGRESS");
            return false;
        }

        ensurePowerButton(resolver, source);
        boolean recovered = recoverPendingRebind(context, source);
        String original = Settings.Secure.getString(resolver, VOICE_SERVICE);
        String target = resolveTargetService(context);
        if (!target.equals(original)) {
            writeTarget(resolver, original, target, source);
            log(source, "repair", original, target, "DIRECT");
            lastSystemRebind = SystemClock.elapsedRealtime();
            return false;
        }
        log(source, "verify", original, target, "OK_ALREADY_SET");
        if (recovered || Build.VERSION.SDK_INT < 30 || !isHyperOs() || !canChooseDefault(context) || !isGoogleComponent(target)
                || !googleIsSelected(context) || !googleIsAvailable(context)
                || !context.getSystemService(PowerManager.class).isInteractive()
                || context.getSystemService(KeyguardManager.class).isKeyguardLocked()
                || SystemClock.elapsedRealtime() - lastSystemRebind < SYSTEM_REBIND_INTERVAL_MS) {
            return false;
        }

        ApplicationExitInfo exit = AssistantSessionState.findStaleSession(context, GOOGLE_ASSISTANT, source);
        if (exit == null) {
            return false;
        }

        FileLock voiceLock = tryVoiceLock(context, source);
        if (voiceLock == null) {
            return false;
        }
        boolean handedOff = false;
        try {
            if (!context.getSystemService(PowerManager.class).isInteractive()
                    || context.getSystemService(KeyguardManager.class).isKeyguardLocked()
                    || !googleIsSelected(context) || !original.equals(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
                log(source, "reset", original, null, "SKIP_CHANGED");
                return false;
            }
            SharedPreferences backup = recoveryState(context);
            String exitId = exit.getPid() + ":" + exit.getTimestamp();
            if (exitId.equals(backup.getString(HANDLED_EXIT, null))) {
                log(source, "reset", original, target, "SKIP_EXIT_ALREADY_HANDLED");
                return false;
            }
            if (!backup.edit().putString(PENDING_REBIND, original).putString(HANDLED_EXIT, exitId).commit()) {
                throw new IllegalStateException("无法备份语音助手服务，已取消重新绑定。");
            }
            log(source, "backup", original, original, "OK");
            rebindInProgress = true;
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            PendingIntent recovery = recoveryIntent(context, PendingIntent.FLAG_UPDATE_CURRENT);
            // Keep a one-shot recovery if the process exits before the scheduled restore.
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + RECOVERY_DELAY_MS, recovery);
            if (!Settings.Secure.putString(resolver, VOICE_SERVICE, "")) {
                throw new IllegalStateException("系统未能解除 Google 语音助手服务绑定。");
            }
            log(source, "clear", original, "", "OK");
            WORKER.schedule(() -> {
                try {
                    finishRebind(context, original, source);
                } catch (RuntimeException error) {
                    Log.e(TAG, "[reset] " + source + " step=restore result=FAILED", error);
                } finally {
                    releaseVoiceLock(voiceLock, source);
                    finish.run();
                }
            }, SERVICE_SWITCH_DELAY_MS, TimeUnit.MILLISECONDS);
            handedOff = true;
            return true;
        } finally {
            if (!handedOff) {
                try {
                    if (rebindInProgress) {
                        finishRebind(context, original, source);
                    }
                } finally {
                    releaseVoiceLock(voiceLock, source);
                }
            }
        }
    }

    private static synchronized void finishRebind(Context context, String original, String source) {
        try {
            restoreVoiceService(context, original, source);
        } finally {
            rebindInProgress = false;
            lastSystemRebind = SystemClock.elapsedRealtime();
        }
    }

    static synchronized boolean recoverPendingRebind(Context context, String source) {
        if (rebindInProgress) {
            return false;
        }
        SharedPreferences backup = recoveryState(context);
        String original = backup.getString(PENDING_REBIND, null);
        if (!isComponent(original) || !hasPermission(context)) {
            return false;
        }
        log(source, "recover_backup", original, original, "OK");
        boolean restored = restoreVoiceService(context, original, source);
        if (!backup.edit().remove(PENDING_REBIND).commit()) {
            Log.e(TAG, "[reset] " + source + " step=remove_backup result=FAILED");
        }
        PendingIntent recovery = recoveryIntent(context, PendingIntent.FLAG_NO_CREATE);
        if (recovery != null) {
            recovery.cancel();
        }
        return restored;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static boolean isComponent(String value) {
        return !isEmpty(value) && ComponentName.unflattenFromString(value) != null;
    }

    private static boolean restoreVoiceService(Context context, String original, String source) {
        ContentResolver resolver = context.getContentResolver();
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
                if (isComponent(current)) {
                    log(source, "verify", original, current, "OK_ALREADY_SET");
                    return false;
                }
            } catch (RuntimeException error) {
                Log.e(TAG, "[reset] " + source + " step=read_before_restore result=RETRY", error);
            }

            String target = original;
            if (attempt < 3) {
                try {
                    target = resolveTargetService(context);
                } catch (RuntimeException error) {
                    Log.e(TAG, "[reset] " + source + " step=resolve result=USE_BACKUP", error);
                }
            }
            if (writeBackVerified(resolver, original, target, source)) {
                return true;
            }
        }
        throw new IllegalStateException("系统暂时拒绝恢复语音助手服务。备份仍在，重新打开 PowerFix 会再尝试。");
    }

    private static boolean writeBackVerified(ContentResolver resolver, String original, String target, String source) {
        try {
            boolean saved = Settings.Secure.putString(resolver, VOICE_SERVICE, target);
            log(source, "write_back", original, target, saved ? "OK" : "RETRY");
            String actual = Settings.Secure.getString(resolver, VOICE_SERVICE);
            boolean verified = target.equals(actual);
            log(source, "verify", original, actual, verified ? "OK" : "RETRY");
            return verified;
        } catch (RuntimeException error) {
            Log.e(TAG, "[reset] " + source + " step=write_back result=RETRY", error);
            return false;
        }
    }

    private static void log(String source, String step, String oldValue, String newValue, String result) {
        Log.i(TAG, "[reset] " + source + " step=" + step + " old=" + oldValue
                + " new=" + newValue + " result=" + result);
    }

    private static SharedPreferences recoveryState(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("voice_service_recovery", Context.MODE_PRIVATE);
    }

    private static PendingIntent recoveryIntent(Context context, int flags) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, RebindRecoveryReceiver.class),
                flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static FileLock tryVoiceLock(Context context, String source) {
        File path = new File(context.createDeviceProtectedStorageContext().getFilesDir(), "voice_service.lock");
        try {
            FileChannel channel = new RandomAccessFile(path, "rw").getChannel();
            boolean retained = false;
            try {
                FileLock lock = channel.tryLock();
                retained = lock != null;
                return lock;
            } finally {
                if (!retained) {
                    channel.close();
                }
            }
        } catch (OverlappingFileLockException error) {
            return null;
        } catch (IOException error) {
            Log.e(TAG, "[reset] " + source + " step=voice_lock result=FAILED", error);
            return null;
        }
    }

    private static void releaseVoiceLock(FileLock lock, String source) {
        try {
            lock.channel().close();
        } catch (IOException error) {
            Log.e(TAG, "[reset] " + source + " step=voice_unlock result=FAILED", error);
        }
    }

    private PowerFixSettings() { }
}
