package com.operit.powerfix;

import android.Manifest;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;

final class PowerFixSettings {
    static final String GOOGLE_PACKAGE = "com.google.android.googlequicksearchbox";
    private static final String GOOGLE_ASSISTANT =
            GOOGLE_PACKAGE + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    private static final ComponentName GOOGLE_COMPONENT =
            ComponentName.unflattenFromString(GOOGLE_ASSISTANT);
    private static final String VOICE_SERVICE = "voice_interaction_service";
    private static final long SERVICE_SWITCH_DELAY_MS = 500;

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
                && Build.VERSION.INCREMENTAL.startsWith("OS");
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

    static synchronized void rebindGoogle(Context context) {
        if (!isHyperOs() || !canChooseDefault(context) || !hasPermission(context)
                || !googleIsAvailable(context) || !googleIsSelected(context)) {
            throw new IllegalStateException("请先完成授权并将 Google 设为默认数字助理。");
        }
        ContentResolver resolver = context.getContentResolver();
        String original = Settings.Secure.getString(resolver, VOICE_SERVICE);
        boolean alreadyEmpty = original == null || original.isEmpty();
        if (!alreadyEmpty && !isGoogleComponent(original)) {
            throw new IllegalStateException("当前语音助手服务与 Google 不一致，请先点「应用设置」。");
        }
        String fallback = alreadyEmpty ? GOOGLE_ASSISTANT : original;
        // An empty string disables the active implementation. Give its observer time to unbind it.
        try {
            if (!Settings.Secure.putString(resolver, VOICE_SERVICE, "")) {
                throw new IllegalStateException("系统未能暂停 Google 语音助手服务。");
            }
            SystemClock.sleep(SERVICE_SWITCH_DELAY_MS);
        } finally {
            String current = Settings.Secure.getString(resolver, VOICE_SERVICE);
            // The default assistant can change while the observer unbinds the service.
            // Restore the snapshot if the setting is still empty, or keep a replacement already written by the system.
            if (current == null || current.isEmpty()) {
                Settings.Secure.putString(resolver, VOICE_SERVICE, fallback);
                current = Settings.Secure.getString(resolver, VOICE_SERVICE);
                if (current == null || current.isEmpty()) {
                    throw new IllegalStateException("系统未能恢复语音助手服务，请立即点「应用设置」恢复。");
                }
            }
        }
        if (!googleIsSelected(context)) {
            throw new IllegalStateException("默认数字助理已变更，语音助手服务设置已保留。");
        }
        if (!isGoogleComponent(Settings.Secure.getString(resolver, VOICE_SERVICE))) {
            throw new IllegalStateException("系统未能恢复 Google 语音助手服务，请点「应用设置」后再试。");
        }
    }

    private PowerFixSettings() { }
}
