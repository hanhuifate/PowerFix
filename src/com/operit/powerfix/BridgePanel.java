package com.operit.powerfix;

import android.app.Activity;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** PowerFix hosts the standalone Phone MCP plugin instead of running the bridge itself. */
final class BridgePanel {
    private final Activity a;
    private final PowerFixUi ui;
    private final TextView status;
    private final Button primary, secondary, accessibility, backgroundPermission;
    private android.app.AlertDialog dialog;

    BridgePanel(Activity a, PowerFixUi ui, LinearLayout page) {
        this.a = a;
        this.ui = ui;
        LinearLayout panel = ui.panel(page, 16);
        status = ui.feedback(panel);
        LinearLayout card = ui.disclosure(panel, "手机 MCP 插件", false);
        SetupGuide.mcp(ui, ui.disclosure(card, "配置与使用指南", false));
        ui.body(card, "读屏和操作已独立为「手机 MCP」插件。安装后像接入扩展一样打开即可，PowerFix 不再内置无障碍控制服务。", 0);
        primary = ui.primary(card, "打开手机 MCP", this::openOrInstall);
        secondary = ui.link(card, "安装或更新插件", () -> PluginHost.install(a));
        accessibility = ui.link(card, "打开无障碍设置", () -> PluginHost.accessibility(a));
        if (PowerFixSettings.isXiaomi()) {
            backgroundPermission = ui.link(card, "手机 MCP · 后台弹出界面", this::openBackgroundAccess);
            ui.body(card, "插件从后台切换应用时需要。请给「手机 MCP」允许，而不是只给 PowerFix。", 0);
        } else backgroundPermission = null;
        ui.body(card, "只用电源键唤醒、即圈即搜或小爱转接时，无需安装此插件。", 8);
        refresh();
    }

    void refresh() {
        boolean installed = PluginHost.installed(a);
        primary.setText(installed ? "打开手机 MCP" : "安装手机 MCP 插件");
        secondary.setVisibility(installed ? View.VISIBLE : View.GONE);
        accessibility.setVisibility(installed ? View.VISIBLE : View.GONE);
        if (backgroundPermission != null)
            backgroundPermission.setVisibility(installed ? View.VISIBLE : View.GONE);
        ui.show(status, installed ? "已接入手机 MCP 插件" : "未安装手机 MCP 插件",
                installed ? ui.success : ui.secondary);
    }

    void backgroundStatus(Boolean allowed) {
        if (backgroundPermission != null)
            ui.permissionButton(backgroundPermission, "手机 MCP · 后台弹出界面", allowed);
    }

    private void openOrInstall() {
        if (PluginHost.installed(a)) PluginHost.open(a);
        else PluginHost.install(a);
        refresh();
    }

    private void openBackgroundAccess() {
        if (!PluginHost.installed(a)) {
            PluginHost.install(a);
            return;
        }
        try {
            a.startActivity(new android.content.Intent("miui.intent.action.APP_PERM_EDITOR")
                    .setPackage("com.miui.securitycenter")
                    .putExtra("extra_pkgname", PluginHost.PACKAGE));
        } catch (RuntimeException missing) {
            PluginHost.appDetails(a);
            Toast.makeText(a, "请在手机 MCP 的权限页允许后台弹出界面", Toast.LENGTH_LONG).show();
        }
    }

    void close() {
        if (dialog != null) dialog.dismiss();
    }
}
