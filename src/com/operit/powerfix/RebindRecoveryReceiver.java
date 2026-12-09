package com.operit.powerfix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class RebindRecoveryReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Log.i(PowerFixSettings.TAG, "[reset] trigger=recovery_alarm action=" + intent.getAction()
                + " component=" + intent.getComponent() + " step=on_receive");
        PendingResult pending = goAsync();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                PowerFixSettings.recoverPendingRebind(context, "trigger=recovery_alarm");
            } catch (RuntimeException error) {
                Log.e(PowerFixSettings.TAG, "[reset] trigger=recovery_alarm step=restore result=FAILED", error);
            } finally {
                pending.finish();
            }
        });
    }
}
