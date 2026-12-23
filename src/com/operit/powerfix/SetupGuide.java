package com.operit.powerfix;

import android.app.Activity;
import android.app.Dialog;
import android.os.Build;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class SetupGuide {
    static final String DEVICE_ACTIONS = "可以直接让 Gemini 设置闹钟、开关手电筒、调节音量或打开 App。无需开启手机 MCP。";
    static final String DEVICE_LINK = "在手机上打开 Gemini，点菜单 → 自定义 → 连接器，找到「设备助手」（原名「实用程序」）。如果显示「Disconnect」或「断开连接」，说明已关联，无需点击。找不到「自定义」时先点「更多」。";
    private static final String GRANT =
            "adb shell pm grant com.operit.powerfix android.permission.WRITE_SECURE_SETTINGS";

    static void computer(PowerFixUi ui, LinearLayout parent) {
        ui.title(parent, "用电脑授权", 17, 12);
        ui.body(parent, "手机打开 USB 调试并允许自己的电脑连接后，在电脑的 ADB 终端执行以下命令。", 6);
        TextView command = ui.text(parent, GRANT, 14, ui.primary, 8);
        command.setTextIsSelectable(true);
        ui.body(parent, "回到 PowerFix，选好数字助理后点「应用设置」。", 8);
    }

    static void mcp(PowerFixUi ui, LinearLayout parent) {
        ui.step(parent,1,"开启手机控制","展开「扩展功能」最下方的「手机 MCP」，打开「PowerFix 手机控制」，在系统无障碍的已下载应用中允许同名服务。基础控制无需无线调试。");
        if(PowerFixSettings.isXiaomi())
            ui.body(parent,"首页展开「唤醒权限检查」，点「PowerFix · 后台弹出界面」并允许，否则可能无法切换应用。要重启恢复，再到「助手唤醒 → 后台维护」允许后台自启动。",6);
        ui.step(parent,2,"选择连接方式","首次试用选「临时隧道」，每次启动会换地址。长期使用选「固定域名」，先把独立的 powerfix-tunnel.json 放入 Android/data/com.operit.powerfix/files，再点「导入独立隧道」。自建中转需填手机专用地址。");
        ui.step(parent,3,"核对范围并启动","在「应用范围与高级选项」去掉敏感应用。「屏幕操作」选只读、逐次确认或自动放行。后两项包含搜索、点击、加购和进入结算页，下单和付款由你完成。点「启动手机 MCP」确认，等上线后复制 Gemini 连接地址。自建中转请用服务端的对话地址。");
        ui.step(parent,4,"Gemini 网页版授权","进入「设置 → 关联应用 → 添加自定义应用」，粘贴完整地址并连接。");
        ui.text(parent,"用鼠标左键点击「可执行操作」，改为「允许」。",16,ui.primary,6);
        ui.body(parent,"这项权限由 Gemini 管理，与手机上的自动放行分开。若没有此选项，按网页实际提示确认。完整地址含密钥，只填连接器，别发到聊天里。",5);
        ui.step(parent,5,"发一条测试指令","手机解锁，在新对话 @PowerFix Phone Bridge，发送「打开计算器，点一次数字 7，再读屏确认」。操作模式下，Android 14 及以上在控件不可用时默认回退本机 OCR。截图留在手机，识别文字和位置会交给助手。");
        ui.body(parent,"固定域名可选「重启解锁后恢复」。出现 404 时检查是否更改了应用范围或读写权限，重新复制完整地址添加。点「立即断开」会取消自动恢复。",8);
    }

    static Dialog show(Activity activity, PowerFixUi ui) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle("使用指南");
        LinearLayout guide = ui.column(null, 0);
        guide.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
        LinearLayout heading = ui.row(guide, 0);
        ui.stretch(ui.title(heading, "使用指南", 22, 0));
        ui.link(heading, "关闭", dialog::dismiss)
                .setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        ScrollView scroll = new ScrollView(activity);
        guide.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout content = ui.column(null, 0);
        content.setPadding(0, 0, 0, ui.dp(12));
        scroll.addView(content);
        ui.step(content, 1, "选好唤醒方式", XiaoAiRelay.supported() && XiaoAiRelay.hasXiaoAi(activity)
                ? "先关闭「长按电源键唤醒小爱」。要用「小爱同学」，请保留小爱的「语音唤醒」，再勾选「小爱转接」。"
                : PowerFixSettings.isXiaomi() ? "关闭「长按电源键唤醒小爱」，再选好默认数字助理。" : "在系统设置里选好默认数字助理。");
        ui.step(content, 2, "点「应用设置」", Build.VERSION.SDK_INT >= 30
                ? "首次配对时，打开无线调试，点「使用配对码配对设备」。保留弹窗，在 PowerFix 通知里发送六位码。"
                : "首次使用需用电脑授权。");
        ui.step(content, 3, "长按电源键试试", XiaoAiRelay.supported()
                ? "转接启动后可以关闭无线调试。想在重启后自动恢复，请允许后台自启动，并开启首页的「重启后自动恢复转接」。"
                : "授权后可以关闭无线调试。");
        ui.divider(content, 14);
        if (XiaoAiRelay.supported()) {
            LinearLayout circle=ui.disclosure(content,"如何开启即圈即搜？",false);
            ui.body(circle,"在主用户下将 Google 设为默认数字助理，开启「使用屏幕和应用数据」。勾选「长按底边即圈即搜」，选择时长后点「应用设置」，按提示完成本机配对。不需要小爱、无障碍或手机 MCP。",0);
            ui.body(circle,"解锁后长按当前画面最底边中央。屏幕转向时先松手再按。辅助进程只在本机判定触摸动作，圈搜由 Google 处理画面。设备不支持读取触控事件、找不到可用触控屏或 Google 不支持圈搜时可能无法使用。",6);
        }
        if(PowerFixSettings.isXiaomi()) {
            LinearLayout lock=ui.disclosure(content,"如何在息屏时唤醒 Gemini？",false);
            ui.body(lock,"首页展开「息屏唤醒」，点「打开 Google 锁屏显示权限」，把 Google 的「锁屏显示」设为允许。再到 Gemini 设置，开启「在锁屏状态下使用 Gemini」。",0);
            if(XiaoAiRelay.supported() && PowerFixSettings.isHyperOs()) {
                ui.body(lock,"打开「息屏唤醒补救」。要用语音，再勾选「小爱转接」并开启小爱原生语音唤醒。点「应用设置」完成本机配对。",6);
                ui.body(lock,"息屏后长按电源键约 1 秒再松开，或喊「小爱同学」。重启后先解锁一次，等待脚本恢复。涉及隐私的请求可能需要解锁，手机 MCP 仍暂停。",6);
            }
        }
        LinearLayout permissions = ui.disclosure(content, "需要哪些权限？", false);
        ui.body(permissions, "写入权限用于设置电源键和助理。通知用于回复配对码。", 0);
        if (PowerFixSettings.isXiaomi()) ui.body(permissions, "首页「唤醒权限检查」可核对 Google 锁屏显示、Google 与 PowerFix 的后台弹出界面、后台自启动和 Google 省电策略。打勾的项目无需重复授权。", 8);
        ui.body(permissions, "「PowerFix 助手修复」用于即时修复和轻振。「PowerFix 手机控制」用于 MCP 读屏和操作。按需分别开启。", 8);
        ui.body(permissions, "「扩展功能」可单独管理 Google 权限。只有选择导入联系人时，PowerFix 才会请求读取通讯录。", 8);
        ui.body(permissions,"「扩展功能 → 检查更新」仅在点按后访问 GitHub。安装新版时按系统提示允许此来源并确认安装。",8);
        LinearLayout device = ui.disclosure(content,"如何让 Gemini 控制手机基础功能？",false);
        ui.body(device,DEVICE_ACTIONS,0);
        ui.body(device,DEVICE_LINK,8);
        ui.body(device,"手电筒和音量控制需要把 Google 设为默认数字助理。可在「扩展功能 → Gemini 设备助手」查看和设置。",8);
        mcp(ui,ui.disclosure(content,"如何接入 Gemini 网页版？",false));
        LinearLayout help = ui.disclosure(content, "配对遇到问题？", false);
        if (Build.VERSION.SDK_INT >= 30) {
            ui.body(help, "连上 Wi-Fi。找不到开发者选项时，在「关于手机」连续点按系统版本号。", 0);
            ui.body(help, "系统移除配对后，在「进阶选项 → 管理无线配对」点「重新配对」。", 6);
        }
        computer(ui, help);
        dialog.setContentView(guide);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(ui.round(ui.surface, 22));
        dialog.show();
        int width = activity.getResources().getConfiguration().screenWidthDp;
        int height = activity.getResources().getConfiguration().screenHeightDp;
        window.setLayout(ui.dp(Math.min(490, width - 32)), ui.dp(Math.min(540, height - 48)));
        return dialog;
    }

    private SetupGuide() { }
}
