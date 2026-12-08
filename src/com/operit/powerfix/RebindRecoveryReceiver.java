package com.operit.powerfix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class RebindRecoveryReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        PendingResult pending = goAsync();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                PowerFixSettings.recoverPendingRebind(context);
            } catch (RuntimeException error) {
                Log.w("PowerFix", "Could not recover the voice assistant service", error);
            } finally {
                pending.finish();
            }
        });
    }
}
