package com.operit.phonemcp;

public final class BridgeHealthTest {
    static int n;
    static void check(boolean ok) {
        if(!ok) throw new AssertionError("MCP check "+n);
        n++;
    }
    public static void main(String[] args) {
        check(!BridgeHealth.knownTool(null) && !BridgeHealth.knownTool("phone_bad"));
        for (String t : new String[]{"apps","launch","open","screen","tap","click","scroll","display","search","back","device","shop","ocr","ocr_click"})
            check(BridgeHealth.knownTool("phone_"+t));
        for(String tool:new String[]{"phone_ready","phone_query","phone_act","phone_find"})
            check(BridgeHealth.knownTool(tool));
        check(!BridgeRules.allowed("com.operit.phonemcp"));
        BridgeHealth h=new BridgeHealth();
        check(!h.online() && h.summary(true,true).isEmpty());
        h.connected(true);
        check(h.summary(true,true).contains("密钥"));
        h.initialized();
        check(h.summary(true,true).contains("握手"));
        h.listed();
        check(h.summary(true,true).contains("列表"));
        h.result("phone_search","stale_target");
        check(h.summary(true,true).contains("重新读屏"));
        check(!h.summary(true,false).contains("phone_search"));
        h.result("phone_tap","private data");
        check(!h.summary(true,true).contains("private"));
        h.result("secret","secret");
        check(!h.summary(true,true).contains("secret"));
        for (int delay : new int[]{1,2,4,8,16,30,30}) check(h.disconnected()==delay);
        h.connected(false);
        check(h.summary(false,true).contains("中转"));
        check(h.disconnected()==1);
        h.listed();
        h.connected(true);
        check(h.summary(true,true).contains("列表"));
        h.disconnected();
        h.connected(false);
        check(h.summary(true,true).contains("尚未"));
        check(!BridgeRules.rotateKey("a","a",true,true));
        check(BridgeRules.rotateKey("a","b",false,false));
        check(BridgeRules.rotateKey("a","a",false,true));
        check(!BridgeRules.rotateKey("a","a",true,false));
        check(!BridgeRules.rotateKey("a","a",false,false));
        System.out.println(n+" MCP connection, diagnostic privacy and key rotation checks passed");
    }
}
