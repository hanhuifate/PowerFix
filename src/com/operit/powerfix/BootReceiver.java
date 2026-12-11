package com.operit.powerfix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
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
        Runnable finish = () -> {
            Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=end");
            pending.finish();
        };
        try {
            PowerFixSettings.WORKER.execute(() -> {
                boolean delayed = false;
                try {
                    PollingService.ensureRunning(context, source);
                    delayed = PowerFixSettings.onSystemEvent(context, source, finish);
                } catch (RuntimeException error) {
                    Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=handle result=FAILED", error);
                } finally {
                    if (!delayed) {
                        finish.run();
                    }
                }
            });
        } catch (RuntimeException error) {
            Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=enqueue result=FAILED", error);
            finish.run();
        }
    }
}
