package com.operit.powerfix;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.Switch;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Opt-in relay. Each helper lives for at most one boot. No microphone or general command interface. */
final class XiaoAiRelay {
    static final String INTERVAL_NOTE = "小米原生检测有10秒间隔。";
    private static final String STATUS = "com.operit.powerfix.RELAY_STATUS";
    private static final String TAG = "PowerFixRelay";

    // Keep the exact owner and component check in sync with detector_ready in the APK asset.
    static final String DETECTOR_CHECK = "dumpsys activity services com.miui.voicetrigger 2>/dev/null | grep -q -E 'ServiceRecord[{][^}]*[[:space:]]u0[[:space:]]+com[.]miui[.]voicetrigger/(com[.]miui[.]voicetrigger)?[.]VoiceTriggerService([[:space:]}]|$)'";

    static boolean supported() {
        return Build.VERSION.SDK_INT >= 30; // on-device wireless pairing
    }

    static boolean canStart(Context context) {
        return startupBlock(context) == null;
    }

    static String startupBlock(Context context) {
        if (!supported() || !PowerFixSettings.canChooseDefault(context)) return "USER";
        if (!PowerFixSettings.googleIsSelected(context)) return "ASSISTANT";
        if (!PowerFixSettings.serviceMatchesAssistant(context)) return "SERVICE";
        if (voiceEnabled(context) && !hasXiaoAi(context)) return "COMPONENT";
        if (lockEnabled(context) && !PowerFixSettings.isHyperOs()) return "LOCK";
        return null;
    }

    private static int frameworkHold(Context context) {
        try {
            android.content.res.Resources res = context.getResources();
            int id = res.getIdentifier("config_longPressOnPowerDurationMs", "integer", "android");
            return id == 0 ? 0 : res.getInteger(id);
        } catch (android.content.res.Resources.NotFoundException | SecurityException unavailable) {
            return 0;
        }
    }

