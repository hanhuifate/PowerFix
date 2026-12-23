package com.operit.powerfix;

/** Type-B touch reports. No gesture injection, grabbing, or coordinate history. */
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
    private final int minX, minY, width, height, depth, slop;
    EdgeHold(int ms, TouchPanel panel) {
        this(ms,panel.minX,panel.minY,panel.width,panel.height);
    }

    EdgeHold(int ms, int minX, int minY, int width, int height) {
        holdMs = normalize(ms);
        this.minX = minX;
        this.minY = minY;
        this.width = width;
        this.height = height;
        // Scale the previously tested edge depth and drift by the shorter panel axis.
        int shorter = Math.min(width, height);
        depth = Math.max(1, shorter / 12);
        slop = Math.max(1, (int)(shorter * 5L / 192));
    }
    private int slot, activeSlot = -1, fingers, x = -1, y = -1, originX, originY;
    private boolean first, blocked;
    private long deadline;
    private int edge = -1;

    private static boolean middle(int value, int length) {
        return value * 100L >= length * 28L && value * 100L < length * 72L;
    }

    private boolean oneFinger() {
        return fingers != 0 && (fingers & (fingers - 1)) == 0;
    }

    // For 90 and 270 degrees the physical left or right side is the logical bottom.
    private int edgeRotation(int x, int y) {
        if (middle(x,width) && y >= height-depth) return 0;
        if (middle(y,height)) {
            if (x < depth) return 1;
            if (x >= width-depth) return 3;
        }
        return -1;
    }

    boolean matchesRotation(int rotation) {
        return deadline != 0 && edge == rotation;
    }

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
                    boolean single = fingers == 0;
                    fingers |= 1 << slot;
                    cancel();
                    if (single) { blocked = false; first = true; activeSlot = slot; x = y = -1; }
                }
            } else if (!blocked && oneFinger() && slot == activeSlot) {
                if (code == 53) x = value - minX;
                if (code == 54) y = value - minY;
            }
            return;
        }
        if (type != 0 || code != 0 || blocked || !oneFinger()) return;
        if (x < 0 || x >= width || y < 0 || y >= height) { cancel(); return; }
        if (first) {
            first = false;
            edge = edgeRotation(x, y);
            if (edge < 0) { cancel(); return; }
            originX = x;
            originY = y;
            deadline = now + holdMs;
        } else if (Math.abs(x-originX) > slop || Math.abs(y-originY) > slop) {
            cancel();
        }
    }
}
