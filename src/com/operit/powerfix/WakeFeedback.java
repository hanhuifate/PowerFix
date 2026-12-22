package com.operit.powerfix;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/** Tactile confirmation of the Gemini window, never a global key listener. */
final class WakeFeedback {
    static final String ENABLED = "wake_haptic";
    static final String STYLE = "wake_haptic_style";
    static final int LIGHT = 0, DEEP = 1, LONG = 2;
    // Some devices expose effect 3 as the HAL prebaked THUD. Public SDKs do
    // not expose this effect by name. Use HEAVY_CLICK if an OEM rejects it.
    private static final int THUD = 3;
    private static final String ROBIN = "com.google.android.apps.search.assistant.surfaces.voice.robin.";
    private static final long COOLDOWN_MS = 1500;
    private long lastPulse = -COOLDOWN_MS;

    private static boolean hasThud(Vibrator vibrator) {
        if (Build.VERSION.SDK_INT < 30 || vibrator == null) return false;
        try {
            return vibrator.areEffectsSupported(THUD)[0] == Vibrator.VIBRATION_EFFECT_SUPPORT_YES;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static int style(Context context) {
        int fallback = hasThud(context.getSystemService(Vibrator.class)) ? DEEP : LIGHT;
        int value = Maintenance.preferences(context).getInt(STYLE, fallback);
        return value >= LIGHT && value <= LONG ? value : fallback;
    }

    static boolean enabled(Context context) {
        return Maintenance.preferences(context).getBoolean(ENABLED, false);
    }

    static boolean supported(Context context) {
        Vibrator vibrator = context.getSystemService(Vibrator.class);
        return vibrator != null && vibrator.hasVibrator();
    }

    static boolean isGeminiWindow(int type, CharSequence owner, CharSequence name) {
        return type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && owner != null && PowerFixSettings.GOOGLE_PACKAGE.contentEquals(owner)
                && name != null && ((ROBIN + "ui.floaty.activity.FloatyActivity").contentEquals(name)
                || (ROBIN + "main.MainActivity").contentEquals(name));
    }

    boolean acceptPulse(long now) {
        // A single invocation can report both the main activity and its overlay.
        if (now - lastPulse < COOLDOWN_MS) {
            return false;
        }
        lastPulse = now;
        return true;
    }

    void onWindow(Context context, AccessibilityEvent event) {
        if (!enabled(context) || !isGeminiWindow(event.getEventType(), event.getPackageName(), event.getClassName())
                || !context.getSystemService(PowerManager.class).isInteractive()
                || !PowerFixSettings.googleIsSelected(context) || !acceptPulse(SystemClock.elapsedRealtime())) {
            return;
        }
        if (pulse(context)) {
            Log.i(PowerFixSettings.TAG, "trigger=accessibility action=null step=haptic result=REQUESTED");
        }
    }

    @SuppressWarnings("deprecation")
    static boolean pulse(Context context) {
        try {
            if (Settings.System.getInt(context.getContentResolver(),
                    Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0 || !supported(context)) {
                return false;
            }
            Vibrator vibrator = context.getSystemService(Vibrator.class);
            int style = style(context);
            if (Build.VERSION.SDK_INT >= 33) {
                vibrator.vibrate(effect(style, vibrator),
                        VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ACCESSIBILITY));
            } else {
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).build();
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(effect(style, vibrator), attributes);
                } else {
                    vibrator.vibrate(style == LONG ? 100 : style == DEEP ? 28 : 14, attributes);
                }
            }
            return true;
        } catch (RuntimeException error) {
            Log.w(PowerFixSettings.TAG, "Haptic feedback unavailable", error);
            return false;
        }
    }

    private static VibrationEffect effect(int style, Vibrator vibrator) {
        if (style == LONG) {
            return VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE);
        }
        if (Build.VERSION.SDK_INT < 29) {
            return style == DEEP ? VibrationEffect.createOneShot(28, 150)
                    : VibrationEffect.createOneShot(14, 75);
        }
        if (style == DEEP && hasThud(vibrator)) {
            try {
                return VibrationEffect.createPredefined(THUD);
            } catch (IllegalArgumentException unsupported) {
                // Keep a tactile option on firmwares with a different effect table.
            }
        }
        return VibrationEffect.createPredefined(style == DEEP
                ? VibrationEffect.EFFECT_HEAVY_CLICK : VibrationEffect.EFFECT_TICK);
    }
}
