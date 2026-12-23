package com.operit.powerfix;

public final class WakePermissionRulesTest {
    public static void main(String[] args) {
        String output="MIUIOP(10020): allow; rejectTime=1s ago\r\nMIUIOP(10021): ignore\nPOWERFIX_SELF\r\nMIUIOP(10021): allow";
        if(!Boolean.TRUE.equals(WakePermissionRules.value(output,false,10020))
                || !Boolean.FALSE.equals(WakePermissionRules.value(output,false,10021))
                || !Boolean.TRUE.equals(WakePermissionRules.value(output,true,10021))
                || WakePermissionRules.value(output,true,10020)!=null
                || WakePermissionRules.value("MIUIOP(10021): allow",true,10021)!=null
                || WakePermissionRules.value("MIUIOP(10021): default\nPOWERFIX_SELF",false,10021)!=null
                || WakePermissionRules.xiaoOff("custom")!=null
                || WakePermissionRules.xiaoOff(null)!=null
                || !Boolean.FALSE.equals(WakePermissionRules.xiaoOff("launch_voice_assistant"))
                || !Boolean.TRUE.equals(WakePermissionRules.xiaoOff("launch_google_search"))
                || !Boolean.TRUE.equals(WakePermissionRules.xiaoOff("none"))) throw new AssertionError();
        System.out.println("Wake permission routing and unknown-state checks passed");
    }
}
