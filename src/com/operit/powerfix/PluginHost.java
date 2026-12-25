package com.operit.powerfix;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

/** Detect and open the standalone Phone MCP plugin. */
final class PluginHost {
    static final String PACKAGE = "com.operit.phonemcp";
    static final String OPEN = "com.operit.phonemcp.OPEN";
    static final String RELEASES = "https://github.com/hanhuifate/PowerFix/releases";

    static boolean installed(Activity activity) {
        try {
            activity.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    static boolean open(Activity activity) {
        if (!installed(activity)) return false;
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(PACKAGE);
        if (launch == null) launch = new Intent(OPEN).setPackage(PACKAGE);
        try {
            activity.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Toast.makeText(activity, "无法打开手机 MCP 插件。", Toast.LENGTH_LONG).show();
            return false;
        }
    }

    static void install(Activity activity) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES)));
        } catch (ActivityNotFoundException missing) {
            Toast.makeText(activity, "请从 PowerFix 发布页安装手机 MCP 插件。", Toast.LENGTH_LONG).show();
        }
    }

    static void accessibility(Activity activity) {
        try { activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        catch (RuntimeException e) {
            Toast.makeText(activity, "请在无障碍设置中开启「手机 MCP 控制」。", Toast.LENGTH_LONG).show();
        }
    }

    static void appDetails(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", PACKAGE, null)));
        } catch (RuntimeException unavailable) {
            Toast.makeText(activity, "请在系统应用管理中打开手机 MCP。", Toast.LENGTH_LONG).show();
        }
    }

    private PluginHost() {}
}
