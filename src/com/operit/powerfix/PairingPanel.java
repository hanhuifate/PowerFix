package com.operit.powerfix;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

final class PairingPanel {
    static final int NOTIFICATIONS = 260;
    private final Activity activity;
    private final PowerFixUi ui;
    private final PairingSetup setup;
    private final LinearLayout root, options, instructions, manual;
    private final EditText code, pairingPort, connectPort;
    private final Button primary, pairAgain, retry, notifications;
    private final TextView status, hint, roleHint, help;
    private final ProgressBar progress;
    private boolean askingPermission;
    private boolean suggested;

    PairingPanel(Activity activity, PowerFixUi ui, PairingSetup setup, LinearLayout parent) {
        this.activity = activity;
        this.ui = ui;
        this.setup = setup;
        root = ui.panel(parent, ui.compact ? 4 : 16);
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        root.addView(progress, ui.params(8));
        status = ui.feedback(root);
        instructions = ui.column(root, 0);
        ui.step(instructions, 1, "打开无线调试", "连接 Wi-Fi，允许 PowerFix 发送通知。");
        ui.step(instructions, 2, "获取配对码", "开启无线调试，点「使用配对码配对设备」。");
        ui.step(instructions, 3, "回复通知", "保留弹窗，在 PowerFix 通知里发送六位码，之后自动应用。");
        hint = ui.body(root, "", 6);
        roleHint = ui.body(root, "", 8);
        primary = ui.primary(root, "打开无线调试", this::begin);
        options = ui.column(root, 0);
        help = ui.feedback(options);
        notifications = ui.link(options, "打开通知设置", () -> {
            if (!open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, activity.getPackageName()))) {
                ui.show(help, "请在系统设置里允许 PowerFix 通知。", ui.danger);
            }
        });
        notifications.setVisibility(View.GONE);
        pairAgain = ui.link(options, "重新配对", this::requestNotification);
        manual = ui.disclosure(options, "手动输入配对码或端口", false);
        ui.body(manual, "通知不可用时，可分屏或小窗输入六位码。已配对可只填连接端口。", 0);
        ui.body(manual, "六位配对码", 10);
        code = ui.digits(manual, "", 6);
        code.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            submitManual();
            return true;
        });
        ui.body(manual, "端口选填，留空自动查找。只填冒号后的数字。", 12);
        pairingPort = ui.digits(manual, "配对端口（配对码弹窗）", 5);
        connectPort = ui.digits(manual, "连接端口（无线调试主页）", 5);
        ui.primary(manual, "提交配对码", this::submitManual);
        retry = ui.link(manual, "使用已有配对连接", () -> submit(null));
    }

    void begin() {
        if (setup.running()) {
            setup.cancel("已取消连接。");
            return;
        }
        if (AdbIdentity.saved(activity)) {
            // Manual setup cancels automatic restore. Close its temporary switch BEFORE
            // deciding whether to open Settings, or the user can be left waiting with ADB off.
            if (TemporaryWireless.busy()) RelayRestore.cancelJob(activity);
            boolean openSettings = wirelessOff(activity);
            if (submit(null) && openSettings) openWireless();
        } else {
            requestNotification();
        }
    }

    static boolean wirelessOff(Context context) {
        try {
            return Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", -1) == 0;
        } catch (SecurityException hidden) {
            return false; // Let local mDNS discovery decide.
        }
    }

    private void requestNotification() {
        askingPermission = true;
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
            return;
        }
        permissionResult();
    }

    void permissionResult() {
        if (setup.running() || !askingPermission) return;
        askingPermission = false;
        if (!PairingService.allowed(activity)) {
            fallback("请允许无线调试配对通知，或在下方手动输入。");
            return;
        }
        int connect = readPort(connectPort);
        int port = readPort(pairingPort);
        if (!validPorts(port, connect)) return;
        try {
            PairingService.prompt(activity, setup.relayMode(), port, connect);
        } catch (SecurityException denied) {
            fallback("系统没有允许配对通知，可在下方手动输入。");
            return;
        }
        code.getText().clear();
        notifications.setVisibility(View.GONE);
        ui.show(help, "请在 PowerFix 通知里输入六位配对码。", ui.primary);
        openWireless();
    }

    private void fallback(String reason) {
        notifications.setVisibility(View.VISIBLE);
        ui.show(help, reason, ui.danger);
        showManual();
    }

    private void showManual() {
        if (manual.getVisibility() != View.VISIBLE) {
            // Use the disclosure button to keep its label and icon in sync.
            options.getChildAt(options.indexOfChild(manual) - 1).performClick();
        }
    }

    private void openWireless() {
        final String settings = "com.android.settings";
        // The exported Settings quick-settings gateway opens the same page as a long press on the tile.
        Intent tile = new Intent("android.service.quicksettings.action.QS_TILE_PREFERENCES")
                .setPackage(settings).putExtra(Intent.EXTRA_COMPONENT_NAME, new ComponentName(settings,
                        settings + ".development.qstile.AdbWirelessDebuggingDevelopmentTile"));
        ComponentName gateway = tile.resolveActivity(activity.getPackageManager());
        if (gateway != null && gateway.getClassName().endsWith(".QSTileLongPressGatewayActivity")
                && open(tile)) return;
        if (open(new Intent("android.settings.WIRELESS_DEBUGGING_SETTINGS").setPackage(settings))) return;
        Bundle args = new Bundle();
        args.putString(":settings:fragment_args_key", "toggle_adb_wireless");
        if (!open(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .putExtra(":settings:show_fragment_args", args)) && !open(new Intent(Settings.ACTION_SETTINGS))) {
            ui.show(help, "请打开系统设置 → 开发者选项 → 无线调试，再从通知栏继续。", ui.danger);
        }
    }

    private boolean open(Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private int readPort(EditText field) {
        String text = field.getText().toString().trim();
        if (text.isEmpty() || manual.getVisibility() != View.VISIBLE) return 0;
        int value = text.matches("[0-9]{1,5}") ? Integer.parseInt(text) : -1;
        if (value < 1 || value > 65535) {
            invalid(field, "请输入 1 至 65535，或留空自动查找");
            return -1;
        }
        return value;
    }

    private boolean validPorts(int port, int connect) {
        if (port < 0 || connect < 0) return false;
        if (port != 0 && port == connect) {
            invalid(connectPort, "两个端口不同，不确定时请留空");
            return false;
        }
        return true;
    }

    private void invalid(EditText field, String text) {
        field.requestFocus();
        field.setError(text);
        activity.getSystemService(InputMethodManager.class)
                .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT);
    }

    private void submitManual() {
        String input = PairingService.parseCode(code.getText());
        if (input == null) {
            invalid(code, "请填入弹窗中的六位数字");
            return;
        }
        submit(input);
    }

    private boolean submit(String input) {
        int port = input == null ? 0 : readPort(pairingPort);
        int connect = readPort(connectPort);
        if (!validPorts(port, connect)) return false;
        activity.getSystemService(InputMethodManager.class)
                .hideSoftInputFromWindow(code.getWindowToken(), 0);
        clearInputs();
        try {
            PairingService.start(activity, setup.relayMode(), input, port, connect);
            return true;
        } catch (IllegalStateException | SecurityException denied) {
            ui.show(help, "系统限制了连接，请允许 PowerFix 在后台运行后重试。", ui.danger);
            return false;
        }
    }

    void save(Bundle state) {
        state.putBoolean("asking_permission", askingPermission);
    }

    void restore(Bundle state) {
        if (state != null) askingPermission = state.getBoolean("asking_permission");
    }

    void clearCode() {
        code.getText().clear();
    }

    void clearInputs() {
        for (EditText field : new EditText[]{code, pairingPort, connectPort}) {
            field.getText().clear();
            field.clearFocus();
            field.setError(null);
        }
        ui.show(help, "", ui.primary);
    }

    void render(boolean visible, boolean chooseGoogle) {
        root.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) return;
        boolean busy = setup.running();
        boolean saved = AdbIdentity.saved(activity);
        instructions.setVisibility(!busy && !saved ? View.VISIBLE : View.GONE);
        options.setVisibility(busy ? View.GONE : View.VISIBLE);
        pairAgain.setVisibility(saved ? View.VISIBLE : View.GONE);
        retry.setVisibility(saved ? View.VISIBLE : View.GONE);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        ui.show(hint, !busy && saved ? "已保存配对，打开无线调试后自动连接。"
                : !busy ? "首次成功后在本机加密保存配对身份，不保存六位码。" : "", ui.secondary);
        ui.show(roleHint, !busy && setup.relayMode() ? "连接后自动应用已选唤醒方式。"
                : !busy && chooseGoogle ? "连接后将尝试把默认数字助理设为 Google。" : "", ui.secondary);
        ui.show(status, setup.status(), setup.failed() ? ui.danger : ui.primary);
        primary.setText(busy ? "取消连接" : !saved ? "打开无线调试"
                : "连接并应用");
        if (busy) {
            suggested = false;
        } else if (setup.suggestPorts() && !suggested) {
            suggested = true;
            showManual();
        }
    }
}
