package com.operit.powerfix;
public final class EdgeHoldTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static EdgeHold down(int x,int y) {
        return down(x,y,EdgeHold.STANDARD);
    }
    private static EdgeHold down(int x,int y,int delay) {
        EdgeHold h=new EdgeHold(delay);
        h.event(3,57,10,0);
        h.event(3,53,x,0); h.event(3,54,y,0); h.event(0,0,0,0);
        return h;
    }
    public static void main(String[] args) {
        for (int ms : new int[]{350,520,800}) {
            check(EdgeHold.duration(new String[]{Integer.toString(ms)})==ms);
            EdgeHold trial=down(72000,317000,ms);
            check(trial.deadline()==ms);
            trial.event(3,57,-1,ms-1);
            check(trial.deadline()==0);
            trial=down(72000,317000,ms);
            trial.event(3,54,307000,ms-10);
            trial.event(0,0,0,ms-10);
            check(trial.deadline()==0);
        }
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
        System.out.println("EdgeHold: hold, drift, swipe, multi-touch, release and drop passed");
    }
}
