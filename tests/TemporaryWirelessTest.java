package com.operit.powerfix;

public final class TemporaryWirelessTest {
    private static int n;
    private static void check(boolean value) {
        if (!value) throw new AssertionError("auto restore " + n);
        n++;
    }

    public static void main(String[] args) {
        check(!TemporaryWireless.due(false, 7, -1));
        check(!TemporaryWireless.due(true, -1, 6));
        check(TemporaryWireless.due(true, 7, -1));
        check(!TemporaryWireless.due(true, 7, 7));
        check(TemporaryWireless.due(true, 8, 7));
        check(!TemporaryWireless.owns(-1, -1));
        check(!TemporaryWireless.owns(7, 8));
        check(TemporaryWireless.owns(8, 8));
        check(!TemporaryWireless.owns(-1, 8));
        for (int flags = 0; flags < 64; flags++) {
            for (int state = -1; state <= 1; state++) {
                boolean wantsVoice = (flags & 32) != 0;
                boolean allowed = TemporaryWireless.mayOpen(state, (flags & 1) != 0,
                        (flags & 2) != 0, (flags & 4) != 0, wantsVoice, (flags & 8) != 0, (flags & 16) != 0);
                int required = wantsVoice ? 63 : 23;
                check(allowed == ((flags & required) == required && state == 0));
            }
        }
        System.out.println(n + " temporary wireless checks passed");
    }
}
