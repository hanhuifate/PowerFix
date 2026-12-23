package com.operit.powerfix;

public final class TouchPanelTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static String report(int event, int x, int y, int w, int h) {
        return "add device "+event+": /dev/input/event"+event+"\nname: \"different screen\"\n"
            +"events:\nKEY (0001): BTN_TOUCH\nABS (0003): ABS_MT_SLOT : value 0, min 0, max 9, fuzz 0\n"
            +"ABS_MT_POSITION_Y : value 0, min "+y+", max "+(y+h-1)+", fuzz 0\n"
            +"ABS_MT_POSITION_X : value 0, min "+x+", max "+(x+w-1)+", fuzz 0\n"
            +"ABS_MT_TRACKING_ID : value 0, min 0, max 65535, fuzz 0\ninput props:\nINPUT_PROP_DIRECT\n";
    }
    private static void press(TouchPanel p, int ms, int rotation, int x, int y) {
        EdgeHold h=new EdgeHold(ms,p);
        h.event(3,57,42,0);
        h.event(3,53,x+p.minX,1); h.event(3,54,y+p.minY,1); h.event(0,0,0,2);
        check(h.deadline()==ms+2 && h.matchesRotation(rotation) && !h.matchesRotation(2));
        h.event(3,53,p.minX+p.width/2,55); h.event(3,54,p.minY+p.height/2,55);
        h.event(0,0,0,56);
        check(h.deadline()==0);
    }
    public static void main(String[] args) {
        String other=report(2,0,0,1024,600).replace("INPUT_PROP_DIRECT","INPUT_PROP_POINTER");
        for(int[] axes : new int[][]{{144000,320000},{1280,2772},{128000,277200},{1080,2400},{4096,8192},{1200,1920}}) {
            int w=axes[0],h=axes[1];
            String block=report(10,10,-25,w,h);
            TouchPanel p=TouchPanel.find(other+block);
            check(p!=null && p.path.equals("/dev/input/event10") && p.width==w && p.height==h);
            for(int ms : new int[]{350,520,800}) {
                press(p,ms,0,w/2,h-2);
                press(p,ms,1,1,h/2);
                press(p,ms,3,w-1,h/2);
            }
            String dual=block+report(12,0,0,w+80,h+80);
            String status="Path: /dev/input/event10\nEnabled: true\nPath: /dev/input/event12\nEnabled: false";
            check(TouchPanel.find(dual,()->status).path.equals("/dev/input/event10"));
            check(TouchPanel.find(dual,()->"Path: /dev/input/event10\nEnabled: false\nPath: /dev/input/event12\nEnabled: true").path.equals("/dev/input/event12"));
            check(TouchPanel.find(dual,()->status.replace("false","true"))==null);
            check(TouchPanel.find(dual,()->status.replace("true","false"))==null);
            check(TouchPanel.find(dual)==null);
            check(TouchPanel.find(block,()->{throw new AssertionError();})!=null);
            check(TouchPanel.find(block.replace("ABS_MT_SLOT","ABS_X"))==null);
            check(TouchPanel.find(block.replace("ABS_MT_POSITION_X","ABS_MISC"))==null);
            check(TouchPanel.find(block.replace("event10","event10x"))==null);
        }
        check(TouchPanel.find(other)==null);
        System.out.println("TouchPanel: six axis ranges, nonzero origins, three orientations, three delays, dual panels and invalid devices passed");
    }
}