    static boolean hasXiaoAi(Context context) {
        try {
            for (String pkg : new String[]{"com.miui.voicetrigger", "com.miui.voiceassist"}) {
                ApplicationInfo app = context.getPackageManager().getApplicationInfo(pkg, 0);
                if (!app.enabled || (app.flags & (ApplicationInfo.FLAG_SYSTEM
                        | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) return false;
            }
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return false;
        }
    }

    static String command(Context context) throws IOException {
        // Only the fixed, signed APK asset is executable. No editable path or user parameters.
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (InputStream input = context.getAssets().open("xiaoai-relay.sh")) {
            byte[] buffer = new byte[1024];
            int count;
            while ((count = input.read(buffer)) != -1) data.write(buffer, 0, count);
        }
        String script = new String(data.toByteArray(), StandardCharsets.UTF_8);
        // The same lock is held for the reader lifetime. A second Apply must be idempotent.
        String lock = "/data/local/tmp/powerfix-xiaoai.lock";
        boolean voice = voiceEnabled(context);
        String mode = (voice ? "voice" : "power_only") + (lockEnabled(context) ? " 1" : " 0")
                + (circleEnabled(context) ? " 1" : " 0") + " " + savedHold(context)
                + " " + (voice || lockEnabled(context) ? frameworkHold(context) : 0);
        return (voice ? "if [ \"$(cmd settings get global voice_trigger_enabled)\" != 1 ]; then echo OFF; exit 0; fi; " : "")
                + "active() { [ -f " + lock + " ] && ! flock -n 0 <" + lock + "; }; "
                + "if active; then log -p i -t PowerFixRelay PF_PING; sleep 0.2; fi; "
                + "if ! active; then /system/bin/nohup /system/bin/sh -c '" + script.replace("'", "'\\''")
                + "' PowerFix-XiaoAi " + mode + " </dev/null >/dev/null 2>&1 & "
                + "pid=$!; sleep 1; fi; "
                + "check_child() { if [ -n \"${pid:-}\" ] && ! kill -0 \"$pid\" 2>/dev/null; then "
                + "wait \"$pid\"; echo EXIT_$?; exit 0; fi; }; "
                + "check_child; "
                + "ready() { active" + (circleEnabled(context) ? " && pidof pf-circle >/dev/null" : "") + "; }; "
                + "n=0; until ready; do check_child; if [ \"$n\" -ge 10 ]; then "
                + "if active; then echo CIRCLE; else echo TIMEOUT; fi; exit 0; fi; "
                + "n=$((n+1)); sleep 0.2; done; "
                + (voice ? "if " + DETECTOR_CHECK + "; then echo RUNNING; else echo WAITING; fi" : "echo RUNNING");
    }

    private static final String LOCK_WAKE="relay_lock_wake";
    private static final String VOICE="relay_voice_enabled";
    static boolean voiceEnabled(Context c) { return Maintenance.preferences(c).getBoolean(VOICE,true); }
    static boolean lockEnabled(Context c) { return Maintenance.preferences(c).getBoolean(LOCK_WAKE,false); }
    private static final String CIRCLE="relay_circle";
    static boolean circleEnabled(Context c) { return Maintenance.preferences(c).getBoolean(CIRCLE,false); }
    private final boolean hasVoice;
    private final Switch circle;
    private boolean circleRunning;
    private static final String HOLD = "circle_hold_ms";
    private static final int[] TIMES = {EdgeHold.FAST, EdgeHold.STANDARD, EdgeHold.STEADY};
    private static final String[] SPEEDS = {"快速", "标准", "稳妥"};
    private final Button holdButton;
    private int holdMs;
    private static int savedHold(Context c) {
        return EdgeHold.normalize(Maintenance.preferences(c).getInt(HOLD,EdgeHold.STANDARD));
    }
    int selectedHold() { return holdMs; }
    void selectHold(int value) {
        holdMs = EdgeHold.normalize(value);
        int index = holdMs == EdgeHold.FAST ? 0 : holdMs == EdgeHold.STEADY ? 2 : 1;
        holdButton.setText("长按时长　" + SPEEDS[index] + " · " + holdMs + " 毫秒  ▾");
    }
    private void chooseHold() {
        String[] labels = new String[TIMES.length];
        int index = 1;
        for (int i = 0; i < TIMES.length; i++) {
            labels[i] = SPEEDS[i] + "　" + TIMES[i] + " 毫秒";
            if (TIMES[i] == holdMs) index = i;
        }
        new android.app.AlertDialog.Builder(activity).setTitle("即圈即搜长按时长")
                .setSingleChoiceItems(labels,index,(dialog,i) -> {
                    dialog.dismiss();
                    selectHold(TIMES[i]);
                    dirty = true;
                    refresh.run();
                }).setNegativeButton("取消",null).show();
    }
    private Switch lockVoice;
    private final Activity activity;
    private final PowerFixUi ui;
    private final TextView status;
    private final Switch choice;
    private final Switch automatic;
    private final TextView autoHint;
    private final Button open;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean attached, running, stopping;
    private final Runnable noResponse = this::noResponse;
    static String voiceStatus(String result) {
        if (result == null) return "";
        switch (result) {
            case "IDLE": return "本次启动后尚未收到可识别的小爱唤醒事件。";
            case "UNCONFIRMED": return "收到小爱启动信号，但未能确认来自语音唤醒，本次未转接。";
            case "SCREEN_GUARD": return "未确认屏幕或解锁状态。请在主用户下解锁后重试。";
            case "ASSISTANT_GUARD": return "Google 助理或语音服务发生变化，请重新应用设置。";
            case "AUDIO_GUARD": return "未确认音频处于正常模式。请结束通话或语音会话后重试。";
            case "POWER_GUARD": return "电源键动作或长按时长检查未通过，请核对快捷方式后重新应用。";
            case "PRE": return "收到语音检测信号，尚未收到小爱的启动事件。";
            case "WINDOW_ONLY": return "检测到小爱浮窗，未识别到对应的启动事件。";
            case "WINDOW_OPEN": return "小爱浮窗已打开。为保护上滑手势，本次未转接。";
            case "LATE": return "系统检查超时。为保护上滑手势，本次未转接。";
            case "GUARD": case "RECHECK": return "唤醒条件未通过。请解锁、结束通话并检查默认助理和电源键设置。";
            case "WAKE_FAILED": case "NOT_AWAKE": return "未能唤亮屏幕。请检查息屏唤醒设置。";
            case "STOP_FAILED": return "系统未允许关闭小爱，本次未转接。";
            case "INPUT_FAILED": return "系统拒绝了电源键模拟。";
            case "SENT": return "已发出唤醒请求。如仍出现小爱，请检查长按电源键唤醒设置。";
            default: return "";
        }
    }
    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (!STATUS.equals(intent.getAction()) || !intent.hasExtra("running")) return;
            boolean active = intent.getBooleanExtra("running", false);
            if (stopping && active) return;
            main.removeCallbacks(noResponse);
            stopping = false;
            running = active;
            circleRunning = active && intent.getBooleanExtra("circle",false);
            boolean circleFailed = active && circleEnabled(activity) && !circleRunning;
            boolean waiting = active && !intent.getBooleanExtra("detector", false);
            open.setVisibility(waiting ? View.VISIBLE : View.GONE);
            if (active && !dirty) select(voiceEnabled(activity));
            updateAutoOption();
            String message = !active ? "唤醒脚本已停止" : circleFailed ? "圈搜辅助进程未运行。请重新应用设置，仍失败请先关闭圈搜，单独使用其他功能。"
                    : waiting ? "等待小爱启动。打开一次「语音唤醒」页即可。"
                    : voiceEnabled(activity) ? "小爱转接运行中。" : lockEnabled(activity) ? "息屏长按补救已启动。" : "";
            if (circleRunning) message += "即圈即搜运行中 · " + savedHold(activity) + " 毫秒。";
            if (active && !waiting && !circleFailed) message += "可关闭无线调试。";
            boolean skipped = false;
            if (active && voiceEnabled(activity)) {
                String event = intent.getStringExtra("voice_result");
                String detail = voiceStatus(event);
                skipped = !detail.isEmpty() && !"SENT".equals(event) && !"IDLE".equals(event);
                if (!detail.isEmpty()) message += "\n" + detail;
            }
            ui.show(status, message, waiting || circleFailed || skipped ? ui.danger : active ? ui.success : ui.secondary);
            refresh.run();
        }
    };
    private boolean dirty;

