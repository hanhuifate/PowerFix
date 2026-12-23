package com.operit.powerfix;

import com.operit.powerfix.WirelessAdbSetup.Selection;
import com.operit.powerfix.PowerFixSettings.Shortcut;

public final class ApplyTest {
    private static int checks;
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("apply " + (checks + 1));
        checks++;
    }
    public static void main(String[] args) {
        String xiaoAi = "launch_voice_assistant";
        check(PowerFixSettings.Shortcut.inspect(true,true,()->xiaoAi)==Shortcut.State.CONFLICT);
        check(PowerFixSettings.Shortcut.inspect(false,true,()->xiaoAi)==Shortcut.State.CLEAR);
        check(PowerFixSettings.Shortcut.inspect(true,false,()->xiaoAi)==Shortcut.State.CLEAR);
        check(PowerFixSettings.Shortcut.inspect(true,true,()->{throw new SecurityException();})==Shortcut.State.UNKNOWN);
        for (String value : new String[]{null, "", " "}) {
            check(PowerFixSettings.Shortcut.inspect(true,true,()->value)==Shortcut.State.UNKNOWN);
        }
        for (String value : new String[]{"none", "launch_google_search", "mi_pay", "launch_camera", "custom"}) {
            check(PowerFixSettings.Shortcut.inspect(true,true,()->value)==Shortcut.State.CLEAR);
        }
        check(BootActivity.needsWireless(false, false, false, false));
        check(!BootActivity.needsWireless(true, false, false, false));
        check(BootActivity.needsWireless(true, true, false, false));
        check(BootActivity.needsWireless(true, false, true, false));
        check(!BootActivity.needsWireless(true, false, true, true));
        check(!BootActivity.needsWireless(true, false, false, true));
        check(WirelessAdbSetup.canApply(Selection.CURRENT));
        check(WirelessAdbSetup.canApply(Selection.GOOGLE));
        check(!WirelessAdbSetup.canApply(Selection.ROLE_CONFLICT));
        check(!WirelessAdbSetup.canApply(Selection.ROLE_NOT_CHANGED));
        check(RelayRestore.needsStart(true, true, true, true, false, 0));
        check(!RelayRestore.needsStart(false, true, true, true, false, 0));
        check(!RelayRestore.needsStart(true, false, true, true, false, 0));
        check(!RelayRestore.needsStart(true, true, false, true, false, 0));
        check(!RelayRestore.needsStart(true, true, true, false, false, 0));
        check(!RelayRestore.needsStart(true, true, true, true, true, 0));
        check(!RelayRestore.needsStart(true, true, true, true, false, 3));
        check(XiaoAiRelay.voiceStatus(null).isEmpty());
        check(XiaoAiRelay.voiceStatus("unknown").isEmpty());
        check(WirelessAdbSetup.RelayFailure.reason("EXIT_11").contains("快捷方式")
                || WirelessAdbSetup.RelayFailure.reason("EXIT_11").contains("数字助理"));
        check(XiaomiDevice.secondarySwitchAllowsWake(null));
        check(XiaomiDevice.secondarySwitchAllowsWake(" "));
        check(XiaomiDevice.secondarySwitchAllowsWake("1"));
        check(!XiaomiDevice.secondarySwitchAllowsWake("0"));
        check(!XiaomiDevice.secondarySwitchAllowsWake("bad"));
        check(XiaomiDevice.family("Xiaomi", "Xiaomi"));
        check(XiaomiDevice.family("Xiaomi", "Redmi"));
        check(XiaomiDevice.family("blackshark", "blackshark"));
        check(!XiaomiDevice.family("Google", "google"));
        check(XiaomiDevice.hyperOsIncremental("OS3.0.2.0.WPRCNXM"));
        check(XiaomiDevice.hyperOsIncremental("V816.0.7.0.UNACNXM"));
        check(!XiaomiDevice.hyperOsIncremental("V14.0.8.0.TKHCNXM"));
        check(XiaomiDevice.relayShortcutReady("none"));
        check(XiaomiDevice.relayShortcutReady("launch_google_search"));
        check(!XiaomiDevice.relayShortcutReady("launch_voice_assistant"));
        check(!XiaomiDevice.relayShortcutReady("custom"));
        check(!XiaomiDevice.relayShortcutReady(null));
        check(WirelessAdbSetup.RelayFailure.reason("EXIT_12").contains("时长"));
        check(WirelessAdbSetup.RelayFailure.reason("EXIT_13").contains("550"));
        check(!WirelessAdbSetup.RelayFailure.reason("arbitrary output").contains("arbitrary"));
        for (String event : new String[]{"IDLE", "UNCONFIRMED", "SCREEN_GUARD", "ASSISTANT_GUARD", "AUDIO_GUARD", "POWER_GUARD", "PRE", "WINDOW_ONLY", "WINDOW_OPEN", "LATE",
                "GUARD", "RECHECK", "WAKE_FAILED", "NOT_AWAKE", "STOP_FAILED", "INPUT_FAILED", "SENT"}) {
            check(!XiaoAiRelay.voiceStatus(event).isEmpty());
        }
        System.out.println(checks + " setup routing checks passed");
    }
}
