package com.operit.powerfix;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;

final class ExtensionPanel {
    static final int CONTACTS = 303;
    private static final String GOOGLE = PowerFixSettings.GOOGLE_PACKAGE;
    private static final String ENABLED = "import_enabled";
    private static final String LISTENER = "enabled_notification_listeners";
    private final Activity activity;
    private final PowerFixUi ui;
    private final SharedPreferences preferences;
    private final Switch importer;
    private final Button generate, ownSettings;
    private final TextView note;
    private final ContactPicker picker;
    private final BridgePanel bridge;
    private final GithubUpdate updatesPanel;
    private final ArrayList<Runnable> updates = new ArrayList<>();
    private boolean syncing;

    ExtensionPanel(Activity a, PowerFixUi ui, LinearLayout page) {
        activity = a;
        this.ui = ui;
        preferences = a.getSharedPreferences("contact_import", 0);
        picker = new ContactPicker(a, ui, this::refresh);
        LinearLayout heading=ui.row(page,0);
        ui.stretch(ui.title(heading, "扩展功能", 23, 0));
        updatesPanel = new GithubUpdate(a,ui,heading,page);
        addDeviceAssistance(page);
        LinearLayout card = ui.disclosure(ui.panel(page,14), "导入本机联系人",false);
        importer = ui.toggle(card, "允许选择联系人", false);
        ui.body(card, "Google 通讯录可能缺少本机联系人。授权后，选择姓名和号码，复制提示词，在 Gemini 普通对话中粘贴并发送。", 3);
        generate = ui.primary(card, "获取一键导入提示词", this::startPicker);
        note = ui.feedback(card);
        ownSettings = ui.link(card, "管理 PowerFix 通讯录权限", () -> details(a.getPackageName()));
        ui.body(card, "PowerFix 不上传或保存联系人。发送后，所选数据将交给 Google 处理。导入需 Gemini 支持并关联「通讯录」，请核对结果。", 4);
        importer.setOnCheckedChangeListener((v, enabled) -> {
            if (syncing) return;
            if (enabled && !granted()) {
                v.setChecked(false);
                a.requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, CONTACTS);
                return;
            }
            setEnabled(enabled);
        });
        LinearLayout google = ui.panel(page,14);
        ui.section(google,"Google 应用权限");
        ui.body(google,"点权限名称进入系统授权，返回后刷新。仅按需开启，Gemini 中还需关联相应应用。",0);
        LinearLayout calls = ui.disclosure(google,"电话、短信与通知",false);
        permission(calls, "读取通讯录", "按姓名匹配本机联系人。", "READ_CONTACTS", "CONTACTS");
        permission(calls, "拨打电话", "通过默认电话应用拨号。", "CALL_PHONE", "PHONE");
        permission(calls, "通话记录", "辅助识别要联系的人。", "READ_CALL_LOG", "CALL_LOG");
        permission(calls, "发送短信", "使用默认短信应用，不含 QQ 和微信。", "SEND_SMS", "SMS");
        permission(calls, "通知访问", "可读取通知内容，部分消息支持快捷回复。", LISTENER, null);
        LinearLayout device = ui.disclosure(google,"语音、相机与系统权限",false);
        permission(device, "修改系统设置", "允许修改亮度等部分系统设置。", "WRITE_SETTINGS", null);
        permission(device, "麦克风", "语音对话与指令。", "RECORD_AUDIO", "MICROPHONE");
        permission(device, "相机", "用镜头提问或进行视觉对话。", "CAMERA", "CAMERA");
        permission(device, "精确位置", "查询附近地点、获取出行建议。", "ACCESS_FINE_LOCATION", "LOCATION");
        if (Build.VERSION.SDK_INT >= 31)
            permission(device, "附近设备", "允许 Google 连接已配对的蓝牙设备。", "BLUETOOTH_CONNECT", "NEARBY_DEVICES");
        permission(device, "读取日历", "访问本机日程。Google 日历需另行关联。", "READ_CALENDAR", "CALENDAR");
        bridge = new BridgePanel(a,ui,page);
    }

    private void addDeviceAssistance(LinearLayout page) {
        LinearLayout card = ui.panel(page,14);
        ui.section(card,"Gemini 设备助手");
        ui.body(card,SetupGuide.DEVICE_ACTIONS,0);
        LinearLayout help = ui.disclosure(card,"如何开启设备助手？",false);
        ui.body(help,SetupGuide.DEVICE_LINK,0);
        ui.external(help,"打开 Gemini",() -> ContactPicker.openGemini(activity));
        ui.body(help,"要开关手电筒、调节音量，请把系统默认数字助理设为 Google。",10);
        Button defaults = ui.link(help,"选择默认数字助理",() -> {
            if (!VoicePanel.openDefaultAssistant(activity))
                Toast.makeText(activity,"请在系统设置中搜索「数字助理」。",Toast.LENGTH_LONG).show();
        });
        updates.add(() -> {
            boolean selected;
            try { selected = PowerFixSettings.googleIsSelected(activity); }
            catch (SecurityException hidden) { selected = false; }
            defaults.setText(selected ? "默认数字助理  ✓ Google" : "选择默认数字助理");
            ui.secondaryStyle(defaults,selected);
            defaults.setCompoundDrawablesRelativeWithIntrinsicBounds(0,0,selected ? 0 : R.drawable.ic_external,0);
        });
        ui.body(help,"读或回复通知时，再到下方「电话、短信与通知」为 Google 开启通知访问。",8);
    }

    private boolean granted() {
        return activity.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    private void setEnabled(boolean enabled) {
        preferences.edit().putBoolean(ENABLED, enabled).apply();
        ui.show(note, "", ui.secondary);
        refresh();
    }

    void permissionResult() {
        setEnabled(granted());
        if (!granted()) ui.show(note, "未获得读取权限。可重新打开开关，或在系统中允许访问。", ui.danger);
    }

    private void startPicker() {
        if (!granted() || !preferences.getBoolean(ENABLED, false)) { refresh(); return; }
        picker.open();
    }

    void refresh() {
        syncing = true;
        try {
            boolean enabled = granted() && preferences.getBoolean(ENABLED, false);
            if (!enabled) {
                picker.close();
                if (preferences.getBoolean(ENABLED, false))
                    preferences.edit().remove(ENABLED).apply();
            }
            importer.setChecked(enabled);
            generate.setVisibility(enabled ? View.VISIBLE : View.GONE);
            generate.setEnabled(!picker.loading());
            generate.setText(picker.loading() ? "正在读取…" : "获取一键导入提示词");
            ownSettings.setVisibility(granted() || note.getVisibility() == View.VISIBLE ? View.VISIBLE : View.GONE);
            bridge.refresh();
            for (Runnable update : updates) update.run();
        } finally { syncing = false; }
    }

    void backgroundStatus(Boolean allowed) { bridge.backgroundStatus(allowed); }

    void close() { picker.close(); bridge.close(); updatesPanel.close(); }

    private void permission(LinearLayout parent, String name, String help, String op, String group) {
        Button open = ui.link(parent, name, () -> manage(group,op));
        TextView hint = ui.body(parent, help, 0);
        updates.add(() -> {
            try {
                int uid = activity.getPackageManager().getApplicationInfo(GOOGLE, 0).uid;
                Boolean allowed = read(op, uid);
                open.setEnabled(true);
                ui.permissionButton(open,name,allowed);
                hint.setText(help);
            } catch (PackageManager.NameNotFoundException | SecurityException missing) {
                open.setEnabled(false);
                ui.secondaryStyle(open,true);
                open.setText(name);
                hint.setText("未检测到 Google 应用。");
            }
        });
    }

    private Boolean read(String op, int uid) {
        try {
            if (LISTENER.equals(op)) {
                String value = Settings.Secure.getString(activity.getContentResolver(), LISTENER);
                if (value == null) return null;
                for (String item : value.split(":")) {
                    ComponentName c = ComponentName.unflattenFromString(item);
                    if (c != null && GOOGLE.equals(c.getPackageName())) return true;
                }
                return false;
            }
            if ("WRITE_SETTINGS".equals(op)) {
                int mode = activity.getSystemService(AppOpsManager.class)
                        .checkOpNoThrow(AppOpsManager.OPSTR_WRITE_SETTINGS, uid, GOOGLE);
                if (mode == AppOpsManager.MODE_ALLOWED) return true;
                if (mode == AppOpsManager.MODE_IGNORED) return false;
                return null;
            }
            return activity.getPackageManager().checkPermission("android.permission." + op, GOOGLE)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException hidden) { return null; }
    }

    private void manage(String group, String op) {
        Intent intent;
        if (group != null) {
            intent = new Intent("android.intent.action.MANAGE_APP_PERMISSION")
                    .putExtra(Intent.EXTRA_PACKAGE_NAME, GOOGLE)
                    .putExtra("android.intent.extra.PERMISSION_GROUP_NAME", "android.permission-group." + group)
                    .putExtra("android.intent.extra.PERMISSION_NAME", "android.permission." + op);
        } else if (LISTENER.equals(op)) {
            intent = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        } else {
            intent = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:" + GOOGLE));
        }
        try { activity.startActivity(intent); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            details(GOOGLE);
            Toast.makeText(activity, "请在 Google 应用信息中管理该权限。", Toast.LENGTH_SHORT).show();
        }
    }

    private void details(String pkg) {
        try { activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))); }
        catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity, "请在系统设置中打开应用信息。", Toast.LENGTH_SHORT).show();
        }
    }
}
