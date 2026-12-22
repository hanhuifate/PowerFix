package com.operit.powerfix;

import java.net.URI;

public final class UpdateRulesTest {
    private static void check(boolean valid) { if(!valid) throw new AssertionError(); }
    public static void main(String[] args) {
        check(UpdateRules.compare("v3.10","3.9.9")>0);
        check(UpdateRules.compare("v3.5","3.5.0")==0);
        check(UpdateRules.compare("v2.1","3.5")<0);
        check(UpdateRules.compare("3.5.1","3.5")>0);
        check(UpdateRules.url("v3.5").equals("https://github.com/hanhuifate/PowerFix/releases/download/v3.5/PowerFix-v3.5.apk"));
        for(String bad:new String[]{"3.5-beta","latest","../3.5","v03","3.5/xx","2.2.2.2.2","1.9999999"}) {
            try { UpdateRules.url(bad); throw new AssertionError(bad); }
            catch(IllegalArgumentException ok) {}
        }
        check("v2.1".equals(UpdateRules.redirectTag(UpdateRules.REPO+"/releases/tag/v2.1")));
        for(String bad:new String[]{null,"http://github.com/hanhuifate/PowerFix/releases/tag/v4.0",
                UpdateRules.REPO+"/releases/tag/v3.6-rc1",UpdateRules.REPO+"/releases/tag/v3.6?x",
                "https://github.com/another/PowerFix/releases/tag/v3.6"}) {
            try { UpdateRules.redirectTag(bad); throw new AssertionError(bad); }
            catch(IllegalArgumentException ok) {}
        }
        check(UpdateRules.assetHost(URI.create("https://release-assets.githubusercontent.com/x")));
        for(String bad:new String[]{"http://release-assets.githubusercontent.com/x","https://objects.githubusercontent.com.evil.example/x",
                "https://user@objects.githubusercontent.com/x","https://objects.githubusercontent.com:8000/x"})
            check(!UpdateRules.assetHost(URI.create(bad)));
        check(UpdateRules.hex(new byte[]{0,1,10,-1}).equals("00010aff"));
        System.out.println("Update rules passed");
    }
}
