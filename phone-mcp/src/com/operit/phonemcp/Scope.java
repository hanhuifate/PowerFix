package com.operit.phonemcp;

import java.util.regex.Pattern;

/** A path of real containers, including those with no exported accessibility row. */
final class Scope {
    final Scope parent;
    final int l,t,r,b,z,depth;
    final boolean list,panel;
    static final Pattern PANEL=Pattern.compile("(?i).*(dialog|popup|modal|bottom_sheet|action_bar|ad_bottom|task_card).*");
    Scope(Scope parent,int l,int t,int r,int b,int z,boolean scroll,String name) {
        this.parent=parent; this.l=l; this.t=t; this.r=r; this.b=b; this.z=z;
        depth=parent==null?0:parent.depth+1;
        list=scroll || name.matches("(?i).*(recyclerview|listview|scrollview).*");
        panel=PANEL.matcher(name).matches();
    }
    long area(){return Math.max(0,r-l)*(long)Math.max(0,b-t);}
    long overlap(Scope o){
        return Math.max(0,Math.min(r,o.r)-Math.max(l,o.l))*(long)Math.max(0,Math.min(b,o.b)-Math.max(t,o.t));
    }
    Scope common(Scope o){
        Scope a=this;
        while(a.depth>o.depth)a=a.parent;
        while(o.depth>a.depth)o=o.parent;
        while(a!=o){a=a.parent;o=o.parent;}
        return a;
    }
    boolean above(Scope o){
        Scope c=common(o),a=this;
        if(c==a || c==o)return false;
        while(a.parent!=c)a=a.parent;
        while(o.parent!=c)o=o.parent;
        return a.z>o.z;
    }
    static boolean exit(String label){
        return label.trim().matches("(?i)放弃奖励|放弃领取|放弃额外奖励|关闭(广告|弹窗)?|取消|以后再说|暂不|close(_view)?|dismiss|[×✕✖X]");
    }
    static final Pattern COINS=Pattern.compile("(?:最高|奖励|领取|得)?([0-9]{1,12})(?:[+＋]?金币|[+＋]?$)");
    static Long reward(String label){
        String s=label.replaceFirst("^[0-9]{1,2}:[0-9]{2} +","").replace(" ","").replace(",","");
        if(s.matches(".*[.元￥¥].*") || s.matches(".*:[0-9]{2}$"))return null;
        java.util.regex.Matcher m=COINS.matcher(s);
        if(!m.find() || (m.start()>0 && !m.group().contains("金币")))return null;
        return Long.valueOf(m.group(1));
    }
    boolean adjacent(Scope right){
        return parent==right.parent && r<=right.l+2 && right.l-r<=Math.max(b-t,right.b-right.t)
                && Math.min(b,right.b)>Math.max(t,right.t);
    }
    boolean related(Scope action,long screenArea){
        if(area()>0 && overlap(action)*10>=9*Math.max(area(),action.area()))return true;
        Scope c=common(action);
        if(c==null || c.list)return false;
        for(Scope p=this;p!=c;p=p.parent)if(p.list)return false;
        for(Scope p=action;p!=c;p=p.parent)if(p.list)return false;
        if(c==this)return true;
        if(c==action)return action.panel || (action.parent!=null && action.area()>0
                && action.area()*100<=screenArea*45 && depth-c.depth<=5);
        return c.panel || (c.parent!=null && c.area()>0 && c.area()*100<=screenArea*38
                && depth-c.depth<=5 && action.depth-c.depth<=5);
    }
}
