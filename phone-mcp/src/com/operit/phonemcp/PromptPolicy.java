package com.operit.phonemcp;

import java.util.Locale;

final class PromptPolicy {
    static boolean launchWindow(int activity,int dialog,long age,boolean caller,boolean target,boolean focused){
        if(activity<0 || dialog<0 || age<0 || age>=5000 || !target)return false;
        return activity==dialog || (caller && focused);
    }
    static int wakeChoice(String pkg,java.util.List<String> labels,boolean verified,boolean sensitive){
        if(!verified || sensitive || !"com.miui.securitycenter".equals(pkg) || labels.size()!=2)return -1;
        for(int i=0;i<2;i++){
            if(labels.get(i).trim().matches("(?i)始终允许|始終允許|Always allow")
                    && labels.get(1-i).trim().matches("(?i)拒绝|拒絕|Deny"))return i;
        }
        return -1;
    }
    static boolean permanent(String text){
        return text!=null && text.trim().matches("(?i)始终|始终允许|始終允許|始终打开|Always|Always allow");
    }
    static int launchChoice(String pkg,String app,java.util.List<String> labels,boolean launch){
        if(!system(pkg) || app==null || app.isEmpty())return -1;
        int found=-1;
        for(int i=0;i<labels.size();i++){
            String t=labels.get(i).trim();
            if(permanent(t)||consent(t)||isDangerousText(t)||isPermissionText(t))return -1;
            boolean primary=isChooserPackage(pkg) && (t.equals(app)||t.equals(app+"（主应用）")||t.equals(app+"(主应用)"));
            boolean open=launch && t.matches("(?i)打开|继续打开|确认打开|立即打开|開啟|打開|繼續開啟|確認開啟|Open");
            if(!primary && !open)continue;
            if(found>=0)return -1;
            found=i;
        }
        return found;
    }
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
        return label!=null && label.trim().matches("(?i)允许|始终允许|始終允許|允许本次|仅本次允许|允许一次|仅此一次|仅在使用该应用时允许|仅在使用中允许|使用应用时允许|使用时允许|始终|同意并继续|Allow|Always allow|While using the app|Only this time|Allow once|Always");
    }
    static boolean dismiss(String label){
        return label!=null && label.trim().matches("(?i)取消|稍后|暂不|以后再说|跳过|关闭|返回|拒绝|拒絕|不允许|仅拒绝|不了|Cancel|Deny|Don.?t allow|Not now|No thanks|Dismiss|Close|Skip");
    }
    static boolean isPermissionText(String text){
        return text!=null && text.matches("(?is).*(權限|聯絡人|麥克風|相機|簡訊|無障礙|儲存空間|權限管理|权限|定位|位置信息|相机|摄像头|麦克风|录音|通讯录|联系人|通话记录|短信|存储|照片和视频|媒体|相册|剪贴板|通知权限|悬浮窗|无障碍|安装未知应用|permission|location|camera|microphone|contacts|call logs|sms|storage|photos|clipboard|notifications|overlay|accessibility).*");
    }
    static boolean isLaunchText(String text){
        return text!=null && text.matches("(?is).*(選擇應用|是否開啟|想要開啟|請求開啟|选择应用|选择要打开|打开方式|使用以下|应用双开|选择要使用|选择分身|Open with|Choose an app|双开应用|想要打开|正在打开|请求打开|是否打开|是否允许.*打开|complete action).*");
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
        if(t.matches("(?i)仅此一次|仅一次|始终|始终打开|開啟|打開|繼續開啟|確認開啟|打开|继续|继续打开|确认打开|立即打开|确定|Just once|Always|Open|Continue|OK|原应用|主应用|主空间|应用双开|双开应用|双开空间|双开|应用分身|分身|Dual apps?"))
            return true;
        return launchConfirm && consent(t);
    }
    static boolean isChooserPackage(String pkg){
        if(pkg==null)return false;
        String p=pkg.toLowerCase(Locale.ROOT);
        return p.equals("android") || p.contains("intentresolver") || p.contains("xspace") || p.contains("doubleapp");
    }
}
