package com.operit.phonemcp;
import java.util.Arrays;
public final class MobileTest {
    static int checks;
    static void check(boolean ok){if(!ok)throw new AssertionError("mobile #"+checks);checks++;}
    public static void main(String[] args){
        check(PromptPolicy.launchChoice("android","淘宝",Arrays.asList("淘宝","淘宝（双开）"),true)==0);
        check(PromptPolicy.launchChoice("com.miui.securitycenter","快手",Arrays.asList("取消","打开"),true)==1);
        check(PromptPolicy.launchChoice("android","淘宝",Arrays.asList("淘宝","淘宝"),true)==-1);
        check(PromptPolicy.launchChoice("com.miui.securitycenter","淘宝",Arrays.asList("始终允许","拒绝"),true)==-1);
        check(PromptPolicy.launchChoice("com.miui.securitycenter","淘宝",Arrays.asList("打开"),false)==-1);
        check(PromptPolicy.launchChoice("third.party","淘宝",Arrays.asList("打开"),true)==-1);
        String miui="com.miui.securitycenter";
        java.util.List<String> choices=Arrays.asList("拒绝","始终允许");
        check(PromptPolicy.wakeChoice(miui,choices,true,false)==1);
        check(PromptPolicy.wakeChoice(miui,choices,false,false)==-1);
        check(PromptPolicy.wakeChoice(miui,choices,true,true)==-1);
        check(PromptPolicy.wakeChoice("android",choices,true,false)==-1);
        check(PromptPolicy.wakeChoice(miui,Arrays.asList("始终允许","允许一次","拒绝"),true,false)==-1);
        check(PromptPolicy.wakeChoice(miui,Arrays.asList("始終允許","拒絕"),true,false)==0);
        check(PromptPolicy.wakeChoice(miui,Arrays.asList("Deny","Always allow"),true,false)==1);
        check(PromptPolicy.wakeChoice(miui,Arrays.asList("始终允许","始终允许"),true,false)==-1);
        check(PromptPolicy.wakeChoice(miui,Arrays.asList("拒绝","始终允许"),false,false)==-1);
        check(PromptPolicy.launchChoice(miui,"淘寶",Arrays.asList("取消","開啟"),true)==1);
        check(PromptPolicy.isPermissionText("允許使用麥克風"));
        check(PromptPolicy.launchWindow(10,11,250,true,true,true));
        check(PromptPolicy.launchWindow(10,10,100,false,true,true));
        check(!PromptPolicy.launchWindow(10,11,250,false,true,true));
        check(!PromptPolicy.launchWindow(10,11,250,true,false,true));
        check(!PromptPolicy.launchWindow(10,11,250,true,true,false));
        check(!PromptPolicy.launchWindow(10,11,5000,true,true,true));
        check(!PromptPolicy.launchWindow(-1,11,100,true,true,true));
        for(int size:new int[]{7,12,18,25})for(int ink:new int[]{0,255}){
            int[] image=new int[96*96];Arrays.fill(image,255-ink);
            for(int y=-size;y<=size;y++)for(int x=-size;x<=size;x++)
                if(Math.abs(Math.abs(x)-Math.abs(y))<=1)image[(48+y)*96+48+x]=ink;
            int[] hit=CornerX.find(image,96,96,6,28);
            check(hit!=null && Math.abs(hit[0]-48)<=1 && Math.abs(hit[1]-48)<=1);
        }
        int[] plus=new int[96*96];
        for(int i=0;i<96;i++){plus[48*96+i]=255;plus[i*96+48]=255;}
        check(CornerX.find(plus,96,96,6,28)==null);
        check(CornerX.find(new int[10000],100,100,5,20)==null);
        check(ResumePolicy.trigger("已达到工具调用上限"));
        check(ResumePolicy.trigger("还有一步 [[CONTINUE]]"));
        check(!ResumePolicy.trigger("已达到工具调用上限 [[DONE]]"));
        check(!ResumePolicy.trigger("已完成"));
        check(ResumePolicy.host("com.google.android.googlequicksearchbox"));
        check(!ResumePolicy.host("com.android.quicksearchbox"));
        check(ResumePolicy.ready(true,false,true,false,true,0,8));
        check(!ResumePolicy.ready(false,false,true,false,true,0,8));
        check(!ResumePolicy.ready(true,false,false,false,true,0,8));
        check(!ResumePolicy.ready(true,false,true,true,true,0,8));
        check(!ResumePolicy.ready(true,false,true,false,false,0,8));
        check(!ResumePolicy.ready(true,false,true,false,true,8,8));
        check(ResumePolicy.ready(true,false,true,false,true,20,0));
        check(PromptPolicy.system("com.android.permissioncontroller"));
        check(PromptPolicy.system("com.miui.securitycenter"));
        check(PromptPolicy.system("com.lbe.security.miui"));
        check(!PromptPolicy.system("com.fake.permissioncontroller"));
        check(PromptPolicy.permitted("不允许",true,"快手"));
        check(PromptPolicy.consent("允许"));
        check(!PromptPolicy.permitted("立即支付",false,"快手"));
        check(PromptPolicy.permitted("快手(分身)",false,"快手"));
        check(PromptPolicy.permitted("淘宝（双开）",false,"淘宝"));
        check(PromptPolicy.permitted("打开",false,"淘宝"));
        check(PromptPolicy.permitted("允许",false,true,"淘宝"));
        check(!PromptPolicy.permitted("允许",false,false,"淘宝"));
        check(!PromptPolicy.permitted("其他应用",false,"快手"));
        check(PromptPolicy.isPermissionText("允许淘宝访问您的位置信息吗？"));
        check(!PromptPolicy.isPermissionText("是否允许打开淘宝？"));
        check(PromptPolicy.isLaunchText("是否允许手机 MCP 打开淘宝？"));
        check(BridgeHealth.knownTool("phone_prompt"));
        System.out.println(checks+" mobile continuation, system prompt and X checks passed");
    }
}
