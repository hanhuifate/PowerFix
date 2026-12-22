package com.operit.powerfix;

import android.view.accessibility.AccessibilityEvent;

/** Host JVM test. No device, permissions, or accessibility service required. */
public final class WakeFeedbackTest {
    private static void check(boolean condition, String scenario) {
        if (!condition) {
            throw new AssertionError(scenario);
        }
    }

    public static void main(String[] args) {
        String google = "com.google.android.googlequicksearchbox";
        String robin = "com.google.android.apps.search.assistant.surfaces.voice.robin.";
        String main = robin + "main.MainActivity";
        String floaty = robin + "ui.floaty.activity.FloatyActivity";
        int window = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        check(WakeFeedback.isGeminiWindow(window, google, main), "Gemini main");
        check(WakeFeedback.isGeminiWindow(window, google, floaty), "Gemini overlay");
        check(!WakeFeedback.isGeminiWindow(window, "another.app", main), "wrong package");
        check(!WakeFeedback.isGeminiWindow(window, google, "SearchActivity"), "other Google activity");
        check(!WakeFeedback.isGeminiWindow(AccessibilityEvent.TYPE_VIEW_CLICKED, google, main), "tap");
        check(!WakeFeedback.isGeminiWindow(window, null, main), "absent package");
        check(!WakeFeedback.isGeminiWindow(window, google, null), "absent class");

        WakeFeedback feedback = new WakeFeedback();
        check(feedback.acceptPulse(0), "first activation");
        check(!feedback.acceptPulse(50), "second activity in the same invocation");
        check(!feedback.acceptPulse(1499), "debounce");
        check(feedback.acceptPulse(1500), "next activation");
        check(feedback.acceptPulse(4250), "voice relay gets normal haptic");
        check(!feedback.acceptPulse(4600), "skip relay duplicate");
        check(feedback.acceptPulse(5750), "later power wake works");
        System.out.println("14 checks passed");
    }
}
