package com.operit.phonemcp;

final class PromptPolicy {
    static boolean system(String pkg){
        return pkg!=null && pkg.matches("android|com[.](android|google[.]android)[.](intentresolver|permissioncontroller)|com[.]miui[.](securitycenter|xspace)");
    }
    static boolean consent(String label){
        return label.matches("(?i)允许|允许本次|仅此一次|仅在使用该应用时允许|使用应用时允许|始终|Allow|While using the app|Only this time|Always");
    }
    static boolean permitted(String label,boolean permission,String app){
        if(label.matches("(?i)取消|稍后|暂不|关闭|拒绝|不允许|Cancel|Deny|Don.t allow|Not now"))return true;
        if(permission)return consent(label) && !label.matches("(?i)始终|Always");
        return label.matches("(?i)仅此一次|始终|Just once|Always|原应用|应用双开|双开|主应用")
                || (!app.isEmpty() && (label.equals(app) || label.equals(app+"分身") || label.equals(app+"(分身)")));
    }
}
