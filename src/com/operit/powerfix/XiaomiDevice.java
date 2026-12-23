package com.operit.powerfix;

import android.content.ContentResolver;
import android.os.Build;
import android.provider.Settings;

/** Xiaomi-family detection that does not depend on HyperOS version strings. */
final class XiaomiDevice {
    static boolean xiaomiName(String value) {
        if (value == null) return false;
        String name = value.trim();
        return "Xiaomi".equalsIgnoreCase(name)
                || "Redmi".equalsIgnoreCase(name)
                || "POCO".equalsIgnoreCase(name)
                || "blackshark".equalsIgnoreCase(name)
                || "Black Shark".equalsIgnoreCase(name);
    }

    static boolean family(String manufacturer, String brand) {
        return xiaomiName(manufacturer) || xiaomiName(brand);
    }

    static boolean hyperOsIncremental(String incremental) {
        return incremental != null
                && (incremental.startsWith("OS") || incremental.startsWith("V816."));
    }

    static boolean isXiaomi() {
        return family(Build.MANUFACTURER, Build.BRAND);
    }

    static boolean isHyperOs() {
        return isXiaomi() && hyperOsIncremental(Build.VERSION.INCREMENTAL);
    }

    static boolean voiceTriggerOn(ContentResolver resolver) {
        if (Settings.Global.getInt(resolver, "voice_trigger_enabled", 0) != 1) return false;
        return secondarySwitchAllowsWake(Settings.Secure.getString(resolver, "global_voice_trigger_enabled"));
    }

    static boolean secondarySwitchAllowsWake(String extra) {
        return extra == null || extra.trim().isEmpty() || "1".equals(extra.trim());
    }

    static boolean relayShortcutReady(String shortcut) {
        if (shortcut == null) return false;
        String value = shortcut.trim();
        return "none".equals(value) || "launch_google_search".equals(value);
    }

    private XiaomiDevice() { }
}
