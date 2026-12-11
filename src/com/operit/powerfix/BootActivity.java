package com.operit.powerfix;

import android.app.Activity;
import android.app.ActivityManager;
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
import android.widget.Switch;
import android.widget.TextView;

public final class BootActivity extends Activity {
    private final SettingsObserver observer = new SettingsObserver(this);
    private PairingSetup pairingSetup;
    private TextView status;
    private Button apply;
    private LinearLayout pairing;
    private LinearLayout hyperOsRepair;
    private TextView repairHint;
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
        pairingSetup = new PairingSetup(this);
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

        Switch guardian = new Switch(this);
        guardian.setText("自动修复");
        guardian.setChecked(Maintenance.isEnabled(this));
        guardian.setOnCheckedChangeListener((view, enabled) -> {
            Maintenance.setEnabled(this, enabled);
            observer.update();
            if (enabled) {
                checkSettingsOnResume();
            }
            refresh();
        });
        column.addView(guardian, new LinearLayout.LayoutParams(-1, -2));
        addText(column, "开机时检查设置，并约每 15 分钟补查一次。", 15, 12);
        if (PowerFixSettings.isHyperOs()) {
            addButton(column, "打开后台自启动设置", this::openBackgroundAutostartSettings);
        }

        LinearLayout advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        Button advancedButton = new Button(this);
        advancedButton.setText("进阶选项");
        advancedButton.setOnClickListener(view -> {
            boolean expanded = advanced.getVisibility() == View.VISIBLE;
            advanced.setVisibility(expanded ? View.GONE : View.VISIBLE);
            advancedButton.setText(expanded ? "进阶选项" : "收起进阶选项");
        });
        column.addView(advancedButton, new LinearLayout.LayoutParams(-1, -2));
        column.addView(advanced);
        addText(advanced, "开启「PowerFix 助手修复」后，亮屏解锁时按设置变化触发检查，减少高频轮询开销，"
                + "支持毫秒级修复异常设置。息屏暂停监听。", 15, 12);
        addButton(advanced, "打开无障碍设置", this::openAccessibilitySettings);

        pairing = new LinearLayout(this);
        pairing.setOrientation(LinearLayout.VERTICAL);
        column.addView(pairing);
        addButton(pairing, "打开无线调试设置", this::openPairingSettings);
        addText(pairing, "将系统设置与 PowerFix 分屏。打开无线调试的「使用配对码配对设备」，保持弹窗打开，在这里填写六位码。", 15, 12);
        code = addNumberField(pairing, "六位配对码", 6);
        port = addNumberField(pairing, "配对端口（自动发现失败时填写）", 5);
        addButton(pairing, "授权并应用", this::submitCode);

