package com.operit.phonemcp;

public final class ScopeTest {
    static int checks;
    static void check(boolean condition){if(!condition)throw new AssertionError("scope #"+checks);checks++;}
    static Scope child(Scope p,int top,int z,String name){return new Scope(p,0,top,1080,top+220,z,false,name);}
    public static void main(String[] args){
        Scope root=new Scope(null,0,0,1080,2400,0,false,"root");
        Scope list=new Scope(root,0,200,1080,2300,1,true,"RecyclerView");
        Scope card=child(list,500,1,"task_card"),other=child(list,720,2,"task_card");
        Scope pay=child(card,510,1,"打开支付宝得金币");
        for(String text:new String[]{"点击跳转5秒并付费 额外得30000金币","点击看5秒并付费","支付宝","跳转至支付宝","1分钱","0.01元","付钱","扣款","立即下单"})
            check(BridgeRules.risk(text));
        check(!BridgeRules.risk("领取796金币"));
        check(BridgeRules.input("a\nb\tc") && !BridgeRules.input("a\u0001b"));
        for(String name:new String[]{"去领取","最高720"})check(pay.related(new Scope(card,800,540,960,650,2,false,name),root.area()));
        check(!pay.related(new Scope(other,800,760,960,855,2,false,"去领取"),root.area()));
        for(String name:new String[]{"领取额外奖励","立即领取","看详情"}){
            Scope panel=new Scope(root,10,300,1000,2100,3,false,"dialog");
            Scope text=child(panel,500,1,"支付宝");
            Scope bar=child(panel,1600,2,"action_bar_view");
            check(text.related(bar,root.area()));
            check(text.related(child(bar,1600,2,name),root.area()));
        }
        Scope bar=new Scope(root,104,2104,976,2231,3,false,"action_bar_view");
        check(new Scope(bar,104,2104,976,2231,0,false,"").related(bar,root.area()));
        check(new Scope(root,104,2104,976,2231,0,false,"").related(bar,root.area()));
        for(String text:new String[]{"放弃奖励","关闭","close_view","×"})check(Scope.exit(text));
        check(!Scope.exit("关闭并付费"));
        Scope feed=new Scope(list,852,2009,1039,2102,13,false,"");
        Scope chest=new Scope(root,836,2036,1044,2210,2,false,"");
        check(chest.above(feed) && !feed.above(chest) && chest.overlap(feed)==187*66);
        Scope homeRoot=new Scope(root,0,0,1080,2400,1,false,"homepage_root_layout");
        Scope homeList=new Scope(homeRoot,0,300,1080,2200,1,true,"RecyclerView");
        Scope feedPay=new Scope(homeList,40,900,500,1100,1,false,"recharge_btn");
        check(!feedPay.related(homeRoot,root.area()));
        Scope directRecharge=new Scope(homeRoot,800,320,1000,480,2,false,"recharge_icon");
        check(!directRecharge.related(homeRoot,root.area()));
        check(Scope.reward("02:10 478金币")==478L);
        check(Scope.reward("1000+金币")==1000L);
        check(Scope.reward("最高720")==720L);
        check(Scope.reward("4500000")==4500000L);
        check(Scope.reward("6.64")==null && Scope.reward("02:10")==null);
        check(new Scope(card,0,0,18,40,0,false,"").adjacent(new Scope(card,20,25,24,40,1,false,"")));
        for(String t:new String[]{"phone_checkpoint","phone_config","phone_batch","session_end"})check(BridgeHealth.knownTool(t));
        System.out.println(checks+" risk, geometry, reward and session checks passed");
    }
}
