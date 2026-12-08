package com.operit.powerfix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!PowerFixSettings.hasPermission(context)) {
            return;
        }
        PendingResult pending = goAsync();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                PowerFixSettings.recoverPendingRebind(context);
                PowerFixSettings.apply(context);
            } catch (RuntimeException error) {
                Log.w("PowerFix", "Could not apply the assistant settings", error);
            } finally {
                pending.finish();
            }
        });
    }
}
