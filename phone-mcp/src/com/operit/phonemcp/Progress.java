package com.operit.phonemcp;

import android.os.*;
import org.json.*;

/** Shared by both transports. Never persist labels, requests or screen bodies. */
final class Progress {
    final BridgeSession bridge;
    final Handler main=new Handler(Looper.getMainLooper());
    final SessionNotice notice;
    final GeminiResume resume;
    volatile String state="idle",action="";
    private String revision="",hash="",label="";
    private long updated,pending,deadline,started;
    private boolean busy;
    int idle=25000,settle=2400,quiet=320,retries=2,maxSteps=0,noProgress=3,approval=18000;
    Progress(BridgeSession s,PhoneBridgeService service){bridge=s; notice=new SessionNotice(service,this); resume=new GeminiResume(service,this);}
    synchronized JSONObject configure(JSONObject a)throws JSONException{
        resume.poll=a.optInt("resumePollMs",resume.poll);resume.stable=a.optInt("resumeStableMs",resume.stable);
        resume.cooldown=a.optInt("resumeCooldownMs",resume.cooldown);resume.max=a.optInt("resumeMax",resume.max);
        resume.returnAfter=a.optInt("resumeReturnMs",resume.returnAfter);
        idle=a.optInt("idleMs",idle); settle=a.optInt("settleMs",settle); quiet=a.optInt("quietMs",quiet);
        retries=a.optInt("retries",retries); maxSteps=a.optInt("maxSteps",maxSteps);
        noProgress=a.optInt("noProgress",noProgress); approval=a.optInt("approvalMs",approval);
        return new JSONObject().put("idleMs",idle).put("settleMs",settle).put("quietMs",quiet)
                .put("retries",retries).put("maxSteps",maxSteps).put("noProgress",noProgress).put("approvalMs",approval)
                .put("resumePollMs",resume.poll).put("resumeStableMs",resume.stable).put("resumeCooldownMs",resume.cooldown)
                .put("resumeMax",resume.max).put("resumeReturnMs",resume.returnAfter);
    }
    synchronized void begin(String tool,long epoch){
        if(epoch!=bridge.epoch || "stopped".equals(state) || !bridge.live())throw new SecurityException();
        if(!"active".equals(state)){started=System.currentTimeMillis();resume.arm(epoch);}
        busy=true; state="active"; action=tool; updated=System.currentTimeMillis();
        main.removeCallbacks(watch);
        notice.show(started);
    }
    synchronized void clearTarget(){
        revision=hash=label="";
    }
    synchronized boolean canResume(){return !busy && "active".equals(state) && SystemClock.elapsedRealtime()<deadline;}
    synchronized void renew(){
        if(!busy && "active".equals(state) && bridge.live() && SystemClock.elapsedRealtime()<deadline){
            deadline=SystemClock.elapsedRealtime()+idle;
        }
    }
    synchronized void waiting(long until){if("active".equals(state))pending=until;}
    synchronized void target(String value){if("active".equals(state))label=value;}
    synchronized void record(String tool,JSONObject result,long epoch)throws JSONException{
        if(bridge.epoch!=epoch || !"active".equals(state))return;
        action=tool; updated=System.currentTimeMillis();
        JSONObject page=result.optJSONObject("screen");
        if(page==null)page=result;
        if(page.has("revision")){
            revision=page.optString("revision");
            hash=digest(page);
        }
    }
    static String digest(JSONObject page){
        return Integer.toHexString((page.optString("app")+":"+(page.has("nodes")?page.optJSONArray("nodes"):page.optJSONArray("words"))).hashCode());
    }
    synchronized void finish(long epoch){
        if(epoch!=bridge.epoch || !"active".equals(state))return;
        resume.nextAction();
        pending=0; busy=false; deadline=SystemClock.elapsedRealtime()+idle;
        notice.show(started);
        main.removeCallbacks(watch); main.postDelayed(watch,idle);
    }
    private final Runnable watch=new Runnable(){
        public void run(){ synchronized(Progress.this){
            if(busy || !"active".equals(state))return;
            long left=deadline-SystemClock.elapsedRealtime();
            if(left>0)main.postDelayed(this,left); else end("idle");
        }}
    };
    synchronized void end(String reason){
        if("stopped".equals(state))return;
        state=reason; busy=false; pending=0; updated=System.currentTimeMillis();
        main.removeCallbacks(watch); notice.remove();resume.reset();
        if(!"idle".equals(reason)){
            bridge.epoch++; bridge.clearOcr(); bridge.revision=null; bridge.anchors=null; bridge.fingerprint=null;
            revision=hash=label="";
        }
    }
    synchronized JSONObject status(boolean details)throws JSONException{
        JSONObject o=new JSONObject().put("state",state).put("stopped","stopped".equals(state))
                .put("lastAction",action).put("lastUpdatedAt",updated).put("busy",busy);
        if(pending>0)o.put("pendingWaitUntil",pending);
        if(details)o.put("geminiResume",resume.diagnostic).put("app",bridge.target).put("lastTargetLabel",label).put("lastRevision",revision).put("recentHash",hash);
        return o;
    }
}
