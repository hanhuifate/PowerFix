package com.operit.phonemcp;

import android.content.*;
import android.os.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** Local only. Never expose a Google window to tools, log a transcript or send arbitrary tool text. */
final class GeminiResume implements Runnable {
    final PhoneBridgeService svc;
    final Progress p;
    final SharedPreferences prefs;
    final Handler main=new Handler(Looper.getMainLooper());
    volatile int poll=800,stable=2200,cooldown=4500,max=8,returnAfter=9000;
    volatile String diagnostic="off";
    private String anchor="",prior="",candidate="",sentKey="",filled="",restore="";
    private int window=-1,count;
    private long seen,changed,last,filledAt,observedEpoch,lastProbe;
    private long armedAt;
    private boolean opened;
    private int turn;
    private String sourcePackage="";
    GeminiResume(PhoneBridgeService svc,Progress p){
        this.svc=svc;this.p=p;prefs=svc.getSharedPreferences("local_resume",0);
    }
    boolean enabled(){return prefs.getBoolean("enabled",false) && p.bridge.clicks && p.bridge.auto;}
    static String digest(String text){
        if(text.isEmpty())return "";
        try{return android.util.Base64.encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8)),android.util.Base64.NO_WRAP);}
        catch(Exception impossible){throw new IllegalStateException(impossible);}
    }
    static final class ViewState implements AutoCloseable {
        final String pkg;
        final int window;
        String user="",title="",reply="",draft="";
        boolean generating,gemini,done,trigger,invalid;
        int inputs,sends,visited;
        AccessibilityNodeInfo input,send,keyboard;
        ViewState(AccessibilityNodeInfo root){
            pkg=String.valueOf(root.getPackageName());window=root.getWindowId();
            gemini=ResumePolicy.APP.equals(pkg);
            try{walk(root,null,0);}catch(RuntimeException e){close();throw e;}
        }
        void walk(AccessibilityNodeInfo n,AccessibilityNodeInfo parent,int depth){
            if(n==null)return;
            try{
                if(depth>38 || ++visited>750 || n.isPassword() || (Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive())){invalid=true;return;}
                if(!pkg.equals(String.valueOf(n.getPackageName())) || n.getWindowId()!=window)return;
                String text=Objects.toString(n.getText(),"").trim();
                String desc=Objects.toString(n.getContentDescription(),"").trim();
                String id=Objects.toString(n.getViewIdResourceName(),"").toLowerCase(Locale.ROOT);
                String label=text.isEmpty()?desc:text;
                AccessibilityNodeInfo action=n.isClickable() && n.isEnabled()?n:parent;
                if(n.isVisibleToUser()){
                    if((label+" "+desc+" "+id).toLowerCase(Locale.ROOT).contains("gemini"))gemini=true;
                    if(label.matches("(?i)停止生成|停止回答|停止回复|Stop response|Stop generating|Stop Gemini|停止朗读|结束实时对话|End Live"))generating=true;
                    if(n.isEditable() && n.isEnabled()){
                        inputs++;
                        if(input==null)input=AccessibilityNodeInfo.obtain(n);
                        draft=Build.VERSION.SDK_INT>=26 && n.isShowingHintText()?"":Objects.toString(n.getText(),"");
                    }else if(action!=null && (label.matches("(?i)发送|发送消息|发送提示|提交提示|Send( message| prompt)?|Submit prompt")
                            || desc.matches("(?i)发送|发送消息|Send( message| prompt)?"))){
                        sends++; if(send==null)send=AccessibilityNodeInfo.obtain(action);
                    }else if(action!=null && keyboard==null && label.matches("(?i)键盘|使用键盘|切换到键盘|Show keyboard|Use keyboard|Type instead")){
                        keyboard=AccessibilityNodeInfo.obtain(action);
                    }else if(!label.isEmpty() && !n.isEditable()){
                        if(id.matches(".*(conversation_title|chat_title|thread_title).*") && !label.equalsIgnoreCase("Gemini"))
                            title=digest(label);
                        boolean query=id.matches(".*(user_message|user_query|query_text|prompt_text|user_prompt).*")
                                || label.matches("(?is)^(你说|你问|You said|Your prompt)[：: ].+");
                        if(query && (label.equals("继续") || label.matches("(?is)^(你说|你问|You said|Your prompt)[：: ]+继续$"))){
                            trigger=false;done=false;reply="";
                        }else if(query){
                            user=digest(label.replaceFirst("(?i)^(你说|你问|You said|Your prompt)[：: ]+","").trim());
                            done=false;trigger=false;reply="";
                        }else if(label.contains("[[DONE]]") || ResumePolicy.trigger(label)){
                            done=label.contains("[[DONE]]");trigger=!done;reply=digest(label);
                        }
                    }
                }
                for(int i=0;!invalid && i<n.getChildCount();i++)walk(n.getChild(i),action,depth+1);
            }finally{n.recycle();}
        }
        public void close(){if(input!=null)input.recycle();if(send!=null)send.recycle();if(keyboard!=null)keyboard.recycle();}
    }
    // Bind before the first phone action takes the target app to the foreground.
    void event(String pkg){
        if(!ResumePolicy.host(pkg) || !enabled() || !p.bridge.live() || "active".equals(p.state) || "stopped".equals(p.state))return;
        long now=SystemClock.elapsedRealtime();
        if(now-lastProbe<300)return;
        lastProbe=now;
        capture();
    }
    void capture(){
        AccessibilityNodeInfo root=svc.getRootInActiveWindow();
        if(root==null)return;
        if(!ResumePolicy.host(String.valueOf(root.getPackageName()))){root.recycle();return;}
        try(ViewState v=new ViewState(root)){
            if(!v.invalid && v.gemini){
                sourcePackage=v.pkg;anchor=v.user.isEmpty()?v.title:v.user;window=v.window;prior=v.reply;seen=SystemClock.elapsedRealtime();
            }
        }catch(RuntimeException ignored){diagnostic="unreadable";}
    }
    void nextAction(){
        main.post(()->{
            if(!"active".equals(p.state))return;
            armedAt=SystemClock.elapsedRealtime();
            if(!sentKey.isEmpty() && filled.isEmpty()){
                prior=sentKey;sentKey="";candidate="";opened=false;turn++;
            }
        });
    }
    void arm(long epoch){
        main.post(()->{
            if(!enabled() || epoch!=p.bridge.epoch || !"active".equals(p.state))return;
            capture();
            if(window<0 || SystemClock.elapsedRealtime()-seen>120000){diagnostic="no_bound_chat";return;}
            observedEpoch=epoch;armedAt=SystemClock.elapsedRealtime();opened=false;
            main.removeCallbacks(this);main.postDelayed(this,poll);
            diagnostic="watching";
        });
    }
    void reset(){
        main.post(()->{
            main.removeCallbacks(this);
            anchor=prior=candidate=sentKey=filled=restore="";window=-1;count=0;turn=0;sourcePackage="";
            opened=false;diagnostic="off";
        });
    }
    boolean valid(){
        return enabled() && p.bridge.live() && p.bridge.epoch==observedEpoch && p.canResume();
    }
    void launch(String pkg){
        Intent i=svc.getPackageManager().getLaunchIntentForPackage(pkg);
        if(i!=null && valid())svc.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_REORDER_TO_FRONT));
    }
    void restoreTarget(){
        if(!restore.isEmpty() && restore.equals(p.bridge.target) && p.bridge.apps.contains(restore)
                && ResumePolicy.host(svc.foreground()) && valid())launch(restore);
        restore="";
    }
    @Override public void run(){
        if(!enabled() || !"active".equals(p.state) || observedEpoch!=p.bridge.epoch || !p.bridge.live())return;
        try{
            if(!valid())return;
            long now=SystemClock.elapsedRealtime();
            AccessibilityNodeInfo root=svc.getRootInActiveWindow();
            if(root==null)return;
            String pkg=String.valueOf(root.getPackageName());
            if(!ResumePolicy.host(pkg)){
                root.recycle();
                if(!opened && prefs.getBoolean("reopen",false) && !anchor.isEmpty() && pkg.equals(p.bridge.target)
                        && now-armedAt>=returnAfter && p.bridge.apps.contains(pkg)){
                    opened=true;restore=pkg;diagnostic="reopening";launch(ResumePolicy.APP);
                }
                return;
            }
            try(ViewState v=new ViewState(root)){
                boolean same=!v.invalid && v.gemini && (anchor.isEmpty()?window==v.window && sourcePackage.equals(pkg):
                        anchor.equals(v.user) || anchor.equals(v.title));
                if(!same){
                    diagnostic="chat_mismatch";
                    if(!filled.isEmpty()){sentKey=filled;filled="";}
                    return;
                }
                seen=now;
                if(v.generating){changed=now;if(turn>0)prior="";p.renew();return;}
                if(v.done && !v.reply.equals(prior)){p.end("done");return;}
                if(!v.trigger && !v.generating && turn>0 && v.reply.isEmpty())prior="";
                if(!v.trigger || v.reply.equals(prior) || v.reply.equals(sentKey)){
                    if(opened && now-armedAt>returnAfter+stable+3000)restoreTarget();
                    return;
                }
                if(!v.reply.equals(candidate)){candidate=v.reply;changed=now;p.renew();return;}
                if(now-changed<stable || (last>0 && now-last<cooldown))return;
                if(!filled.isEmpty()){
                    if(now-filledAt>5000 || !filled.equals(v.reply) || v.inputs!=1 || !"继续".equals(v.draft)){
                        diagnostic="draft_changed";filled="";sentKey=v.reply;return;
                    }
                    if(v.sends==1 && v.input.refresh() && "继续".contentEquals(Objects.toString(v.input.getText(),""))
                            && v.send.refresh() && v.send.isEnabled() && v.send.isVisibleToUser()
                            && valid() && svc.sameWindow(pkg,v.window)){
                        sentKey=v.reply;filled="";last=now;
                        if(v.send.performAction(AccessibilityNodeInfo.ACTION_CLICK)){
                            count++;diagnostic="sent";p.renew();
                            if(!restore.isEmpty())main.postDelayed(()->{
                                try{if(valid())restoreTarget();}catch(RuntimeException failure){diagnostic="restore_unavailable";}
                            },700);
                        }else diagnostic="unconfirmed";
                    }
                    return;
                }
                if(!ResumePolicy.ready(valid(),false,same,v.generating,v.draft.isEmpty(),count,max))return;
                if(v.inputs==0 && v.keyboard!=null && now-last>=cooldown && valid()){
                    last=now;v.keyboard.performAction(AccessibilityNodeInfo.ACTION_CLICK);return;
                }
                if(v.inputs!=1 || !v.input.refresh() || !v.input.isVisibleToUser() ||
                        (!(Build.VERSION.SDK_INT>=26 && v.input.isShowingHintText()) && !android.text.TextUtils.isEmpty(v.input.getText())))return;
                Bundle data=new Bundle();data.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"继续");
                if(valid() && svc.sameWindow(pkg,v.window) && v.input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,data)){
                    filled=v.reply;filledAt=now;diagnostic="verifying";p.renew();
                }
            }
        }catch(RuntimeException ignored){diagnostic="unavailable";}
        finally{if("active".equals(p.state) && observedEpoch==p.bridge.epoch && enabled())main.postDelayed(this,poll);}
    }
}
