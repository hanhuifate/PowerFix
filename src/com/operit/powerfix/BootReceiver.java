package com.operit.powerfix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        String source = PowerFixSettings.broadcastSource(action);
        Log.i(PowerFixSettings.TAG, "[reset] " + source + " component=" + intent.getComponent()
                + " step=on_receive");
        if (!PowerFixSettings.isMaintenanceAction(action)) {
            return;
        }
        PendingResult pending = goAsync();
        long startedAt = SystemClock.elapsedRealtime();
        try {
            PowerFixSettings.WORKER.execute(() -> {
                try {
                    if (Maintenance.isEnabled(context)) {
                        PowerFixSettings.onSystemEvent(context, source);
                    }
                    RelayRestore.schedule(context);
                } catch (RuntimeException error) {
                    Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=handle result=FAILED", error);
                } finally {
                    try {
                        if (PowerFixSettings.isBootAction(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                                || !PowerFixSettings.hasPermission(context)) {
                            Maintenance.updateAlarm(context);
                        }
                    } catch (RuntimeException error) {
                        Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=schedule result=FAILED", error);
                    } finally {
                        Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=end elapsed_ms="
                                + (SystemClock.elapsedRealtime() - startedAt));
                        pending.finish();
                    }
                }
            });
        } catch (RuntimeException error) {
            Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=enqueue result=FAILED", error);
            pending.finish();
        }
    }
}
