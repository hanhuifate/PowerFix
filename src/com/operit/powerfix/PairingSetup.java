package com.operit.powerfix;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.concurrent.FutureTask;

import com.operit.powerfix.WirelessAdbSetup.Stage;
import com.operit.powerfix.WirelessAdbSetup.Selection;

/** Shared on the main thread by the screen and the short, user-initiated pairing service. */
final class PairingSetup {
    private static PairingSetup instance;
    static PairingSetup get(Context context) {
        if (instance == null) instance = new PairingSetup(context);
        return instance;
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private WirelessAdbSetup setup;
    private FutureTask<Void> task;
    private Runnable listener, serviceListener;
    private String message = "";
    private boolean failed;
    private Stage stage;
    private boolean relay;

    boolean relayMode() {
        return relay;
    }

    void resetScreen() {
        if (running()) return;
        message = "";
        failed = false;
        relay = false;
        stage = null;
    }

    void setRelay(boolean value) {
        if (!running() && relay != value) {
            relay = value;
            if (value || failed) {
                message = "";
                failed = false;
                stage = null;
            }
        }
    }

    private final Runnable timeout = () -> {
        WirelessAdbSetup.log("deadline", "TIMEOUT");
        cancel("连接超时，请检查无线调试后重试。");
    };

    private PairingSetup(Context context) {
        this.context = context.getApplicationContext();
    }

    void setListener(Runnable listener) {
        this.listener = listener;
    }

    void setServiceListener(Runnable listener) {
        serviceListener = listener;
    }

    boolean running() {
        return setup != null;
    }

    boolean failed() {
        return failed;
    }

    boolean suggestPorts() {
        return failed && (stage == Stage.DISCOVER_PAIR || stage == Stage.DISCOVER_CONNECT
                || stage == Stage.CONNECT);
    }

    String status() {
        if (!running()) {
            return message;
        }
        switch (stage) {
            case IDENTITY: return "正在读取本机配对信息…";
            case SAVE: return "正在保存本机配对…";
            case DISCOVER_PAIR: return "正在查找本机配对端口…";
            case PAIR: return "正在核对配对码…";
            case DISCOVER_CONNECT: return PairingPanel.wirelessOff(context)
                    ? "请打开无线调试，开启后会自动连接。" : "正在查找本机连接端口…";
            case CONNECT: return "正在连接本机无线调试…";
            case GRANT: return "正在申请设置写入权限…";
            case ASSISTANT: return "正在核对默认数字助理…";
            case RELAY: return "正在启动唤醒脚本…";
            default: return "正在应用电源键设置…";
        }
    }

    private void changed() {
        if (serviceListener != null) serviceListener.run();
        if (listener != null) {
            listener.run();
        }
    }

    void start(String code, int port, int connectPort) {
        if (running()) {
            return;
        }
        if (XiaoAiRelay.supported()) RelayRestore.cancelJob(context);
        WirelessAdbSetup request = new WirelessAdbSetup(relay);
        setup = request;
        failed = false;
        message = "";
        stage = Stage.IDENTITY;
        task = new FutureTask<>(() -> runSetup(request, code, port, connectPort), null);
        main.postDelayed(timeout, 75_000);
        new Thread(task, "PowerFix-Pairing").start();
        changed();
    }

    private void report(WirelessAdbSetup request, Stage step) {
        main.post(() -> {
            if (setup == request) {
                stage = step;
                changed();
            }
        });
    }

    private void runSetup(WirelessAdbSetup request, String code, int port, int connectPort) {
        try {
            Selection selection = request.authorize(context, code, port, connectPort,
                    step -> report(request, step));
            request.checkActive();
            if (selection == Selection.ROLE_CONFLICT || selection == Selection.ROLE_NOT_CHANGED) {
                Maintenance.updateAlarm(context);
                finish(request, "写入权限已获得。系统保留了原来的助理，如需使用 Gemini，请手动选择 Google。", true);
                return;
            }
            if (selection == Selection.DETECTOR_OFF) {
                finish(request, "电源键已设置。请先在小爱中打开语音唤醒，再应用。", false);
            } else if (selection == Selection.RELAY || selection == Selection.WAITING_DETECTOR) {
                main.post(() -> {
                    if (setup != request) return;
                    if (selection == Selection.RELAY) RelayRestore.remember(context);
                    else RelayRestore.waitForDetector(context);
                    finishNow(request, selection == Selection.RELAY
                            ? "唤醒设置已应用，可关闭无线调试。"
                            : "电源键已设置。转接正在等小爱启动，请打开一次小爱的「语音唤醒」页。", false);
                });
            } else {
                finish(request, "已自动应用设置，可关闭无线调试。", false);
            }
        } catch (WirelessAdbSetup.RelayFailure error) {
            WirelessAdbSetup.log("relay", error.getMessage());
            finish(request, "已连上无线调试。" + error.getMessage() + "无需重新配对。", true);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            WirelessAdbSetup.log("setup", "CANCELLED");
            finish(request, "连接已中断，请重试。", true);
        } catch (Exception error) {
            Log.e(PowerFixSettings.TAG, "[adb-setup] step=setup result=FAILED type="
                    + error.getClass().getSimpleName());
            finish(request, null, true);
        }
    }

    private String troubleshooting() {
        switch (stage) {
            case IDENTITY:
                return "本机配对信息不可用，请重新配对。";
            case SAVE:
                return "无法加密保存配对信息，请检查手机存储后重新配对。";
            case DISCOVER_PAIR:
                return "没找到本机配对端口。保持配对码弹窗打开，手动填写弹窗里的端口。";
            case PAIR:
                return "配对未通过。请重新获取六位码，手填端口时也要换成新弹窗里的端口。";
            case DISCOVER_CONNECT:
                return "未找到连接端口。请填写无线调试主页「IP 地址和端口」冒号后的数字，点「使用已有配对连接」。";
            case CONNECT:
                return "连接失败。请检查无线调试与连接端口。如果系统已移除 PowerFix，请重新配对。";
            case GRANT:
                return "系统未授予写入权限。请检查调试授权限制，或按使用指南用电脑授权。";
            case RELAY:
                return "已连上无线调试，但启动命令未完成。请保持连接，稍后点「连接并应用」。";
            default:
                return PowerFixSettings.hasPermission(context)
                        ? "已获写入权限。请在系统中选好可用的数字助理，再点「应用设置」。"
                        : "授权未完成。请检查无线调试后重试。";
        }
    }

    private void finish(WirelessAdbSetup request, String result, boolean error) {
        main.post(() -> finishNow(request, result, error));
    }

    private void finishNow(WirelessAdbSetup request, String result, boolean error) {
        if (setup != request) return;
        main.removeCallbacks(timeout);
        setup = null;
        task = null;
        message = result == null ? troubleshooting() : result;
        if (!error && PowerFixSettings.hasXiaoAiConflict(context)) {
            message = "请点「打开小爱唤醒设置」，手动关闭长按电源键唤醒小爱。";
        }
        failed = error;
        changed();
    }

    void cancel(String reason) {
        if (running()) {
            main.removeCallbacks(timeout);
            setup.cancel();
            task.cancel(true);
            if (relay && stage == Stage.RELAY) {
                // The command may already be starting when the user cancels the ADB stream.
                XiaoAiRelay.requestStop();
                main.postDelayed(XiaoAiRelay::requestStop, 1400);
            }
            setup = null;
            task = null;
            stage = null;
            message = reason;
            failed = true;
            changed();
        }
    }
}
