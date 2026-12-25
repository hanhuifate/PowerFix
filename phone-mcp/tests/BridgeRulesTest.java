package com.operit.phonemcp;
public class BridgeRulesTest {
    public static void main(String[] args) {
        String url="https://relay.example/device/1234567890123456789012345678901234567890123";
        if (!BridgeRules.allowed("com.miui.calculator") || BridgeRules.allowed("com.android.settings")
                || BridgeRules.allowed("com.operit.powerfix") || BridgeRules.allowed("com.operit.phonemcp")
                || BridgeRules.allowed("com.android.permissioncontroller")
                || BridgeRules.safe("确认付款") || BridgeRules.safe("Delete") || !BridgeRules.safe("计算")
                || !BridgeRules.validEndpoint(url) || BridgeRules.validEndpoint(url.replace("https","http"))
                || BridgeRules.validEndpoint(url.replace("relay","x@relay")) || BridgeRules.validEndpoint(url+"?token")
                || BridgeRules.validEndpoint(url.replace("device","mcp"))) throw new AssertionError();
        if (BridgeRules.connected(false,600000,true) || BridgeRules.connected(false,2,false)
                || !BridgeRules.connected(false,599999,true) || !BridgeRules.connected(true,99999999,false)
                || !BridgeRules.validHost("powerfix.example.org") || BridgeRules.validHost("host/path.example")
                || BridgeRules.validHost("a.b:443") || BridgeRules.validHost("-abc.com")) throw new AssertionError();
        for(int i=0; i<32; i++) {
            boolean ok = BridgeRules.mayAct((i&1)!=0,(i&2)!=0,(i&4)!=0,(i&8)!=0,(i&16)!=0);
            if (ok != ((i&7)==7 && (i&24)!=0)) throw new AssertionError(i);
        }
        if (!BridgeRules.bulk("com.jingdong.app.mall","京东") || !BridgeRules.bulk("com.taobao.taobao","淘宝")
                || BridgeRules.bulk("com.example.app","手机银行") || !BridgeRules.bulk("com.tencent.mm","微信") || BridgeRules.ocrEligible("com.tencent.mm","微信")
                || BridgeRules.bulk("com.android.settings","test") || BridgeRules.bulk("com.termux","test")) throw new AssertionError();
        for(String csv:new String[]{"", "a.b,", "a.b,a.b", "a.b,com.android.settings", "com.android.launcher", "a.b,*"}) {
            try { BridgeRules.scope(csv); throw new AssertionError(csv); } catch(IllegalArgumentException ok) {}
        }
        if(!String.join(",",BridgeRules.scope("com.taobao.taobao,com.jingdong.app.mall")).equals("com.jingdong.app.mall,com.taobao.taobao"))
            throw new AssertionError();
        for (int flags=0;flags<8;flags++) if(BridgeRules.restore((flags&1)>0,(flags&2)>0,(flags&4)>0)!=(flags==7))
            throw new AssertionError();
        for(String dangerous:new String[]{"下 单","加入购物车","立即购买","checkout","Place order","转账","确认付款","开通会员","ＰＡＹ　ＮＯＷ","发送","删除","点击跳转5秒并付费"})
            if (BridgeRules.safe(dangerous) || !BridgeRules.risk(dangerous) && dangerous.contains("付费")) throw new AssertionError(dangerous);
        if (!BridgeRules.meaningful("关闭") || BridgeRules.meaningful("|") || !BridgeRules.wheel("0\n1\n2\n3\n4\n5\n6\n7\n8\n9")
                || !BridgeRules.chooser("com.android.intentresolver") || BridgeRules.chooser("com.miui.calculator")
                || !BridgeRules.input("备注一行") || BridgeRules.input("bad\u0001")) throw new AssertionError("helpers");
        for(String label:new String[]{"加入购物车","结算(1)","去结算","Add to cart","Checkout"})
            if (!BridgeRules.shopButton(label)||BridgeRules.safe(label)) throw new AssertionError(label);
        for(String label:new String[]{"提交订单","确认付款","结算并付款","去结算并下单","Pay now","先用后付","货到付款"})
            if (BridgeRules.shopButton(label)||BridgeRules.safe(label)) throw new AssertionError(label);
        if(!BridgeRules.checkout("确认订单")||!BridgeRules.checkout("提交订单")) throw new AssertionError();
        if(!BridgeRules.privateView("请填写短信验证码") || BridgeRules.privateView("耳机详情")) throw new AssertionError();
        if(!BridgeRules.searchBox("搜索商品","","") || !BridgeRules.searchBox("","search_box","")
                || BridgeRules.searchBox("搜索","message","") || BridgeRules.searchBox("银行卡","","")
                || BridgeRules.searchBox("","","") || BridgeRules.searchBox("搜索地址","","")
                || !BridgeRules.query("耳机 ANC") || BridgeRules.query("   ") || BridgeRules.query("query\nsend")
                || !BridgeRules.safe("搜索") || !BridgeRules.safe("查看详情")) throw new AssertionError();
        System.out.println("BridgeRules: scope, restore opt-in, lock, search and sensitive action checks passed");
    }
}
