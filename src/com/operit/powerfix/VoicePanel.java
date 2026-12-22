package com.operit.powerfix;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** User-opened diagnostics and links to Google's own voice settings. */
final class VoicePanel {
    private static final String GOOGLE = PowerFixSettings.GOOGLE_PACKAGE;
    private final Activity activity;
    private final PowerFixUi ui;
    private final TextView status, hint, error;
    private final LinearLayout details;
    private final TextView assistant, microphone, manager, capture, trigger;
    private final Button open, appInfo, defaults;

    VoicePanel(Activity activity, PowerFixUi ui, LinearLayout parent) {
        this.activity = activity;
        this.ui = ui;
        status = ui.title(parent, "", 17, 6);
        hint = ui.body(parent, "", 8);
        details = ui.column(parent, 8);
        assistant = row("默认助理");
        microphone = row("Google 麦克风");
        manager = row("热词检测管理");
        capture = row("热词音频采集");
        trigger = row("声音触发管理");
        error = ui.feedback(parent);
        open = ui.link(parent, "打开 Google 语音唤醒设置", this::openGoogleSettings);
        defaults = ui.link(parent, "选择默认数字助理", () -> {
            if (!openDefaultAssistant(activity)) {
                unavailable("请在系统设置中搜索「数字助理」。");
            }
        });
        appInfo = ui.link(parent, "打开 Google 应用信息", () -> {
            if (!launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", GOOGLE, null)))) {
                unavailable("请在应用管理中找到 Google。");
            }
        });
        ui.body(parent, "PowerFix 不使用麦克风。唤醒词由 Google 和系统检测。", 4);
    }

    // A package upgrade stops the obsolete v2.3 service. Retire only its own saved state.
    static void retireLocalWake(Context context) {
        SharedPreferences prefs = Maintenance.preferences(context);
        if (!prefs.contains("voice_wake_phrase")) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager notifications = context.getSystemService(NotificationManager.class);
            if (notifications != null) {
                try {
                    notifications.deleteNotificationChannel("voice_wake");
                } catch (SecurityException ignored) {
                    // Some OEMs disallow channel maintenance. No component can post to it now.
                }
            }
        }
        prefs.edit().remove("voice_wake_phrase").apply();
    }

    private TextView row(String title) {
        LinearLayout row = ui.row(details, 6);
        ui.stretch(ui.body(row, title, 0));
        TextView value = ui.body(row, "", 0);
        value.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        return value;
    }

    void refresh() {
        NativeVoice info = NativeVoice.read(activity);
        boolean showDetails = true;
        boolean showSettings = true;
        boolean showInfo = false;
        boolean showDefaults = false;
        error.setVisibility(View.GONE);
        switch (info.state) {
            case MISSING:
                message("未找到 Google 应用", "请先安装或启用 Google 应用。仅安装 Gemini 可能缺少语音服务。");
                showDetails = showSettings = false;
                break;
            case DISABLED:
            case SERVICE_MISSING:
                message("Google 语音服务不可用", "请检查 Google 应用是否已启用，并更新到可用版本。");
                showInfo = true;
                showDetails = showSettings = false;
                break;
            case SYSTEM_REQUIRED:
            case SYSTEM_RESTRICTED:
                return; // BootActivity hides the entire unsupported section.
            case SELECT_GOOGLE:
                message("先选择 Google", "将 Google 设为默认数字助理，再在 Google 中选用 Gemini。");
                showDefaults = true;
                break;
            case SYNC_SERVICE:
                message("语音服务与 Google 不一致", "请确认默认数字助理是 Google，再在首页点「应用设置」。");
                showDefaults = true;
                break;
            case MICROPHONE:
                message("Google 缺少麦克风权限", "打开 Google 应用信息，在「权限」中允许麦克风，再返回检查。");
                showInfo = true;
                break;
            case CHECK_GOOGLE:
                message("在 Google 中确认", "打开「Hey Google」，按提示录入声音。开关是否可用由 Google 根据设备、账号和语言判断。");
                break;
            default:
                message("系统信息不可读", "请在 Gemini 设置中查看「Hey Google」和 Voice Match。");
                showDetails = false;
        }
        details.setVisibility(showDetails ? View.VISIBLE : View.GONE);
        if (showDetails) {
            ui.show(assistant, info.selected ? "Google" : "未选 Google", ui.ink);
            access(microphone, info.mic);
            access(manager, info.manager);
            access(capture, info.capture);
            access(trigger, info.trigger);
        }
        open.setVisibility(showSettings ? View.VISIBLE : View.GONE);
        defaults.setVisibility(showDefaults ? View.VISIBLE : View.GONE);
        appInfo.setVisibility(showInfo ? View.VISIBLE : View.GONE);
    }

    private void message(String heading, String body) {
        status.setText(heading);
        hint.setText(body);
    }

    private void access(TextView view, NativeVoice.Access access) {
        switch (access) {
            case GRANTED: ui.show(view, "已授权", ui.success); break;
            case DENIED: ui.show(view, "未授权", ui.danger); break;
            default: ui.show(view, "未查到", ui.secondary);
        }
    }

    private void openGoogleSettings() {
        if (!launch(new Intent(GOOGLE + ".action.HOTWORD_DETECTION_SETTINGS").setPackage(GOOGLE))
                && !launch(new Intent(GOOGLE + ".action.ASSISTANT_SETTINGS").setPackage(GOOGLE))) {
            unavailable("请打开 Gemini → 设置 → 无需动手打字，轻松与 Gemini 对话，查看 Voice Match。");
        }
    }

    static boolean openDefaultAssistant(Activity activity) {
        return launch(activity, new Intent("android.settings.VOICE_INPUT_SETTINGS"))
                || launch(activity, new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
    }

    private boolean launch(Intent intent) {
        return launch(activity, intent);
    }

    private static boolean launch(Activity activity, Intent intent) {
        try {
            activity.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException blocked) {
            return false;
        }
    }

    private void unavailable(String text) {
        ui.show(error, text, ui.danger);
    }
}
