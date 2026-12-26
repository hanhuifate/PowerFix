package com.operit.phonemcp;

import java.util.Locale;

final class PromptPolicy {
    static boolean system(String pkg){
        if(pkg==null)return false;
        return pkg.matches(
                "android"
                +"|com[.](android|google[.]android)[.](intentresolver|permissioncontroller)"
                +"|com[.]miui[.](securitycenter|xspace|securityadd)"
                +"|com[.]lbe[.]security[.]miui"
                +"|com[.](oplus|coloros)[.]safecenter"
                +"|com[.](huawei|hihonor)[.]systemmanager"
                +"|com[.]vivo[.]permissionmanager|com[.]iqoo[.]secure");
    }
    static boolean consent(String label){
        return label!=null && label.trim().matches("(?i)允许|始终允许|允许本次|仅本次允许|允许一次|仅此一次|仅在使用该应用时允许|仅在使用中允许|使用应用时允许|使用时允许|始终|同意并继续|Allow|Always allow|While using the app|Only this time|Allow once|Always");
    }
    static boolean dismiss(String label){
        return label!=null && label.trim().matches("(?i)取消|稍后|暂不|以后再说|跳过|关闭|返回|拒绝|不允许|仅拒绝|不了|Cancel|Deny|Don.?t allow|Not now|No thanks|Dismiss|Close|Skip");
    }
    static boolean isPermissionText(String text){
        return text!=null && text.matches("(?is).*(权限|定位|位置信息|相机|摄像头|麦克风|录音|通讯录|联系人|通话记录|短信|存储|照片和视频|媒体|相册|剪贴板|通知权限|悬浮窗|无障碍|安装未知应用|permission|location|camera|microphone|contacts|call logs|sms|storage|photos|clipboard|notifications|overlay|accessibility).*");
    }
    static boolean isLaunchText(String text){
        return text!=null && text.matches("(?is).*(选择应用|选择要打开|打开方式|使用以下|应用双开|选择要使用|选择分身|Open with|Choose an app|双开应用|想要打开|正在打开|请求打开|是否打开|是否允许.*打开|complete action).*");
    }
    static boolean isDangerousText(String text){
        return text!=null && text.matches("(?is).*(卸载|清除数据|恢复出厂|永久删除|支付|扣款|转账|付款|密码|验证码|指纹|面容|人脸|生物识别|锁屏|设备管理|root|adb|usb调试|无障碍服务|uninstall|factory reset|payment|password|biometric|fingerprint|device admin).*");
    }
    static boolean appVariant(String label,String app){
        if(label==null || app==null || app.isEmpty())return false;
        String t=label.trim();
        return t.equals(app) || t.equals(app+"分身") || t.equals(app+"双开")
                || t.equals(app+"(分身)") || t.equals(app+"（分身）")
                || t.equals(app+"(双开)") || t.equals(app+"（双开）")
                || t.equals(app+"(应用双开)") || t.equals(app+"（应用双开）")
                || t.equals(app+"(主应用)") || t.equals(app+"（主应用）")
                || t.equals(app+" 分身") || t.equals(app+" 双开");
    }
    static boolean permitted(String label,boolean permission,String app){
        return permitted(label,permission,false,app);
    }
    static boolean permitted(String label,boolean permission,boolean launchConfirm,String app){
        if(label==null)return false;
        String t=label.trim();
        if(t.isEmpty() || t.length()>48)return false;
        if(dismiss(t))return true;
        if(permission)return consent(t) && !t.matches("(?i)始终|始终允许|Always|Always allow");
        if(appVariant(t,app))return true;
        if(t.matches("(?i)仅此一次|仅一次|始终|始终打开|打开|继续|继续打开|确认打开|立即打开|确定|Just once|Always|Open|Continue|OK|原应用|主应用|主空间|应用双开|双开应用|双开空间|双开|应用分身|分身|Dual apps?"))
            return true;
        return launchConfirm && consent(t);
    }
    static boolean isChooserPackage(String pkg){
        if(pkg==null)return false;
        String p=pkg.toLowerCase(Locale.ROOT);
        return p.equals("android") || p.contains("intentresolver") || p.contains("xspace") || p.contains("doubleapp");
    }
}
