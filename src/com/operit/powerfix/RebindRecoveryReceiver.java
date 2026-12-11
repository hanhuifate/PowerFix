package com.operit.powerfix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class RebindRecoveryReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String source = "trigger=recovery_alarm action=" + intent.getAction();
        Log.i(PowerFixSettings.TAG, "[reset] " + source + " component=" + intent.getComponent()
                + " step=on_receive");
        PendingResult pending = goAsync();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                PowerFixSettings.recoverPendingRebind(context, source);
            } catch (RuntimeException error) {
                Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=restore result=FAILED", error);
            } finally {
                pending.finish();
            }
        });
    }
}
