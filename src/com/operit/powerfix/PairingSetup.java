package com.operit.powerfix;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.FutureTask;

final class PairingSetup {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WirelessAdbSetup setup;
    private FutureTask<Void> task;
    private final Runnable timeout = () -> {
        WirelessAdbSetup.log("deadline", "TIMEOUT");
        cancel("配对超时，请重新打开系统配对码弹窗。");
    };

    PairingSetup(Context context) {
        this.context = context.getApplicationContext();
    }

    static SharedPreferences state(Context context) {
        return context.getSharedPreferences("powerfix_setup", Context.MODE_PRIVATE);
    }

    static void setStatus(Context context, String status) {
        state(context).edit().putString("status", status).apply();
    }

    void start(String code, int port) {
        if (setup != null) {
            return;
        }
        WirelessAdbSetup request = new WirelessAdbSetup();
        setup = request;
        setStatus(context, "正在配对并应用设置…");
        main.postDelayed(timeout, 75_000);
        task = new FutureTask<>(() -> runSetup(request, code, port), null);
        new Thread(task, "PowerFix-Pairing").start();
    }

    private void runSetup(WirelessAdbSetup request, String code, int port) {
        String message = "设置未完成。请确认无线调试已开启，用新的配对码重试。";
        try {
            WirelessAdbSetup.Selection selection = request.authorize(context, code, port);
            request.checkActive();
            Maintenance.updateAlarm(context);
            if (selection == WirelessAdbSetup.Selection.ROLE_CONFLICT) {
                message = "已保留系统当前的默认数字助理。";
            } else {
                PowerFixSettings.apply(context);
                message = selection == WirelessAdbSetup.Selection.GOOGLE
                        ? "已将 Google 设为默认数字助理，并应用电源键设置。"
                        : "已授权并按当前默认数字助理应用设置。";
            }
            WirelessAdbSetup.log("apply", selection.name());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            WirelessAdbSetup.log("setup", "CANCELLED");
        } catch (Exception error) {
            Log.e(PowerFixSettings.TAG, "[adb-setup] step=setup result=FAILED type="
                    + error.getClass().getSimpleName());
            if (PowerFixSettings.hasPermission(context) && !PowerFixSettings.googleIsAvailable(context)) {
                message = "已获得设置写入权限。请安装或启用 Google 应用，或在系统里选好其他数字助理。";
            }
        } finally {
            String result = message;
            main.post(() -> {
                if (setup == request) {
                    setup = null;
                    task = null;
                    main.removeCallbacks(timeout);
                    setStatus(context, result);
                }
            });
        }
    }

    void cancel(String message) {
        main.removeCallbacks(timeout);
        if (setup != null) {
            setup.cancel();
            setup = null;
            task.cancel(true);
            task = null;
            setStatus(context, message);
        }
    }

}
