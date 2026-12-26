package com.operit.phonemcp;
public class ShoppingTest {
    static void icon(byte[] pixels,int x,int y,boolean cross) {
        for(int d=-10;d<=10;d++) for(int b=-1;b<=1;b++){
            pixels[(y+d)*480+x+(cross?d:0)+b]=-1;
            if(cross) pixels[(y+d)*480+x-d+b]=-1;
            else pixels[(y+b)*480+x+d]=-1;
        }
    }
    public static void main(String[] args) {
        for(String s:new String[]{"耳机 ¥168.01 1.2万+人付款","已售 100+","热销 9,999 人 付 款","３００人购买","卫衣 ¥69 付款后48小时内发货"})
            if(!BridgeRules.safe(s)||BridgeRules.risk(s)) throw new AssertionError(s);
        for(String card:new String[]{"冬季加绒卫衣宽松百搭 ¥69.9 1000+人付款 先用后付 百亿补贴","蓝牙耳机降噪 ¥199 官方立减 退货宝 领红包"})
            if(!BridgeRules.safeProductCard(card)) throw new AssertionError(card);
        for(String badCard:new String[]{"冬季卫衣 ¥69 立即购买","蓝牙耳机 ¥199 加入购物车","商品 ¥88 提交订单","充值100元 立即付款"})
            if(BridgeRules.safeProductCard(badCard)) throw new AssertionError(badCard);
        for(String s:new String[]{"100人付款 立即付款","12人付款 确认扣款","１万人付款 转账","付款","请他人付款","200人购买 提交订单"})
            if(BridgeRules.safe(s)) throw new AssertionError(s);
        if(!PromptPolicy.appVariant("淘宝（双开）","淘宝") || !PromptPolicy.appVariant("淘宝(分身)","淘宝")
                || !PromptPolicy.dismiss("取消") || !PromptPolicy.consent("允许")
                || !PromptPolicy.isPermissionText("允许淘宝访问您的位置信息吗？")
                || PromptPolicy.isPermissionText("是否打开淘宝？")
                || !PromptPolicy.isLaunchText("是否允许手机 MCP 打开淘宝？")
                || PromptPolicy.appVariant("允许访问通讯录","淘宝")) throw new AssertionError();
        byte[] image=new byte[480*960];
        icon(image,380,200,false);
        if(CloseGlyph.find(image,480,960)!=null) throw new AssertionError("plus");
        icon(image,240,720,true);
        int[] xy=CloseGlyph.find(image,480,960);
        if(xy==null || Math.abs(xy[0]-240)>1 || Math.abs(xy[1]-720)>1) throw new AssertionError("bottom");
        icon(image,410,320,true);
        if(CloseGlyph.find(image,480,960)!=null) throw new AssertionError("ambiguous");
        System.out.println("ShoppingTest: sales, real payment, launch options and X detection passed");
    }
}