    XiaoAiRelay(Activity activity, PowerFixUi ui, LinearLayout panel, Runnable refresh) {
        this.activity = activity;
        this.ui = ui;
        ui.divider(panel, 8);
        hasVoice = hasXiaoAi(activity);
        choice = ui.toggle(panel, "小爱转接", hasVoice && RelayRestore.enabled(activity) && voiceEnabled(activity));
        choice.setEnabled(hasVoice);
        choice.setSaveEnabled(false);
        choice.setOnCheckedChangeListener((v, enabled) -> {
            dirty = true;
            refresh.run();
        });
        ui.body(panel, hasVoice ? "说「小爱同学」，用 Gemini 回答。转接效果取决于系统唤醒服务。"
                : "未检测到已启用的小爱语音唤醒和助手系统组件。可单独开启下方圈搜。", 0);
        if (hasVoice) ui.body(panel, INTERVAL_NOTE, 4);
        ui.divider(panel, 8);
        circle = ui.toggle(panel, "长按底边即圈即搜", circleEnabled(activity));
        circle.setSaveEnabled(false);
        holdButton = ui.link(panel, "", this::chooseHold);
        selectHold(savedHold(activity));
        holdButton.setVisibility(circleSelected() ? View.VISIBLE : View.GONE);
        circle.setOnCheckedChangeListener((v,on) -> {
            holdButton.setVisibility(on ? View.VISIBLE : View.GONE);
            dirty = true;
            refresh.run();
        });
        ui.body(panel, "点「应用设置」自动识别触控屏。解锁后长按当前画面最底边中央，支持竖屏和左右横屏，隐藏横条也可用。需要系统和 Google 支持圈搜。", 4);
        ui.body(panel, "需本机 ADB 配对。开启后辅助进程持续接收触摸事件，只在本机判断长按，不保存或上传轨迹。圈搜由 Google 处理当前屏幕。", 5);
        status = ui.feedback(panel);
        open = ui.link(panel, "打开小爱唤醒设置", this::openSettings);
        open.setVisibility(View.GONE);
        automatic = ui.toggle(panel, "重启后自动恢复转接", TemporaryWireless.optedIn(activity));
        automatic.setSaveEnabled(false);
        autoHint = ui.body(panel, "同时恢复已应用的圈搜和唤醒选项。首次开启和重启解锁后，在已信任的 Wi-Fi 下临时打开无线调试。启动完成或超时后关闭。期间已配对设备也可能连接。", 0);
        automatic.setOnCheckedChangeListener((button, value) -> {
            if (value == TemporaryWireless.optedIn(activity)) return;
            TemporaryWireless.configure(activity, value);
            check();
            if (value) {
                main.postDelayed(checkAuto, 6000);
                main.postDelayed(checkAuto, 16000);
            }
        });
        updateAutoOption();
        this.refresh = refresh;
    }

    private final Runnable checkAuto = this::refreshAuto;

    private void refreshAuto() {
        if (attached && !running && !stopping && TemporaryWireless.optedIn(activity)) check();
    }

    private void updateAutoOption() {
        boolean ready = RelayRestore.enabled(activity) && AdbIdentity.saved(activity)
                && PowerFixSettings.hasPermission(activity);
        automatic.setVisibility(ready ? View.VISIBLE : View.GONE);
        autoHint.setVisibility(ready ? View.VISIBLE : View.GONE);
        automatic.setChecked(TemporaryWireless.optedIn(activity));
    }

    private final Runnable refresh;

