package com.operit.powerfix;
public final class EdgeHoldTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static EdgeHold down(int x,int y) {
        return down(x,y,EdgeHold.STANDARD);
    }
    private static EdgeHold down(int x,int y,int delay) {
        EdgeHold h=new EdgeHold(delay,0,0,144000,320000);
        h.event(3,57,10,0);
        h.event(3,53,x,0); h.event(3,54,y,0); h.event(0,0,0,0);
        return h;
    }
    public static void main(String[] args) {
        for (int ms : new int[]{350,520,800}) {
            check(EdgeHold.duration(new String[]{Integer.toString(ms)})==ms);
            EdgeHold trial=down(72000,317000,ms);
            check(trial.deadline()==ms && trial.matchesRotation(0));
            check(!trial.matchesRotation(1) && !trial.matchesRotation(3));
            for (int rotation : new int[]{1,3}) {
                int x=rotation==1 ? 3000 : 141000;
                EdgeHold side=down(x,160000,ms);
                check(side.deadline()==ms && side.matchesRotation(rotation));
                check(!side.matchesRotation(0) && !side.matchesRotation(2));
                check(!side.matchesRotation(4-rotation));
                side.event(3,53,72000,ms-20); side.event(0,0,0,ms-20);
                check(side.deadline()==0 && !side.matchesRotation(rotation));
                side=down(x,160000,ms);
                side.event(3,54,180000,ms-10); side.event(0,0,0,ms-10);
                check(side.deadline()==0);
                side=down(x,160000,ms); side.event(1,330,0,ms-1);
                check(side.deadline()==0);
                side=down(x,160000,ms); side.event(3,47,1,120); side.event(3,57,32,120);
                check(side.deadline()==0);
            }
            trial.event(3,57,-1,ms-1);
            check(trial.deadline()==0);
            trial=down(72000,317000,ms);
            trial.event(3,54,307000,ms-10);
            trial.event(0,0,0,ms-10);
            check(trial.deadline()==0);
        }
        check(down(0,89600).matchesRotation(1));
        check(down(11999,230399).matchesRotation(1));
        check(down(132000,89600).matchesRotation(3));
        check(down(143999,230399).matchesRotation(3));
        for (int x : new int[]{-1,12000,131999,144000}) check(down(x,160000).deadline()==0);
        for (int y : new int[]{89599,230400,319999}) check(down(0,y).deadline()==0);
        check(down(72000,0).deadline()==0);
        check(EdgeHold.duration(new String[0])==520);
        check(EdgeHold.duration(new String[]{"0"})==520);
        check(down(72000,317000,-1).deadline()==520);
        EdgeHold h=down(72000,317000);
        check(h.deadline()==520);
        h.event(3,54,315000,100); h.event(0,0,0,100);
        check(h.deadline()==520);
        h.event(3,54,310000,150); h.event(0,0,0,150);
        check(h.deadline()==0);
        h.event(3,54,317000,160); h.event(0,0,0,160);
        check(h.deadline()==0);
        check(down(25000,318000).deadline()==0);
        check(down(72000,300000).deadline()==0);
        h=down(72000,318000);
        h.event(3,53,90000,90); h.event(0,0,0,90);
        check(h.deadline()==0);
        h=down(72000,318000);
        h.event(3,47,1,400); h.event(3,57,32,400);
        check(h.deadline()==0);
        h=down(72000,318000); h.event(3,57,-1,510);
        check(h.deadline()==0);
        h=down(72000,318000); h.event(0,3,0,470);
        check(h.deadline()==0);
        h=down(72000,318000); h.cancel(); h.event(0,0,0,980);
        check(h.deadline()==0);
        h=new EdgeHold(EdgeHold.STANDARD,0,0,144000,320000);
        h.event(3,47,1,0); h.event(3,57,10,0);
        h.event(3,53,72000,0); h.event(3,54,317000,0); h.event(0,0,0,0);
        check(h.deadline()==520 && h.matchesRotation(0));
        h.event(3,47,0,100); h.event(3,57,11,100); h.event(0,0,0,100);
        check(h.deadline()==0);
        h.event(3,57,-1,110); h.event(3,47,1,120); h.event(0,0,0,120);
        check(h.deadline()==0);
        System.out.println("EdgeHold: portrait, both landscapes, rotation mismatch, three durations, drift, swipe, multi-touch, release, drop and nonzero slot passed");
    }
}
