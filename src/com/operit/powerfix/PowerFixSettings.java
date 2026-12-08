package com.operit.powerfix;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class PowerFixSettings {
    static final String GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox";
    private static final String GOOGLE_ASSISTANT =
            GOOGLE_PACKAGE + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    private static final ComponentName GOOGLE_COMPONENT =
            ComponentName.unflattenFromString(GOOGLE_ASSISTANT);
    private static final String VOICE_SERVICE = "voice_interaction_service";
    private static final long SERVICE_SWITCH_DELAY_MS = 500;
    private static final long RECOVERY_DELAY_MS = 2000;
    private static final String PENDING_REBIND = "pending_voice_service";
    private static final long SYSTEM_REBIND_INTERVAL_MS = 3000;
    private static long lastSystemRebind = -SYSTEM_REBIND_INTERVAL_MS;
    static final Executor WORKER = Executors.newSingleThreadExecutor(
            task -> new Thread(task, "PowerFix-Settings"));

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
        ContentResolver resolver = context.getContentResolver();
        String selectedAssistant = Settings.Secure.getString(resolver, "assistant");
        String voiceService = selectedAssistant;
        if (selectedAssistant == null || selectedAssistant.isEmpty()) {
            if (!googleIsAvailable(context)) {
                throw new IllegalStateException("请先安装或启用 Google 应用。");
            }
            voiceService = GOOGLE_ASSISTANT;
        }

        boolean voiceSaved = Settings.Secure.putString(resolver, VOICE_SERVICE, voiceService);
        boolean powerSaved = Settings.Global.putString(resolver, "power_button_long_press", "5");
        if (!voiceSaved || !powerSaved
                || !voiceService.equals(Settings.Secure.getString(resolver, VOICE_SERVICE))
                || !"5".equals(Settings.Global.getString(resolver, "power_button_long_press"))) {
            throw new IllegalStateException("系统没有保留写入的助理设置，请检查手机的系统限制。");
        }
    }

    static synchronized void onSystemEvent(Context context, String action) {
        Log.i("PowerFix", "Received assistant maintenance broadcast: " + action);
        ContentResolver resolver = context.getContentResolver();
        boolean recovered = recoverPendingRebind(context);
        boolean serviceWasEmpty = isEmpty(Settings.Secure.getString(resolver, VOICE_SERVICE));
        apply(context);
        if (serviceWasEmpty || recovered) {
            Log.i("PowerFix", "Broadcast directly restored and verified the missing voice service");
            lastSystemRebind = SystemClock.elapsedRealtime();
        } else if (isHyperOs() && canChooseDefault(context) && googleIsAvailable(context)
                && googleIsSelected(context)
                && SystemClock.elapsedRealtime() - lastSystemRebind >= SYSTEM_REBIND_INTERVAL_MS) {
            rebindGoogle(context, action);
            lastSystemRebind = SystemClock.elapsedRealtime();
        }
    }

    static synchronized void rebindGoogle(Context context, String trigger) {
        if (!isHyperOs() || !canChooseDefault(context) || !hasPermission(context)
                || !googleIsAvailable(context) || !googleIsSelected(context)) {
            throw new IllegalStateException("请先完成授权并将 Google 设为默认数字助理。");
        }
        ContentResolver resolver = context.getContentResolver();
        recoverPendingRebind(context);
        String original = Settings.Secure.getString(resolver, VOICE_SERVICE);
        if (!isGoogleComponent(original)) {
            if (!Settings.Secure.putString(resolver, VOICE_SERVICE, GOOGLE_ASSISTANT)
                    || !isGoogleComponent(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
                throw new IllegalStateException("系统未能保存 Google 语音助手服务。");
            }
            Log.i("PowerFix", "Voice service repaired directly and verified: " + trigger);
            return;
        }
        SharedPreferences backup = recoveryState(context);
        if (!backup.edit().putString(PENDING_REBIND, original).commit()) {
            throw new IllegalStateException("无法备份语音助手服务，已取消重新绑定。");
        }
        try {
            AlarmManager alarms = context.getSystemService(AlarmManager.class);
            PendingIntent recovery = recoveryIntent(context, PendingIntent.FLAG_UPDATE_CURRENT);
            // The broadcast can restart our process if it dies before the finally block.
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + RECOVERY_DELAY_MS, recovery);
            Log.i("PowerFix", "Rebinding voice service with a saved backup: " + trigger);
            if (!Settings.Secure.putString(resolver, VOICE_SERVICE, "")) {
                throw new IllegalStateException("系统未能暂停 Google 语音助手服务。");
            }
            SystemClock.sleep(SERVICE_SWITCH_DELAY_MS);
        } finally {
            restoreVoiceServiceIfEmpty(resolver, original);
        }
        if (!googleIsSelected(context)) {
            throw new IllegalStateException("默认数字助理已变更，语音助手服务设置已保留。");
        }
        if (!isGoogleComponent(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
            throw new IllegalStateException("系统未能恢复 Google 语音助手服务，请点「应用设置」后再试。");
        }
        Log.i("PowerFix", "Voice service rebound and verified: " + trigger);
    }

    static synchronized boolean recoverPendingRebind(Context context) {
        SharedPreferences backup = recoveryState(context);
        String original = backup.getString(PENDING_REBIND, null);
        if (original == null || !hasPermission(context)) {
            return false;
        }
        boolean restored = restoreVoiceServiceIfEmpty(context.getContentResolver(), original);
        if (!backup.edit().remove(PENDING_REBIND).commit()) {
            Log.w("PowerFix", "Assistant service is nonempty; recovery backup could not be removed");
        }
        PendingIntent recovery = recoveryIntent(context, PendingIntent.FLAG_NO_CREATE);
        if (recovery != null) {
            recovery.cancel();
        }
        return restored;
    }

    private static boolean isEmpty(String value) {
        return value == null || value.isEmpty();
    }

    private static boolean restoreVoiceServiceIfEmpty(ContentResolver resolver, String original) {
        RuntimeException failure = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
                if (!isEmpty(current)) {
                    return false;
                }
            } catch (RuntimeException error) {
                failure = error;
            }
            try {
                // A read failure must not prevent a best-effort write of the saved value.
                Settings.Secure.putString(resolver, VOICE_SERVICE, original);
                String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
                if (!isEmpty(current)) {
                    Log.i("PowerFix", "Voice service restored from backup and verified");
                    return true;
                }
            } catch (RuntimeException error) {
                failure = error;
            }
        }
        throw new IllegalStateException("暂时无法恢复语音助手服务。已保留备份，重新打开 PowerFix 可再试。", failure);
    }

    private static SharedPreferences recoveryState(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("voice_service_recovery", Context.MODE_PRIVATE);
    }

    private static PendingIntent recoveryIntent(Context context, int flags) {
        return PendingIntent.getBroadcast(context, 0, new Intent(context, RebindRecoveryReceiver.class),
                flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private PowerFixSettings() { }
}
