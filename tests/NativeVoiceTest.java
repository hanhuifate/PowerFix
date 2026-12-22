package com.operit.powerfix;

import android.content.pm.PackageInfo;

import static com.operit.powerfix.NativeVoice.Access.*;
import static com.operit.powerfix.NativeVoice.State.*;

/** Verify conservative decisions without changing any actual assistant or microphone settings. */
public final class NativeVoiceTest {
    private static int count;

    private static void expect(Object actual, Object expected, String reason) {
        if (actual != expected) {
            throw new AssertionError(reason + " got " + actual + " expected " + expected);
        }
        count++;
    }

    public static void main(String[] args) {
        String[] names = {"other", "hotword"};
        int[] flags = {0, PackageInfo.REQUESTED_PERMISSION_GRANTED | 1};
        expect(NativeVoice.access(names, flags, "hotword"), GRANTED, "additional flags");
        expect(NativeVoice.access(names, flags, "other"), DENIED, "explicitly denied");
        expect(NativeVoice.access(names, flags, "missing"), UNKNOWN, "not declared");
        expect(NativeVoice.access(names, null, "hotword"), UNKNOWN, "redacted");
        expect(NativeVoice.access(null, flags, "hotword"), UNKNOWN, "no permissions");
        expect(NativeVoice.access(names, new int[]{0}, "hotword"), UNKNOWN, "truncated");

        NativeVoice info = new NativeVoice();
        info.selected = info.linked = true;
        info.mic = GRANTED;
        info.manager = info.capture = info.trigger = DENIED;
        expect(info.decide(true), SYSTEM_REQUIRED, "Google user install on restricted firmware");
        info.state = info.decide(true);
        expect(info.canShowPanel(), false, "hide unsupported panel");
        info.capture = info.trigger = GRANTED;
        expect(info.decide(true), SYSTEM_REQUIRED, "capture alone cannot initialize detector");
        info.preinstalled = true;
        expect(info.decide(true), SYSTEM_RESTRICTED, "system package missing manager");
        info.state = info.decide(true);
        expect(info.canShowPanel(), false, "hide restricted panel");
        info.manager = GRANTED;
        info.capture = DENIED;
        expect(info.decide(true), SYSTEM_RESTRICTED, "missing capture");
        info.capture = GRANTED;
        expect(info.decide(true), CHECK_GOOGLE, "no inference about enrollment");
        info.state = info.decide(true);
        expect(info.canShowPanel(), true, "show available settings");
        info.trigger = DENIED;
        expect(info.decide(true), CHECK_GOOGLE, "do not require a DSP for all implementations");
        info.mic = DENIED;
        expect(info.decide(true), MICROPHONE, "microphone");
        info.selected = false;
        expect(info.decide(true), SELECT_GOOGLE, "role");
        info.selected = true;
        info.linked = false;
        expect(info.decide(true), SYNC_SERVICE, "service");
        expect(info.decide(false), SERVICE_MISSING, "disabled service");
        info.manager = info.capture = info.trigger = info.mic = UNKNOWN;
        info.preinstalled = false;
        info.linked = true;
        expect(info.decide(true), CHECK_GOOGLE, "unknown permissions never imply unsupported");
        System.out.println(count + " checks passed");
    }
}
