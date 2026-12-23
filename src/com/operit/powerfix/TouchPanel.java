package com.operit.powerfix;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Select one direct type-B touchscreen. No device name or pixel resolution assumptions. */
final class TouchPanel {
    final String path;
    final int minX, minY, width, height;
    private static final Pattern AXIS = Pattern.compile(
            "ABS_MT_POSITION_([XY])\\b[^\\n]*?\\bmin\\s+(-?\\d{1,8}),\\s*max\\s+(-?\\d{1,8})\\b");

    private TouchPanel(String path, int x, int y, int w, int h) {
        this.path = path;
        minX = x;
        minY = y;
        width = w;
        height = h;
    }

    static TouchPanel find(String report) {
        return find(report, () -> "");
    }

    static TouchPanel find(String report, java.util.function.Supplier<String> deviceStates) {
        java.util.List<TouchPanel> panels = new java.util.ArrayList<>();
        for (String block : report.split("(?m)^add device \\d+:\\s*")) {
            String path = block.split("\\n",2)[0].trim();
            if (!path.matches("/dev/input/event[0-9]+") || !block.contains("INPUT_PROP_DIRECT")
                    || block.contains("INPUT_PROP_POINTER") || !block.contains("ABS_MT_SLOT")
                    || !block.contains("ABS_MT_TRACKING_ID")) continue;
            int x=0, y=0, w=0, h=0;
            Matcher axes=AXIS.matcher(block);
            while (axes.find()) {
                int min=Integer.parseInt(axes.group(2)), max=Integer.parseInt(axes.group(3));
                if ("X".equals(axes.group(1))) { x=min; w=max-min+1; }
                else { y=min; h=max-min+1; }
            }
            if (w<100 || h<100) continue;
            panels.add(new TouchPanel(path,x,y,w,h));
        }
        if (panels.size() < 2) return panels.isEmpty() ? null : panels.get(0);
        // Raw axis units differ across controllers. Only use an unambiguous enabled panel.
        String states=deviceStates.get();
        TouchPanel found=null;
        for (TouchPanel panel : panels) {
            Matcher state=Pattern.compile("(?m)^Path: +"+Pattern.quote(panel.path)+"\\nEnabled: +(true|false)$").matcher(states);
            if (!state.find()) return null;
            if ("true".equals(state.group(1))) {
                if (found!=null) return null;
                found=panel;
            }
        }
        return found;
    }
}
