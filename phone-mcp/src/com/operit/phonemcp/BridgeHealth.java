package com.operit.phonemcp;

/** Session-only progress. Do not keep arguments, screen data, URLs or exception messages. */
final class BridgeHealth {
    private boolean online, initialized, listed, rotated;
    private String last="";
    private int retries;

    synchronized void connected(boolean addressChanged) {
        online=true;
        rotated = addressChanged && !initialized && !listed && last.isEmpty();
        retries=0;
    }
    synchronized int disconnected() {
        online=initialized=listed=false;
        last="";
        return Math.min(30,1 << Math.min(5,retries++));
    }
    synchronized void initialized() { initialized=true; rotated=false; }
    synchronized void listed() { listed=true; rotated=false; }
    static boolean knownTool(String tool) {
        return tool!=null && tool.matches("session_end|phone_(config|checkpoint|batch|prompt)|phone_(ready|find|act|query|apps|launch|open|screen|tap|click|scroll|display|search|back|device|shop|ocr|ocr_click|input|long_click|wait|global|swipe)");
    }
    synchronized void result(String tool, String status) {
        if (!knownTool(tool)) return;
        String detail;
        switch (status) {
            case "ok": detail="成功"; break;
            case "stale": case "stale_target": case "stale_or_disabled":
                detail="页面已变化，请重新读屏"; break;
            case "payment_blocked": detail="已拦截付费或下单风险"; break;
            case "stopped": detail="已急停，请在手机端重新连接"; break;
            case "declined": detail="手机端未批准"; break;
            case "foreground_not_confirmed": detail="未确认前台，请检查后台弹出权限"; break;
            case "manual": detail="已到需要本人操作的页面"; break;
            case "no_readable_controls": detail="没有可安全读取的控件"; break;
            case "app_not_authorized": detail="应用不在授权范围内"; break;
            case "query_not_verified": detail="未确认搜索词，已停止提交"; break;
            case "ambiguous": case "ambiguous_app": detail="匹配到多项，请指定目标"; break;
            case "not_found": detail="未找到目标"; break;
            case "search_unavailable": detail="请先打开搜索输入页"; break;
            case "read_only": detail="当前仅允许读取"; break;
            case "ocr_unavailable_or_target_changed": detail="OCR 不可用或目标已变，请重新读屏"; break;
            case "ocr_disabled_or_protected_app": detail="当前应用无法使用 OCR"; break;
            case "choose_with_phone_apps_then_phone_launch": detail="请先选择已授权的应用"; break;
            case "locked_status": detail="锁屏时已返回连接状态"; break;
            case "locked": detail="手机已锁定，解锁后再操作"; break;
            case "system_chooser_blocked": detail="请在手机上选择目标应用"; break;
            case "wait_timeout": detail="等待页面超时"; break;
            case "gesture_failed": detail="手势未完成，请核对界面"; break;
            case "blocked": detail="受限或目标不可用"; break;
            default: detail="未完成，请核对手机状态";
        }
        rotated=false;
        last=tool+" · "+detail;
    }
    synchronized boolean online() { return online; }
    synchronized String summary(boolean direct,boolean unlocked) {
        if(!online) return "";
        if(!unlocked) return "已连接，解锁后可操作屏幕。";
        if(rotated) return "固定域名未变，连接密钥已更新。请复制新地址，在客户端重新连接。";
        if(!last.isEmpty()) return "最近调用　"+last;
        if(!direct) return "已连接中转，等待工具调用。";
        if(listed) return "客户端已获取工具列表，等待首次调用。";
        if(initialized) return "已收到客户端握手，等待获取工具列表。";
        return "尚未收到客户端请求。已添加过的连接可直接调用 phone_device 验证。";
    }
}
