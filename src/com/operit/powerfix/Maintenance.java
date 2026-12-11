package com.operit.powerfix;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

final class Maintenance {
    static final String ACTION_CHECK = "com.operit.powerfix.MAINTENANCE";
    static final String ENABLED = "polling_enabled";
    private static final long INTERVAL = AlarmManager.INTERVAL_FIFTEEN_MINUTES;

    static SharedPreferences preferences(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences("powerfix_preferences", Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context context) {
        return preferences(context).getBoolean(ENABLED, true);
    }

    static void setEnabled(Context context, boolean enabled) {
        preferences(context).edit().putBoolean(ENABLED, enabled).apply();
        updateAlarm(context);
    }

    static synchronized void updateAlarm(Context context) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        Intent intent = new Intent(context, BootReceiver.class).setAction(ACTION_CHECK);
        int flags = PendingIntent.FLAG_IMMUTABLE;
        if (!isEnabled(context) || !PowerFixSettings.hasPermission(context)) {
            PendingIntent existing = PendingIntent.getBroadcast(context, 0, intent,
                    flags | PendingIntent.FLAG_NO_CREATE);
            if (existing != null) {
                alarms.cancel(existing);
                existing.cancel();
            }
            return;
        }
        // Force-stop can clear the schedule while leaving the PendingIntent token.
        PendingIntent operation = PendingIntent.getBroadcast(context, 0, intent, flags);
        try {
            alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + INTERVAL, INTERVAL, operation);
            Log.i(PowerFixSettings.TAG, "[reset] trigger=alarm action=" + ACTION_CHECK
                    + " step=schedule interval_ms=" + INTERVAL);
        } catch (RuntimeException error) {
            operation.cancel();
            throw error;
        }
    }

    private Maintenance() { }
}
