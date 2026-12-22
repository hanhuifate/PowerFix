package com.operit.powerfix;

/** K80 type-B touch reports. No gesture injection, grabbing, or coordinate history. */
final class EdgeHold {
    static final int FAST = 350, STANDARD = 520, STEADY = 800;
    static int normalize(int ms) {
        return ms == FAST || ms == STEADY ? ms : STANDARD;
    }
    static int duration(String[] args) {
        if (args.length == 1) {
            if ("350".equals(args[0])) return FAST;
            if ("800".equals(args[0])) return STEADY;
        }
        return STANDARD;
    }
    final int holdMs;
    EdgeHold(int ms) { holdMs = normalize(ms); }
    private int slot, fingers, x = -1, y = -1, originX, originY;
    private boolean first, blocked;
    private long deadline;

    void cancel() { deadline = 0; first = false; blocked = true; }
    long deadline() { return deadline; }
    void event(int type, int code, int value, long now) {
        if (type == 0 && code == 3) { // SYN_DROPPED: wait for all fingers up
            cancel();
            return;
        }
        if (type == 1 && code == 330 && value == 0) { // BTN_TOUCH up
            fingers = 0;
            cancel();
            return;
        }
        if (type == 3) {
            if (code == 47) { slot = value; return; }
            if (slot < 0 || slot > 9) { cancel(); return; }
            if (code == 57) {
                if (value < 0) {
                    fingers &= ~(1 << slot);
                    cancel();
                } else {
                    boolean single = fingers == 0 && slot == 0;
                    fingers |= 1 << slot;
                    cancel();
                    if (single) { blocked = false; first = true; x = y = -1; }
                }
            } else if (!blocked && fingers == 1 && slot == 0) {
                if (code == 53) x = value;
                if (code == 54) y = value;
            }
            return;
        }
        if (type != 0 || code != 0 || blocked || fingers != 1) return;
        // Physical panel 1440x3200, 100 units per pixel. Middle 44%, bottom 32 dp.
        if (first) {
            first = false;
            if (x < 40320 || x >= 103680 || y < 308000 || y >= 320000) { cancel(); return; }
            originX = x;
            originY = y;
            deadline = now + holdMs;
        } else if (Math.abs(x-originX) > 3750 || Math.abs(y-originY) > 3750) {
            cancel();
        }
    }
}