    void addLockOption(LinearLayout panel) {
        lockVoice=ui.toggle(panel,"息屏唤醒补救",lockEnabled(activity));
        lockVoice.setSaveEnabled(false);
        ui.body(panel,"打开后点「应用设置」。息屏时长按电源键约 1 秒再松开。若同时开启「小爱转接」，喊「小爱同学」也能唤醒。需本机配对，重启后需首次解锁并恢复脚本。",4);
        lockVoice.setOnCheckedChangeListener((v,on) -> { dirty=true; refresh.run(); });
    }
    boolean lockSelected() { return lockVoice!=null && lockVoice.isChecked(); }
    void selectLock(boolean value) { if(lockVoice!=null) lockVoice.setChecked(value); }
    boolean circleSelected() { return circle.isChecked(); }
    void selectCircle(boolean value) { circle.setChecked(value); }
    boolean requested() { return selected() || lockSelected() || circleSelected(); }
    private boolean changedMode() {
        return selected()!=voiceEnabled(activity) || lockSelected()!=lockEnabled(activity)
                || circleSelected()!=circleEnabled(activity) || (running && circleSelected()!=circleRunning)
                || (circleSelected() && holdMs!=savedHold(activity));
    }
    void prepare() {
        if(!requested()) {
            Maintenance.preferences(activity).edit().remove(CIRCLE).remove(LOCK_WAKE).remove(VOICE).apply();
            disable();
            return;
        }
        if(changedMode()) {
            if(running || RelayRestore.enabled(activity)) requestStop();
            running=false;
            Maintenance.preferences(activity).edit().putBoolean(VOICE,selected())
                    .putBoolean(LOCK_WAKE,lockSelected()).putBoolean(CIRCLE,circleSelected()).putInt(HOLD,holdMs).apply();
        }
    }

    void details(LinearLayout panel) {
        ui.body(panel, "请先开启小爱的语音唤醒。转接会中断小爱的响应，模拟一次长按电源键唤起 Google。PowerFix 不录音。", 4);
        ui.body(panel, "首次配对并启用转接后，可在首页开启「重启后自动恢复转接」。请允许后台自启动。系统要求确认新网络时，需手动确认。", 6);
        ui.external(panel, "小爱唤醒设置", this::openSettings);
    }

    private void openSettings() {
        try {
            activity.startActivity(new Intent("com.miui.voiceassist.settings.WakeupSettingsActivity")
                    .setPackage("com.miui.voiceassist"));
        } catch (ActivityNotFoundException | SecurityException e) {
            ui.show(status, "请进入超级小爱 → 设置 → 唤醒与对话 → 语音唤醒。", ui.danger);
        }
    }

    boolean selected() { return hasVoice && choice.isChecked(); }
    boolean running() { return running && !changedMode(); }
    void select(boolean selected) { choice.setChecked(hasVoice && selected); }
    void setEnabled(boolean enabled) { choice.setEnabled(enabled && hasVoice); circle.setEnabled(enabled); holdButton.setEnabled(enabled); automatic.setEnabled(enabled); if(lockVoice!=null) lockVoice.setEnabled(enabled); }

    void disable() {
        boolean stop = running || RelayRestore.enabled(activity);
        dirty = false;
        if (!stop) return;
        stopping = true;
        ui.show(status, "正在停止转接…", ui.secondary);
        main.removeCallbacks(noResponse);
        main.postDelayed(noResponse, 2000);
        RelayRestore.disable(activity);
        updateAutoOption();
    }

    static void requestStop() {
        Log.i(TAG, "PF_STOP");
    }

    void start() {
        if (!attached) {
            activity.registerReceiver(receiver, new IntentFilter(STATUS),
                    android.Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED);
            attached = true;
        }
        check();
    }

    void check() {
        if (!attached) return;
        updateAutoOption();
        stopping = false;
        main.removeCallbacks(noResponse);
        main.postDelayed(noResponse, 1200);
        Log.i(TAG, "PF_PING");
    }

    private void noResponse() {
        boolean wasStopping = stopping;
        stopping = false;
        running = false;
        refresh.run();
        open.setVisibility(View.GONE);
        if (wasStopping) {
            ui.show(status, "未收到停止确认，可重新检查。", ui.secondary);
        } else if (RelayRestore.enabled(activity) && TemporaryWireless.optedIn(activity)) {
            ui.show(status, TemporaryWireless.busy() ? "正在恢复唤醒设置…"
                    : TemporaryWireless.due(activity) ? "等待解锁并连接 Wi-Fi 后恢复。"
                    : "未检测到唤醒脚本。请打开无线调试，点「应用设置」重连。", ui.primary);
        } else if (RelayRestore.enabled(activity)) {
            ui.show(status, PairingPanel.wirelessOff(activity) ? "请开启无线调试，再点「应用设置」恢复。"
                    : "暂未检测到唤醒脚本，可点「应用设置」重试。", ui.primary);
        } else {
            ui.show(status, "", ui.secondary);
        }
    }

    void detach() {
        main.removeCallbacks(noResponse);
        main.removeCallbacks(checkAuto);
        if (attached) activity.unregisterReceiver(receiver);
        attached = false;
        running = false;
    }
}
