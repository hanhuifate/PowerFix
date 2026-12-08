package com.operit.powerfix;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class BootActivity extends Activity {
    private static final int ASK_NOTIFICATIONS = 7;
    private TextView status;
    private Button apply;
    private LinearLayout pairing;
    private LinearLayout hyperOsRepair;
    private TextView repairHint;
    private Button rebind;
    private boolean rebinding;
    private EditText code;
    private EditText port;

    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (preferences, key) -> {
        if ("status".equals(key)) {
            refresh();
        }
    };

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(24), dp(28), dp(24), dp(24));
        scroll.addView(column);
        setContentView(scroll);

        addText(column, "PowerFix", 28, 12);
        addText(column, "未选择数字助理或当前是小爱时，可通过配对自动设为 Google。", 16, 20);
        status = addText(column, "", 16, 16);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        apply = addButton(column, "应用设置", this::applySettings);

        pairing = new LinearLayout(this);
        pairing.setOrientation(LinearLayout.VERTICAL);
        column.addView(pairing);
        addButton(pairing, "打开无线调试设置", this::beginPairing);
        addText(pairing, "在系统里打开无线调试，点「使用配对码配对设备」。保持配对码弹窗打开，在 PowerFix 通知里填入六位码。", 15, 12);
        addText(pairing, "通知无法输入时，可用分屏在这里填写。", 15, 4);
        code = addNumberField(pairing, "六位配对码", 6);
        port = addNumberField(pairing, "配对端口（自动发现失败时填写）", 5);
        addButton(pairing, "授权并应用", this::submitCode);

        hyperOsRepair = new LinearLayout(this);
        hyperOsRepair.setOrientation(LinearLayout.VERTICAL);
        hyperOsRepair.setPadding(0, dp(20), 0, 0);
        column.addView(hyperOsRepair);
        addText(hyperOsRepair, "HyperOS 助手修复", 18, 8);
        addText(hyperOsRepair, "切换应用后唤不出 Gemini 时，在 Google 应用信息里点「省电策略」，选「无限制」。返回后点「重新绑定助手」。", 15, 8);
        addButton(hyperOsRepair, "打开 Google 应用信息", this::openGoogleAppInfo);
        rebind = addButton(hyperOsRepair, "重新绑定助手（清会话并恢复）", this::rebindAssistant);
        if (Build.VERSION.SDK_INT >= 28) {
            addText(hyperOsRepair, "第二次长按没反应时，可在无障碍设置中开启「PowerFix 浮窗清理」。它会在检测到 Gemini 窗口关闭后重新绑定。", 15, 8);
            addButton(hyperOsRepair, "打开无障碍设置", this::openAccessibilitySettings);
        }
        repairHint = addText(hyperOsRepair, "", 15, 8);
        repairHint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        PairingService.state(this).registerOnSharedPreferenceChangeListener(listener);
        refresh();
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                PowerFixSettings.recoverPendingRebind(context);
            } catch (RuntimeException error) {
                Log.w("PowerFix", "Could not recover the voice assistant service", error);
                runOnUiThread(() -> PairingService.setStatus(context, "语音助手恢复未完成，请点「重新绑定助手」再试。"));
            }
        });
    }

    @Override
    protected void onPause() {
        PairingService.state(this).unregisterOnSharedPreferenceChangeListener(listener);
        super.onPause();
    }

    private void refresh() {
        boolean granted = PowerFixSettings.hasPermission(this);
        boolean wirelessSupported = Build.VERSION.SDK_INT >= 30;
        boolean chooseGoogle = wirelessSupported && PowerFixSettings.canChooseDefault(this)
                && PowerFixSettings.wantsGoogle(this) && PowerFixSettings.googleIsAvailable(this);
        String message = granted ? chooseGoogle ? "已获得写入权限。配对后可自动选 Google。" : "已获得系统设置写入权限。"
                : wirelessSupported ? "首次使用需要在手机上配对并授权。"
                : "此版本的系统需要通过 ADB 授权，手机内配对支持 Android 11 及以上。";
        String last = PairingService.state(this).getString("status", "");
        if (!last.isEmpty()) {
            message += "\n" + last;
        }
        status.setText(message);
        apply.setVisibility(granted && !chooseGoogle ? View.VISIBLE : View.GONE);
        apply.setEnabled(!rebinding);
        pairing.setVisibility(wirelessSupported && (!granted || chooseGoogle) ? View.VISIBLE : View.GONE);
        boolean googleSelected = PowerFixSettings.googleIsSelected(this);
        hyperOsRepair.setVisibility(PowerFixSettings.isHyperOs()
                && PowerFixSettings.canChooseDefault(this) && PowerFixSettings.googleIsAvailable(this)
                ? View.VISIBLE : View.GONE);
        rebind.setEnabled(granted && googleSelected && !rebinding);
        String hint = !granted ? "先完成上方的授权。" : !googleSelected ? "先在系统中将 Google 设为默认数字助理。" : "";
        repairHint.setText(hint);
        repairHint.setVisibility(hint.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void openGoogleAppInfo() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", PowerFixSettings.GOOGLE_PACKAGE, null));
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            PairingService.setStatus(this, "请到系统设置的应用管理中打开 Google 的应用信息。");
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException error) {
            PairingService.setStatus(this, "请在系统设置中搜索「无障碍」，开启「PowerFix 浮窗清理」。");
        }
    }

    private void rebindAssistant() {
        if (rebinding) {
            return;
        }
        rebinding = true;
        PairingService.setStatus(this, "正在重新绑定 Google 助手…");
        refresh();
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            String message;
            try {
                PowerFixSettings.rebindGoogle(context, "manual");
                message = "助手服务设置已恢复。请长按电源键验证 Gemini。";
            } catch (IllegalStateException error) {
                message = error.getMessage();
            } catch (RuntimeException error) {
                Log.w("PowerFix", "Could not rebind the Google assistant", error);
                message = "重新绑定失败，请检查授权后点「应用设置」再试。";
            }
            String result = message;
            runOnUiThread(() -> {
                rebinding = false;
                PairingService.setStatus(context, result);
                if (!isDestroyed()) {
                    refresh();
                }
            });
        });
    }

    private void beginPairing() {
        if (Build.VERSION.SDK_INT >= 33 && !PairingService.canNotify(this)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTIFICATIONS);
            return;
        }
        openPairingSettings();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == ASK_NOTIFICATIONS) {
            openPairingSettings();
        }
    }

    private void openPairingSettings() {
        if (PairingService.canNotify(this)) {
            PairingService.showPairingReply(this);
            PairingService.setStatus(this, "配对通知已准备。请在系统里打开六位配对码弹窗。");
        } else {
            PairingService.setStatus(this, "通知未开启，配对时请用分屏填写六位配对码。");
        }
        for (String action : new String[]{"android.settings.WIRELESS_DEBUGGING_SETTINGS",
                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_DEVICE_INFO_SETTINGS}) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // ROMs can expose a different subset of Settings entry points.
            }
        }
        PairingService.setStatus(this, "请在系统设置中搜索「无线调试」。");
    }

    private void submitCode() {
        String input = code.getText().toString().trim();
        if (!input.matches("[0-9]{6}")) {
            code.setError("请输入系统显示的六位配对码");
            return;
        }
        String portText = port.getText().toString().trim();
        int pairingPort = portText.isEmpty() ? 0 : Integer.parseInt(portText);
        if ((!portText.isEmpty() && pairingPort == 0) || pairingPort > 65535) {
            port.setError("请输入配对弹窗显示的端口");
            return;
        }
        code.getText().clear();
        PairingService.startManual(this, input, pairingPort);
    }

    private void applySettings() {
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            String message;
            try {
                PowerFixSettings.apply(context);
                message = "设置已应用。请试一次长按电源键。";
            } catch (RuntimeException error) {
                message = "应用设置失败，请检查权限和手机的系统限制。";
            }
            String result = message;
            runOnUiThread(() -> PairingService.setStatus(context, result));
        });
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView addText(LinearLayout parent, String text, int size, int gap) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.bottomMargin = dp(gap);
        parent.addView(view, layout);
        return view;
    }

    private Button addButton(LinearLayout parent, String text, Runnable action) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(view -> action.run());
        parent.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    private EditText addNumberField(LinearLayout parent, String hint, int length) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(length)});
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        parent.addView(field, new LinearLayout.LayoutParams(-1, -2));
        return field;
    }
}
