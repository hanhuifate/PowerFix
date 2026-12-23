package com.operit.powerfix;

import android.Manifest;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class PowerFixSettings {
    static final String TAG = "PowerFix";
    static final String RESUME_SOURCE = "trigger=resume action=null";
    static final String OBSERVE_SOURCE = "trigger=observe action=null";
    private static final String APPLY_SOURCE = "trigger=apply action=null";
    static final String GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox";
    private static final String GOOGLE_ASSISTANT =
            GOOGLE_PACKAGE + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    private static final ComponentName GOOGLE_COMPONENT =
            ComponentName.unflattenFromString(GOOGLE_ASSISTANT);
    static final String VOICE_SERVICE = "voice_interaction_service";
    static final String POWER_BUTTON = "power_button_long_press";
    static final String XIAOAI_KEY = "long_press_power_key";
    private static final String XIAOAI_ACTION = "launch_voice_assistant";
    private static final String PENDING_REBIND = "pending_voice_service";
    static final ScheduledThreadPoolExecutor WORKER = new ScheduledThreadPoolExecutor(1,
            task -> new Thread(task, "PowerFix-Settings"));

    static {
        WORKER.setKeepAliveTime(1, TimeUnit.SECONDS);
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
        return isEnabledVoiceService(context, GOOGLE_COMPONENT);
    }

    private static boolean isEnabledVoiceService(Context context, ComponentName component) {
        if (component == null) {
            return false;
        }
        try {
            ServiceInfo service = context.getPackageManager().getServiceInfo(
                    component, 0);
            return service.enabled && service.applicationInfo.enabled
                    && Manifest.permission.BIND_VOICE_INTERACTION.equals(service.permission);
        } catch (PackageManager.NameNotFoundException error) {
            return false;
        }
    }

    static boolean isXiaomi() {
        return XiaomiDevice.isXiaomi();
    }

    static boolean isHyperOs() {
        return XiaomiDevice.isHyperOs();
    }

    private static boolean isGoogleComponent(String value) {
        return value != null && GOOGLE_COMPONENT.equals(ComponentName.unflattenFromString(value));
    }

    static boolean googleIsSelected(Context context) {
        return isGoogleComponent(Settings.Secure.getString(context.getContentResolver(), "assistant"));
    }

    static boolean serviceMatchesAssistant(Context context) {
        String service = Settings.Secure.getString(context.getContentResolver(), VOICE_SERVICE);
        if (!isComponent(service)) {
            return false;
        }
        ComponentName component = ComponentName.unflattenFromString(service);
        try {
            return component.equals(ComponentName.unflattenFromString(resolveTargetService(context)))
                    && isEnabledVoiceService(context, component);
        } catch (IllegalStateException noAssistant) {
            return false;
        }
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
        ensurePowerButton(context, APPLY_SOURCE);
        recoverPendingRebind(context, APPLY_SOURCE);
        String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
        writeTarget(resolver, current, resolveTargetService(context), APPLY_SOURCE);
    }

    static void checkObservedSettings(Context context, String source) {
        ContentResolver resolver = context.getContentResolver();
        try {
            repairEmptyVoiceService(context, resolver, source);
        } catch (RuntimeException error) {
            Log.e(TAG, "[reset] " + source + " step=fix result=FAILED", error);
        }
        try {
            if (hasXiaoAiConflict(context) || !"5".equals(Settings.Global.getString(resolver, POWER_BUTTON))) {
                ensurePowerButton(context, source);
            }
        } catch (RuntimeException error) {
            Log.e(TAG, "[reset] " + source + " step=power_button result=FAILED", error);
        }
    }

    private static void repairEmptyVoiceService(Context context, ContentResolver resolver, String source) {
        String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
        if (!isEmpty(current)) {
            return;
        }
        String target = resolveTargetService(context);
        if (!isEnabledVoiceService(context, ComponentName.unflattenFromString(target))) {
            log(source, "fix", current, target, "SKIP_TARGET_UNAVAILABLE");
            return;
        }
        if (!isEmpty(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
            return;
        }
        if (!Settings.Secure.putString(resolver, VOICE_SERVICE, target)
                || !target.equals(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
            throw new IllegalStateException("系统没有保留语音助手服务设置。");
        }
        log(source, "fix", current, target, "FIXED");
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

    static final class Shortcut {
        enum State { CLEAR, CONFLICT, UNKNOWN }
        static State inspect(boolean xiaomi, boolean google, java.util.function.Supplier<String> read) {
            if (!xiaomi || !google) return State.CLEAR;
            try {
                String shortcut = read.get();
                if (shortcut == null || shortcut.trim().isEmpty()) return State.UNKNOWN;
                return XIAOAI_ACTION.equals(shortcut) ? State.CONFLICT : State.CLEAR;
            } catch (SecurityException restricted) {
                return State.UNKNOWN;
            }
        }
    }

    static Shortcut.State shortcutState(Context context) {
        if (!isXiaomi()) return Shortcut.State.CLEAR;
        return Shortcut.inspect(true, googleIsSelected(context),
                () -> Settings.System.getString(context.getContentResolver(), XIAOAI_KEY));
    }

    static boolean hasXiaoAiConflict(Context context) {
        // Only a positively identified XiaoAi action may be cleared by the app.
        return shortcutState(context) == Shortcut.State.CONFLICT;
    }

    private static synchronized void clearXiaoAiConflict(Context context, String source) {
        if (!hasPermission(context) || !hasXiaoAiConflict(context) || !googleIsAvailable(context)) return;
        ContentResolver resolver = context.getContentResolver();
        try {
            // Do not overwrite a different shortcut chosen during the package lookup.
            if (!hasXiaoAiConflict(context)) return;
            boolean saved = Settings.System.putString(resolver, XIAOAI_KEY, "none");
            String actual = Settings.System.getString(resolver, XIAOAI_KEY);
            log(source, "xiaoai_key", XIAOAI_ACTION, actual,
                    saved && "none".equals(actual) ? "FIXED" : "NOT_SAVED");
        } catch (RuntimeException restricted) {
            // The standard long-press setting is independent of this OEM extension.
            Log.w(TAG, "[reset] " + source + " step=xiaoai_key result=FAILED type="
                    + restricted.getClass().getSimpleName());
        }
    }

    private static void ensurePowerButton(Context context, String source) {
        // HyperOS can update the Android power action when the OEM shortcut changes.
        clearXiaoAiConflict(context, source);
        ContentResolver resolver = context.getContentResolver();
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

    static boolean isBootAction(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action);
    }

    static boolean isMaintenanceAction(String action) {
        return isBootAction(action) || Intent.ACTION_USER_UNLOCKED.equals(action) || Intent.ACTION_USER_PRESENT.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) || Maintenance.ACTION_CHECK.equals(action);
    }

    static String broadcastSource(String action) {
        String trigger;
        if (Intent.ACTION_USER_PRESENT.equals(action) || Intent.ACTION_USER_UNLOCKED.equals(action)) {
            trigger = "unlock";
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            trigger = "install";
        } else if (Maintenance.ACTION_CHECK.equals(action)) {
            trigger = "alarm";
        } else {
            trigger = isBootAction(action) ? "boot" : "broadcast";
        }
        return "trigger=" + trigger + " action=" + action;
    }

    static synchronized void onSystemEvent(Context context, String source) {
        log(source, "begin", null, null, "OK");
        if (!hasPermission(context)) {
            log(source, "permission", null, null, "SKIP_NO_PERMISSION");
            return;
        }
        ContentResolver resolver = context.getContentResolver();
        ensurePowerButton(context, source);
        recoverPendingRebind(context, source);
        String original = Settings.Secure.getString(resolver, VOICE_SERVICE);
        writeTarget(resolver, original, resolveTargetService(context), source);
    }

    // Complete a recovery left by an older APK that was upgraded during its rebind.
    static synchronized void recoverPendingRebind(Context context, String source) {
        SharedPreferences backup = recoveryState(context);
        String original = backup.getString(PENDING_REBIND, null);
        if (!isComponent(original) || !hasPermission(context)) {
            return;
        }
        log(source, "recover_backup", original, original, "OK");
        restoreVoiceService(context, original, source);
        if (!backup.edit().remove(PENDING_REBIND).commit()) {
            Log.e(TAG, "[reset] " + source + " step=remove_backup result=FAILED");
        }
        PendingIntent recovery = recoveryIntent(context, PendingIntent.FLAG_NO_CREATE);
        if (recovery != null) {
            recovery.cancel();
        }
    }

    private static boolean isEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static boolean isComponent(String value) {
        return !isEmpty(value) && ComponentName.unflattenFromString(value) != null;
    }

    private static void restoreVoiceService(Context context, String original, String source) {
        ContentResolver resolver = context.getContentResolver();
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
                if (isComponent(current)) {
                    log(source, "verify", original, current, "OK_ALREADY_SET");
                    return;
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
                return;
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

    private PowerFixSettings() { }
}