        hyperOsRepair = new LinearLayout(this);
        hyperOsRepair.setOrientation(LinearLayout.VERTICAL);
        hyperOsRepair.setPadding(0, dp(20), 0, 0);
        column.addView(hyperOsRepair);
        addText(hyperOsRepair, "HyperOS 助手修复", 18, 8);
        addText(hyperOsRepair, "切换应用后唤不出 Gemini 时，在 Google 应用信息里把「省电策略」设为「无限制」。助理配置丢失时，可点上方「应用设置」恢复。", 15, 8);
        addButton(hyperOsRepair, "打开 Google 应用信息", this::openGoogleAppInfo);
        repairHint = addText(hyperOsRepair, "", 15, 8);
        repairHint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        PairingSetup.state(this).registerOnSharedPreferenceChangeListener(listener);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        observer.update();
        checkSettingsOnResume();
    }

    private void checkSettingsOnResume() {
        String source = PowerFixSettings.RESUME_SOURCE;
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            try {
                Maintenance.updateAlarm(context);
                if (Maintenance.isEnabled(context)) {
                    PowerFixSettings.onSystemEvent(context, source);
                }
            } catch (RuntimeException error) {
                Log.e(PowerFixSettings.TAG, "[reset] " + source + " step=restore result=FAILED", error);
                runOnUiThread(() -> PairingSetup.setStatus(context, "语音助手恢复未完成，请点「应用设置」再试。"));
            } finally {
                Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=end");
            }
        });
    }

    @Override
    protected void onPause() {
        observer.stop();
        super.onPause();
    }

    @Override
    protected void onStop() {
        PairingSetup.state(this).unregisterOnSharedPreferenceChangeListener(listener);
        pairingSetup.cancel("配对已停止，请重新输入系统显示的配对码。");
        super.onStop();
    }

    private void refresh() {
        boolean granted = PowerFixSettings.hasPermission(this);
        boolean wirelessSupported = Build.VERSION.SDK_INT >= 30;
        boolean chooseGoogle = wirelessSupported && PowerFixSettings.canChooseDefault(this)
                && PowerFixSettings.wantsGoogle(this) && PowerFixSettings.googleIsAvailable(this);
        String message = granted ? chooseGoogle ? "已获得写入权限。配对后可自动选 Google。" : "已获得系统设置写入权限。"
                : wirelessSupported ? "首次使用需要在手机上配对并授权。"
                : "此版本的系统需要通过 ADB 授权，手机内配对支持 Android 11 及以上。";
        String last = PairingSetup.state(this).getString("status", "");
        if (!last.isEmpty()) {
            message += "\n" + last;
        }
        if (Maintenance.isEnabled(this) && Build.VERSION.SDK_INT >= 28
                && getSystemService(ActivityManager.class).isBackgroundRestricted()) {
            message += "\n系统限制了 PowerFix 在后台运行，自动检查可能延迟。";
        }
        status.setText(message);
        apply.setVisibility(granted && !chooseGoogle ? View.VISIBLE : View.GONE);
        pairing.setVisibility(wirelessSupported && (!granted || chooseGoogle) ? View.VISIBLE : View.GONE);
        boolean googleSelected = PowerFixSettings.googleIsSelected(this);
        hyperOsRepair.setVisibility(PowerFixSettings.isHyperOs()
                && PowerFixSettings.canChooseDefault(this) && PowerFixSettings.googleIsAvailable(this)
                ? View.VISIBLE : View.GONE);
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
            PairingSetup.setStatus(this, "请到系统设置的应用管理中打开 Google 的应用信息。");
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (ActivityNotFoundException | SecurityException error) {
            PairingSetup.setStatus(this, "请在系统设置中搜索「无障碍」。");
        }
    }

    private void openBackgroundAutostartSettings() {
        try {
            startActivity(new Intent("miui.intent.action.OP_AUTO_START")
                    .setPackage("com.miui.securitycenter"));
            return;
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // Some HyperOS versions expose autostart in application details instead.
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException | SecurityException error) {
            PairingSetup.setStatus(this, "请在系统设置中搜索「后台自启动」。");
        }
    }

    private void openPairingSettings() {
        for (String action : new String[]{"android.settings.WIRELESS_DEBUGGING_SETTINGS",
                Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, Settings.ACTION_DEVICE_INFO_SETTINGS}) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                // ROMs can expose a different subset of Settings entry points.
            }
        }
        PairingSetup.setStatus(this, "请在系统设置中搜索「无线调试」。");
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
        pairingSetup.start(input, pairingPort);
    }

    private void applySettings() {
        Context context = getApplicationContext();
        PowerFixSettings.WORKER.execute(() -> {
            String message;
            try {
                PowerFixSettings.apply(context);
                message = "设置已应用。请试一次长按电源键。";
            } catch (RuntimeException error) {
                Log.e(PowerFixSettings.TAG, "[reset] trigger=apply action=null step=handle result=FAILED", error);
                message = error instanceof IllegalStateException ? error.getMessage()
                        : "应用设置失败，请检查权限和手机的系统限制。";
            }
            String result = message;
            runOnUiThread(() -> PairingSetup.setStatus(context, result));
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
