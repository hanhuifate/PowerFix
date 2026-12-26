package com.operit.phonemcp;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.*;
import android.graphics.Path;
import android.util.DisplayMetrics;
import android.graphics.Rect;
import android.os.*;
import android.view.accessibility.*;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

public final class PhoneBridgeService extends AccessibilityService {
    static PhoneBridgeService instance;
    static Runnable changed;
    volatile BridgeSession session;
    String status = "";
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean registered;
    private final Object uiLock = new Object();
    private volatile long uiPulse, windowPulse;
    private SharedPreferences settings() {
        return getSharedPreferences("bridge_start_v1", MODE_PRIVATE);
    }
    boolean restoring() { return settings().getBoolean("restore",false); }
    private void listen() {
        if (registered) return;
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(off, filter);
        registered = true;
    }
    private void restoreConnection() {
        if (instance!=this || session!=null || !restoring()) return;
        listen();
        if (!unlocked() || !getSystemService(UserManager.class).isUserUnlocked()) {
            update("等待解锁后恢复");
            return;
        }
        SharedPreferences p = settings();
        try {
            if (!NamedTunnel.configured(this)) throw new IllegalStateException();
            String scope = p.getString("scope","");
            BridgeSession resumed=new BridgeSession(this,"",scope,p.getBoolean("clicks",false),
                    p.getBoolean("auto",false),true,true,p.getBoolean("shop",false));
            resumed.restored=true;
            resumed.ocrEnabled=p.getBoolean("ocr",false);
            start(resumed);
            android.util.Log.i("PhoneMCP","restore=started");
        } catch (RuntimeException invalid) { disconnect("恢复失败，请检查隧道和应用范围后重新连接"); }
    }
    // Manual disconnect must disarm restoration. Lifecycle unbind alone must not.
    void disconnect(String message) {
        settings().edit().putBoolean("restore",false).commit();
        end(message);
    }
    private final BroadcastReceiver off = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            BridgeSession s = session;
            if (s == null) { restoreConnection(); return; }
            boolean sleep = Intent.ACTION_SCREEN_OFF.equals(intent.getAction());
            if (sleep && !s.keep) { end("息屏后已断开"); return; }
            s.screenChanged(sleep);
            if (changed!=null) changed.run();
        }
    };

    @Override protected void onServiceConnected() {
        instance = this;
        if(session==null)getSystemService(android.app.NotificationManager.class).cancel(SessionNotice.ID);
        if (session==null) { update("未连接"); restoreConnection(); }
    }
    private volatile int wakeDialog=-1;
    private volatile long wakeAt;
    private volatile long launchStart;
    private volatile String launchTarget;
    private String launchMode(BridgeSession s){
        if(!s.auto || !s.clicks)return "not_automatic";
        String saved=getSharedPreferences("bridge_panel_profile",MODE_PRIVATE).getString("launch_scope",null);
        return saved==null?"disabled":s.scope.equals(saved)?"enabled":"scope_changed";
    }
    private int verifiedWake(BridgeSession s,SystemPrompt p){
        if(!s.auto || !s.clicks || p.ocr || !p.owner || !s.live() || !s.apps.contains(s.target)
                || !s.scope.equals(getSharedPreferences("bridge_panel_profile",MODE_PRIVATE).getString("launch_scope",null)))return -1;
        if(!s.target.equals(launchTarget) || wakeAt<launchStart)return -1;
        boolean focused=false;
        if(p.window!=wakeDialog){
            for(AccessibilityWindowInfo w:getWindows()){
                if(w.getId()==p.window && w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION
                        && w.isActive() && w.isFocused())focused=true;
            }
        }
        boolean verified=PromptPolicy.launchWindow(wakeDialog,p.window,SystemClock.uptimeMillis()-wakeAt,p.fromBridge,p.owner,focused);
        int id=PromptPolicy.wakeChoice(p.pkg,p.labels,verified,p.permission||p.dangerous);
        if(id<0)return -1;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(root==null)return -1;
        try{return root.getWindowId()==p.window && p.pkg.contentEquals(String.valueOf(root.getPackageName())) ? id:-1;}
        finally{root.recycle();}
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (session==null || getPackageName().contentEquals(Objects.toString(event.getPackageName(),""))) return;
        session.progress.resume.event(Objects.toString(event.getPackageName(),""));
        int type = event.getEventType();
        if(type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && "com.miui.securitycenter".contentEquals(Objects.toString(event.getPackageName(),""))
                && "com.miui.wakepath.ui.ConfirmStartActivity".contentEquals(Objects.toString(event.getClassName(),""))){
            wakeAt=event.getEventTime();
            wakeDialog=event.getWindowId();
        }
        if (type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || type==AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if(type!=AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) windowPulse++;
            synchronized (uiLock) { uiPulse++; uiLock.notifyAll(); }
        }
    }
    // Interrupt cancels accessibility feedback. Only an explicit disconnect clears restore.
    @Override public void onInterrupt() {
        if (session!=null) session.screenChanged(true);
    }
    @Override public boolean onUnbind(Intent intent) {
        if (instance == this) instance = null;
        end("已关闭");
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (instance == this) instance = null;
        end("已关闭");
        super.onDestroy();
    }
    boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isDeviceLocked()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    void begin(String url, String target, boolean clicks, boolean auto, boolean keep, boolean named, boolean restore) {
        if (session != null || !unlocked()) return;
        BridgeSession s = new BridgeSession(this,url,target,clicks,auto,keep,named,clicks);
        s.ocrEnabled = clicks && Build.VERSION.SDK_INT>=34;
        SharedPreferences.Editor edit = settings().edit().clear();
        if (BridgeRules.restore(s.named,s.keep,restore)) {
            edit.putBoolean("restore",true).putString("scope",s.scope)
                .putBoolean("clicks",s.clicks).putBoolean("auto",s.auto).putBoolean("shop",s.shop).putBoolean("ocr",s.ocrEnabled);
        }
        if (!edit.commit()) { update("保存连接设置失败，请重试"); return; }
        start(s);
    }
    private void start(BridgeSession s) {
        listen();
        session = s;
        update("连接中…");
        s.start();
    }
    void update(String message) {
        status = message;
        if (changed != null) changed.run();
    }
    void end(String message) {
        BridgeSession current = session;
        session = null;
        if (current != null) current.close();
        if (registered) { unregisterReceiver(off); registered = false; }
        if (current!=null && current.ocrEnabled) new Thread(WindowOcr::release,"ReleaseOCR").start();
        update(message);
    }

    private void waitForUi(long timeoutMs) {
        long start = SystemClock.elapsedRealtime();
        long seen;
        synchronized (uiLock) { seen = uiPulse; }
        SystemClock.sleep(50);
        synchronized (uiLock) {
            while (uiPulse==seen && SystemClock.elapsedRealtime()-start < timeoutMs) {
                long left = timeoutMs - (SystemClock.elapsedRealtime()-start);
                if (left<=0) break;
                try { uiLock.wait(left); }
                catch (InterruptedException done) { Thread.currentThread().interrupt(); return; }
            }
        }
    }

    private BridgeScreen snapshot(BridgeSession s) throws Exception {
        if (!s.live() || !s.apps.contains(s.target == null ? "" : s.target)) throw new SecurityException();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root==null) throw new SecurityException();
        BridgeScreen screen = new BridgeScreen();
        screen.window = root.getWindowId();
        try {
            if (!String.valueOf(root.getPackageName()).equals(s.target)) {
                root.recycle();
                throw new SecurityException();
            }
            screen.app = s.target;
            screen.shopping = s.shop;
            BridgeScreen.walk(screen.app,screen,root,0);
            if (!s.live()) throw new SecurityException();
            return screen;
        } catch (Exception fail) { screen.release(); throw fail; }
    }

    private boolean approve(BridgeSession s, String action) throws InterruptedException {
        if ("stopped".equals(s.progress.state))return false;
        if (s.auto) return BridgeRules.mayAct(s.connected(),unlocked(),s.clicks,s.auto,false);
        long epoch=s.epoch;
        if(!s.progress.notice.ask())return false;
        long until=SystemClock.elapsedRealtime()+s.progress.settle;
        while(s.epoch==epoch && s.live() && "com.android.systemui".equals(foreground())
                && SystemClock.elapsedRealtime()<until)waitForUi(100);
        return s.epoch==epoch && s.live() && s.clicks;
    }

    private boolean tap(BridgeSession s, int x, int y) throws Exception {
        if (!s.live() || "stopped".equals(s.progress.state)) return false;
        Path p = new Path();
        p.moveTo(x,y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p,0,60)).build();
        return sendGesture(gesture,60);
    }

    boolean sendGesture(GestureDescription gesture,int duration) throws InterruptedException {
        ArrayBlockingQueue<Boolean> done = new ArrayBlockingQueue<>(1);
        boolean sent = dispatchGesture(gesture,new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { done.offer(true); }
            @Override public void onCancelled(GestureDescription g) { done.offer(false); }
        },main);
        return sent && Boolean.TRUE.equals(done.poll(duration+1800L,TimeUnit.MILLISECONDS));
    }

    // No window access, app names, capabilities or pending commands in a locked reply.
    private JSONObject lockedReply(String tool) throws JSONException {
        JSONObject result = new JSONObject().put("connected",true).put("unlocked",false)
                .put("actionsEnabled",false).put("next","Phone is online. Unlock it before screen access. No reconnect needed.");
        if ("phone_ready".equals(tool) || "phone_device".equals(tool)) {
            result.put("bridgeVersion",McpContract.SERVER_VERSION);
            if ("phone_device".equals(tool)) {
                int percent = getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                if (percent>=0 && percent<=100) result.put("batteryPercent",percent);
            }
            return result;
        }
        return result.put("error","locked");
    }

    private JSONObject diagnostics(BridgeSession s,JSONObject o)throws JSONException{
        boolean grant=Build.VERSION.SDK_INT<33 || checkSelfPermission("android.permission.POST_NOTIFICATIONS")==0;
        Boolean popup=backgroundPopup();
        if(unlocked())o.put("launchApprovalMode",launchMode(s));
        o.put("geminiResumeEnabled",s.progress.resume.enabled()).put("geminiResume",s.progress.resume.diagnostic).put("POST_NOTIFICATIONS",grant).put("notificationsEnabled",s.progress.notice.enabled())
            .put("foregroundHosted",s.progress.notice.foreground).put("backgroundPopupGranted",JSONObject.wrap(popup))
            .put("bridgeVersion",McpContract.SERVER_VERSION);
        if(!grant || !s.progress.notice.enabled())o.put("notificationHint","设置 → 手机 MCP → 通知管理 → 允许通知和 MCP 操作中渠道");
        if(!Boolean.TRUE.equals(popup))o.put("popupHint","设置 → 应用管理 → 手机 MCP → 其他权限 → 后台弹出界面");
        try{
            JSONArray names=new JSONArray(),tools=McpContract.tools(this);
            for(int i=0;i<tools.length();i++)names.put(tools.getJSONObject(i).getString("name"));
            o.put("tools",names);
        }catch(Exception ignored){}
        return o;
    }

    JSONObject execute(BridgeSession s, String tool, JSONObject args) throws Exception {
        if ("session_keepalive".equals(tool)){s.progress.renew();return s.progress.status(false);}
        if ("session_status".equals(tool))return s.progress.status(false);
        if (!BridgeHealth.knownTool(tool)) throw new SecurityException();
        long epoch = s.epoch;
        if("session_end".equals(tool)){s.progress.end("done");return s.progress.status(false);}
        boolean active=!tool.matches("phone_(ready|device|apps|display|checkpoint|config)");
        long started=SystemClock.elapsedRealtime();
        String status = "blocked";
        String detail = "blocked";
        try {
            if (s.named && s.keep && s.connected() && !unlocked()) {
                JSONObject reply = lockedReply(tool);
                if (!s.connected() || epoch!=s.epoch) throw new SecurityException();
                status = detail = reply.has("error") ? "locked" : "locked_status";
                return tool.matches("phone_(ready|device)")?diagnostics(s,reply):reply;
            }
            if("phone_checkpoint".equals(tool))return s.progress.status(s.live());
            if("phone_config".equals(tool) && s.live())return s.progress.configure(args);
            if(active && "stopped".equals(s.progress.state))return new JSONObject().put("error","stopped");
            if(active){
                if(!tool.matches("phone_(launch|open)"))ensureTarget(s,epoch);
                s.progress.begin(tool,epoch);
            }
            JSONObject result="phone_batch".equals(tool)?batch(s,args,epoch):perform(s,tool,args,epoch);
            if ("stopped".equals(s.progress.state) && active)return unlocked()?result.put("error","stopped"):new JSONObject().put("error","locked");
            if (!s.live() || epoch!=s.epoch) throw new SecurityException();
            if(tool.matches("phone_(ready|device)") || result.has("error"))diagnostics(s,result);
            if(active && !"phone_batch".equals(tool))s.progress.record(tool,result,epoch);
            if(active && ("payment_blocked".equals(result.optString("error")) || result.has("manual")
                    || ("phone_batch".equals(tool) && result.has("error"))
                    || (result.optJSONObject("screen")!=null && result.optJSONObject("screen").has("manual"))))
                s.progress.end("idle");
            status = result.has("error") || !result.optBoolean("performed",true) ? "failed" : "ok";
            detail=result.has("manual") || (result.optJSONObject("screen")!=null && result.optJSONObject("screen").has("manual"))
                    ? "manual" : result.optString("error",status);
            if ("stale_target".equals(result.optString("error"))) {status = "stale_target";result.put("dispatched",false);}
            if ("stale_or_disabled".equals(result.optString("error"))) status = "stale_or_disabled";
            return result;
        } catch(Exception problem){
            if("stopped".equals(s.progress.state))return new JSONObject().put("error","stopped");
            throw problem;
        } finally {
            if("phone_batch".equals(tool))s.batchApp=null;
            if(active)s.progress.finish(epoch);
            s.health.result(tool,detail);
            s.refreshStatus();
            android.util.Log.i("PhoneMCP","tool="+tool+" result="+status+" elapsedMs="+(SystemClock.elapsedRealtime()-started));
        }
    }

    private boolean ensureTarget(BridgeSession s, long epoch) {
        if (!s.live() || s.epoch!=epoch) return false;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null) return false;
        try {
            String visible=String.valueOf(root.getPackageName());
            if (s.batchApp!=null && !visible.equals(s.batchApp))return false;
            if (!s.apps.contains(visible) || !s.live() || s.epoch!=epoch) return false;
            if (!visible.equals(s.target)) { s.progress.clearTarget(); s.clearOcr(); s.revision=null; s.anchors=null; s.fingerprint=null; }
            s.target=visible;
            return true;
        } finally { root.recycle(); }
    }

    private String resolveApp(BridgeSession s, JSONObject args) throws Exception {
        if (args.has("package")) {
            String pkg = args.getString("package");
            return s.apps.contains(pkg) ? pkg : null;
        }
        String name = args.optString("name","").trim();
        if (name.isEmpty()) return s.target;
        String exact=null, partial=null;
        int exacts=0;
        int partials=0;
        android.content.pm.PackageManager pm = getPackageManager();
        for (String pkg:s.apps) {
            try {
                if (pm.getLaunchIntentForPackage(pkg)==null) continue;
                String label=pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString();
                if (name.equalsIgnoreCase(pkg)) return pkg;
                if (name.equalsIgnoreCase(label)) { exact=pkg; exacts++; }
                else if (label.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))
                        || pkg.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))) {
                    partial=pkg; partials++;
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException gone) { }
        }
        if (exacts!=0) return exacts==1 ? exact : null;
        return partials==1 ? partial : null;
    }

    private JSONArray listApps(BridgeSession s) throws Exception {
        JSONArray apps = new JSONArray();
        for (String pkg:s.apps) {
            try {
                android.content.pm.PackageManager pm = getPackageManager();
                if (pm.getLaunchIntentForPackage(pkg)!=null)
                    apps.put(new JSONObject().put("package",pkg)
                            .put("label",pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString()));
            } catch (android.content.pm.PackageManager.NameNotFoundException gone) { }
        }
        return apps;
    }

    private static boolean matches(String label, String text) {
        if (label==null || text==null) return false;
        String a=label.trim().toLowerCase(Locale.ROOT), b=text.trim().toLowerCase(Locale.ROOT);
        return !a.isEmpty() && !b.isEmpty() && (a.equals(b) || a.contains(b));
    }

    private JSONObject findOnScreen(BridgeSession s, long epoch, String text, boolean clickableOnly) throws Exception {
        JSONObject screen = read(s, epoch);
        JSONArray nodes = screen.optJSONArray("nodes");
        JSONArray hits = new JSONArray();
        if (nodes!=null) {
            for (int i=0;i<nodes.length();i++) {
                JSONObject row = nodes.getJSONObject(i);
                String label=row.optString("label");
                if (clickableOnly ? !label.trim().equalsIgnoreCase(text.trim()) : !matches(label,text)) continue;
                if (clickableOnly && !row.has("risk") && (!row.optBoolean("click") || row.optBoolean("shop") || row.optBoolean("search"))) continue;
                hits.put(row);
            }
        }
        return new JSONObject().put("app",s.target).put("revision",screen.optString("revision"))
                .put("matches",hits).put("source",screen.optString("source","nodes")).put("screen",screen);
    }

    private static final class NoControls extends Exception {}

    private JSONObject read(BridgeSession s, long epoch) throws Exception {
        s.visual=null;
        s.revision=null;
        BridgeScreen snap = snapshot(s);
        try {
            if (epoch!=s.epoch || !s.live()) throw new SecurityException();
            if (snap.checkout) {
                s.revision=null;
                s.fingerprint=null;
                s.anchors=null;
                return new JSONObject().put("app",snap.app).put("manual","checkout_or_order")
                        .put("actionsEnabled",false).put("totals",snap.totals);
            }
            boolean corners=snap.adWithoutClose();
            boolean fallback=s.ocrEnabled && (snap.needsOcr() || corners);
            if (fallback) {
                s.selectOcr();
                if(s.ocrApp!=null) {
                    try {
                        WindowOcr.Page page=BridgeCapture.read(this,s,epoch);
                        if(!s.live() || epoch!=s.epoch || !page.app.equals(s.ocrApp)
                                || page.window!=snap.window) throw new SecurityException();
                        boolean actionable=false;
                        for(int i=0;i<page.words.length();i++) actionable |= page.words.getJSONObject(i).optBoolean("click");
                        // Retain usable native scrolling when OCR has only decorative labels.
                        if(corners && !snap.nodes.isEmpty()){
                            for(int i=0;i<page.words.length();i++){
                                JSONObject word=page.words.getJSONObject(i);
                                if(word.optBoolean("cornerExit")){
                                    s.visual=page;
                                    snap.exitHints.put(new JSONObject(word.toString()).put("revision",page.revision));
                                }
                            }
                        }else if(page.words.length()>0 && (actionable || snap.nodes.isEmpty())) {
                            s.visual=page;
                            return new JSONObject().put("app",page.app).put("revision",page.revision)
                                    .put("nodes",page.words).put("source","ocr").put("actionsEnabled",true);
                        }
                    } catch(java.io.IOException | java.util.concurrent.TimeoutException |
                            java.util.concurrent.ExecutionException unavailable) {
                        android.util.Log.i("PhoneMCP","ocr=fallback_unavailable");
                    }
                    if(!s.live() || epoch!=s.epoch) throw new SecurityException();
                }
            }
            if (snap.nodes.isEmpty()) throw new NoControls();
            String id = UUID.randomUUID().toString();
            s.fingerprint = snap.fingerprint();
            s.anchors = snap.anchors;
            s.revisionAt = SystemClock.elapsedRealtime();
            s.revision = id;
            return new JSONObject().put("app",snap.app).put("revision",id)
                    .put("nodes",snap.compact()).put("ocrExitHints",snap.exitHints).put("actionsEnabled",s.clicks).put("source","native")
                    .put("ocrFallback",!fallback?"not_needed":s.ocrApp==null?"not_allowed":"no_safe_target");
        } finally { snap.release(); }
    }

    // A single action can include its next observation. Never replay the action if the UI is late.
    private JSONObject observe(BridgeSession s,long epoch,JSONObject out) throws JSONException {
        long start=SystemClock.elapsedRealtime(), until=start+s.progress.settle;
        long changed=start, pulse=uiPulse;
        String last=null;
        boolean stable=false;
        do{
            if(epoch!=s.epoch || !s.live())return out.put("error","stopped").put("screenIsLastKnown",true);
            waitForUi(Math.min(150,Math.max(1,until-SystemClock.elapsedRealtime())));
            long now=SystemClock.elapsedRealtime();
            try{
                BridgeScreen sample=snapshot(s);
                try{
                    String fp=sample.fingerprint();
                    if(!fp.equals(last) || pulse!=uiPulse){last=fp;changed=now;pulse=uiPulse;}
                    if(!sample.loading && !sample.nodes.isEmpty() && now-changed>=s.progress.quiet
                            && now-start>=2L*s.progress.quiet){stable=true;break;}
                }finally{sample.release();}
            }catch(Exception transition){last=null;changed=now;}
        }while(SystemClock.elapsedRealtime()<until);
        for(int attempt=0;epoch==s.epoch && s.live();attempt++){
            try{return out.put("screen",read(s,epoch)).put("stable",stable);}
            catch(Exception unavailable){
                if(attempt>=s.progress.retries || !s.target.equals(foreground()))break;
                waitForUi(Math.max(1,s.progress.quiet));
            }
        }
        return out.put("stable",false).put("next","Screen unavailable. Do not repeat the action.");
    }

    // A vendor permission gate may silently abort startActivity(). Confirm the actual
    // active package without reading labels from any other window or sending a second launch.
    private JSONObject launchDialog(BridgeSession s,long epoch,String pkg,JSONObject info,long until)throws Exception{
        SystemPrompt p=s.prompt;
        info.put("foreground",false).put("error","system_chooser_blocked");
        if(p==null || !p.revision.equals(info.optString("promptRevision")) || !s.live() || epoch!=s.epoch
                || !pkg.equals(s.target) || !p.owner || p.dangerous)return info;
        boolean owner=p.permission;
        for(String label:p.labels)owner|=PromptPolicy.permanent(label);
        int wake=-1;
        if(owner && info.optBoolean("requested")){
            String reason=launchMode(s);
            if("enabled".equals(reason)){
                if(p.permission || p.dangerous)reason="sensitive_prompt";
                else if(p.ocr)reason="ocr_only";
                else if(PromptPolicy.wakeChoice(p.pkg,p.labels,true,false)<0)reason="unexpected_choices";
                else {
                    // Window content can precede TYPE_WINDOW_STATE_CHANGED on HyperOS.
                    // Only retry observation. Never launch twice or replay a click.
                    long deadline=Math.min(until,SystemClock.elapsedRealtime()+1600);
                    do {
                        if(!s.live() || epoch!=s.epoch || !pkg.equals(s.target))return info;
                        wake=verifiedWake(s,p);
                        if(wake>=0)break;
                        waitForUi(100);
                    }while(SystemClock.elapsedRealtime()<deadline);
                    reason=wake>=0?"verified":wakeDialog<0?"activity_event_missing":
                            wakeDialog!=p.window?(!p.fromBridge?"caller_missing":"dialog_not_focused"):"inactive_window";
                }
            }
            info.put("launchCheck",reason);
            android.util.Log.i("PhoneMCP","launchCheck="+reason);
        }
        if(wake>=0)owner=false;
        if(!owner){
            if(!s.auto || !s.clicks || p.ocr || !info.optBoolean("requested"))return info;
            int choice=wake>=0?wake:PromptPolicy.launchChoice(p.pkg,p.app,p.labels,p.chooser);
            if(choice<0)return info;
            // The dialog animates after its first content event. Require two stable
            // observations of the same native controls, never replay the action.
            if(wake>=0)waitForUi(250);
            SystemPrompt fresh=SystemPrompt.scan(this,s,epoch);
            try{
                for(int attempt=0;wake>=0 && attempt<6 && !p.same(fresh);attempt++){
                    if(fresh==null || p.window!=fresh.window || !p.app.equals(fresh.app)
                            || !p.pkg.equals(fresh.pkg) || !p.labels.equals(fresh.labels)
                            || fresh.permission || fresh.dangerous || fresh.ocr || !fresh.owner
                            || verifiedWake(s,fresh)!=choice)return info.put("launchCheck","dialog_changed");
                    fresh.release();
                    p=fresh;
                    waitForUi(130);
                    fresh=SystemPrompt.scan(this,s,epoch);
                }
                if(!p.same(fresh)||fresh.permission||fresh.dangerous||!fresh.owner||!s.live()
                        || epoch!=s.epoch || !pkg.equals(s.target))return info.put("launchCheck","not_stable");
                if(wake>=0 && verifiedWake(s,fresh)!=choice)return info.put("launchCheck","focus_lost");
                AccessibilityNodeInfo node=fresh.controls.get(choice);
                if(node==null||!node.refresh()||!node.isClickable()||!node.isEnabled()||!node.isVisibleToUser())return info.put("launchCheck","node_unavailable");
                s.prompt=null;
                wakeDialog=-1;
                if(!node.performAction(AccessibilityNodeInfo.ACTION_CLICK))return info.put("launchCheck","native_click_failed");
                info.put("autoSelected",true);
                android.util.Log.i("PhoneMCP",wake>=0?"launchChoice=verified_start":"launchChoice=ordinary");
            }finally{if(fresh!=null)fresh.release();}
        }else{
            info.put("manual","owner_authorization").put("next","Wait for the owner to decide on the phone. Continue with phone_screen once the target is visible. Do not repeat launch.");
        }
        while(SystemClock.elapsedRealtime()<until && s.live() && epoch==s.epoch && pkg.equals(s.target)){
            waitForUi(240);
            if(!pkg.equals(foreground()))continue;
            s.prompt=null;
            JSONObject done=new JSONObject().put("app",pkg).put("requested",true).put("foreground",true)
                    .put("autoSelected",!owner);
            return observe(s,epoch,done);
        }
        if(owner && s.live() && epoch==s.epoch && pkg.equals(foreground())){
            s.prompt=null;
            return observe(s,epoch,new JSONObject().put("app",pkg).put("foreground",true));
        }
        return info;
    }
    private JSONObject verifyLaunch(BridgeSession s,long epoch,String pkg,JSONObject out) throws Exception {
        long until=SystemClock.elapsedRealtime()+12000;
        boolean seen=false;
        do {
            waitForUi(250);
            if (!s.live() || epoch!=s.epoch || !pkg.equals(s.target)) throw new SecurityException();
            AccessibilityNodeInfo root=getRootInActiveWindow();
            if (root==null) { seen=false; continue; }
            try {
                String current=String.valueOf(root.getPackageName());
                if (BridgeRules.chooser(current) || PromptPolicy.system(current)) {
                    JSONObject info=systemPrompt(s,epoch,new JSONObject(out.toString()),current);
                    if (!info.has("promptActions")) {
                        waitForUi(260);
                        String pPkg=promptPackage();
                        if (!pPkg.isEmpty()) info=systemPrompt(s,epoch,new JSONObject(out.toString()),pPkg);
                    }
                    return launchDialog(s,epoch,pkg,info,until);
                }
                seen=pkg.equals(current);
            }
            finally { root.recycle(); }
            if (!seen) {
                String pPkg=promptPackage();
                if (!pPkg.isEmpty()) {
                    JSONObject info=systemPrompt(s,epoch,new JSONObject(out.toString()),pPkg);
                    if (info.has("promptActions")) return launchDialog(s,epoch,pkg,info,until);
                }
                continue;
            }
            try {
                JSONObject screen=read(s,epoch);
                android.util.Log.i("PhoneMCP","launch=foreground screen=available");
                return out.put("foreground",true).put("screen",screen);
            } catch (Exception waiting) { /* still loading or protected */ }
        } while (SystemClock.elapsedRealtime()<until);
        s.revision=null;
        android.util.Log.i("PhoneMCP",seen ? "launch=foreground screen=unavailable" : "launch=unconfirmed");
        if (seen) return out.put("foreground",true).put("next","Target visible but controls unavailable. Do not repeat launch. Ask owner if protected.");
        return out.put("foreground",false).put("backgroundPopupGranted",JSONObject.wrap(backgroundPopup())).put("error","foreground_not_confirmed")
                .put("next","Do not repeat launch. Check the phone. HyperOS may require Phone MCP permission to display pop-ups in background.");
    }

    private JSONObject systemPrompt(BridgeSession s,long epoch,JSONObject out,String pkg)throws JSONException{
        if(!PromptPolicy.system(pkg))return out;
        try{
            SystemPrompt p=SystemPrompt.scan(this,s,epoch);
            if(p!=null){
                p.release();
                s.prompt=p;
                out.remove("manual");
                return p.describe(out);
            }
        }catch(Exception | LinkageError unavailable){out.put("ocrFallback","unavailable");}
        return out.put("manual","system_prompt").put("next","Check this system dialog on the phone.");
    }
    private JSONObject promptAction(BridgeSession s,JSONObject args,long epoch)throws Exception{
        JSONObject out=new JSONObject().put("app",s.target);
        if(args.has("text")){
            String text=args.getString("text").trim();
            SystemPrompt match=SystemPrompt.scan(this,s,epoch);
            if(match==null)return out.put("error","not_found");
            match.release();
            if(match.permission && PromptPolicy.consent(text))return out.put("error","inspect_and_confirm_on_phone");
            int index=-1, hits=0;
            for(int i=0;i<match.labels.size();i++){
                if(match.labels.get(i).trim().equalsIgnoreCase(text)){index=i;hits++;}
            }
            if(hits==0)return out.put("error","not_found");
            if(hits>1)return out.put("error","ambiguous");
            s.prompt=match;
            args=new JSONObject().put("id",index).put("revision",match.revision);
        }
        if(!args.has("id") && !args.has("revision")){
            String pPkg=promptPackage();
            systemPrompt(s,epoch,out,pPkg.isEmpty()?foreground():pPkg);
            return out.has("promptActions")?out:out.put("error","no_verified_prompt");
        }
        SystemPrompt saved=s.prompt;s.prompt=null;
        int id=args.optInt("id",-1);
        if(saved==null || id<0 || id>=saved.labels.size() || !saved.revision.equals(args.optString("revision"))
                || SystemClock.elapsedRealtime()-saved.at>90000)return out.put("error","stale_target");
        String label=saved.labels.get(id);
        if(PromptPolicy.permanent(label))return out.put("error","owner_authorization_on_phone");
        if(saved.permission && PromptPolicy.consent(label)){
            if(!args.optBoolean("confirmOnPhone"))return out.put("error","owner_confirmation_required");
            if(!s.progress.notice.ask())return out.put("error","declined");
            long until=SystemClock.elapsedRealtime()+s.progress.settle;
            while(s.live() && epoch==s.epoch && "com.android.systemui".equals(foreground())
                    && SystemClock.elapsedRealtime()<until)waitForUi(100);
        }else if(!approve(s,"系统弹窗 · "+label))return out.put("error","declined");
        SystemPrompt fresh=SystemPrompt.scan(this,s,epoch);
        try{
            if(!saved.same(fresh) || !s.live() || epoch!=s.epoch)
                return out.put("error","stale_target");
            AccessibilityNodeInfo n=fresh.controls.get(id);
            Rect box=fresh.boxes.get(id);
            if(n!=null && (!n.refresh() || !n.isEnabled() || !n.isVisibleToUser() || !n.isClickable()))return out.put("error","stale_target");
            if(!s.live() || epoch!=s.epoch)return out.put("error","stopped");
            boolean ok=(fresh.ocr || n==null)?tap(s,box.centerX(),box.centerY()):n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if(!ok && !fresh.ocr && !box.isEmpty())ok=tap(s,box.centerX(),box.centerY());
            out.put("performed",ok).put("source",fresh.ocr?"system_ocr":"system_native");
            if(!ok)return out.put("error","unconfirmed");
            waitForUi(Math.max(220,s.progress.quiet));
            String nextPrompt=promptPackage();
            if(!nextPrompt.isEmpty())return systemPrompt(s,epoch,out,nextPrompt);
            return observe(s,epoch,out);
        }finally{if(fresh!=null)fresh.release();}
    }

    private Boolean backgroundPopup() {
        try {
            android.app.AppOpsManager ops=getSystemService(android.app.AppOpsManager.class);
            java.lang.reflect.Method check=android.app.AppOpsManager.class.getMethod("checkOpNoThrow", int.class, int.class, String.class);
            int mode=(Integer) check.invoke(ops, 10021, android.os.Process.myUid(), getPackageName());
            if (mode==android.app.AppOpsManager.MODE_ALLOWED) return true;
            if (mode==android.app.AppOpsManager.MODE_IGNORED || mode==android.app.AppOpsManager.MODE_ERRORED) return false;
        } catch (Exception ignored) { }
        return null;
    }

    boolean navigate(int action) { return performGlobalAction(action); }

    // Check the actual foreground window before and after any confirmation.
    private int navigationWindow(BridgeSession s,long epoch,boolean swipe,int x,int y,int x2,int y2) throws Exception {
        if (!s.live() || s.epoch!=epoch) return -1;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null) return -1;
        Rect bounds=new Rect();
        root.getBoundsInScreen(bounds);
        BridgeScreen screen=new BridgeScreen();
        try {
            int window=root.getWindowId();
            if (s.target==null || !s.apps.contains(s.target) || !s.target.equals(String.valueOf(root.getPackageName()))) {
                root.recycle();
                return -1;
            }
            BridgeScreen.walk(s.target,screen,root,0);
            if (screen.checkout || screen.nodes.isEmpty() || !s.live() || epoch!=s.epoch) return -1;
            if (swipe) {
                if(screen.sensitiveGesture) return -1;
                boolean vertical=Math.abs(y2-y)>=2L*Math.abs(x2-x) && Math.abs(y2-y)>=120*getResources().getDisplayMetrics().density;
                DisplayMetrics m=getResources().getDisplayMetrics();
                int edge=(int)(24*m.density);
                if (!bounds.intersect(edge,edge,m.widthPixels-edge,m.heightPixels-edge)
                        || !bounds.contains(x,y) || !bounds.contains(x2,y2)
                        || Math.hypot(x2-x,y2-y)<Math.max(48,32*m.density)) return -1;
                Rect box=new Rect();
                for(int i=0;i<screen.nodes.size();i++) {
                    screen.nodes.get(i).getBoundsInScreen(box);
                    JSONObject row=screen.rows.getJSONObject(i);
                    if (box.contains(x,y) && (row.has("risk") || row.optBoolean("shop") || row.optBoolean("edit")
                            || (!vertical && !BridgeRules.safe(row.optString("label"))))) return -1;
                }
            }
            return window;
        } finally { screen.release(); }
    }

    private JSONObject navigation(BridgeSession s,String tool,JSONObject args,long epoch) throws Exception {
        JSONObject result=new JSONObject();
        if (!ensureTarget(s,epoch)) return result.put("error","target_not_foreground");
        boolean swipe="phone_swipe".equals(tool);
        String action=swipe ? "swipe" : args.getString("action");
        if (!swipe && !"back".equals(action) && !"home".equals(action)) return result.put("error","unsupported_global_action");
        int x=args.optInt("x1"), y=args.optInt("y1"), x2=args.optInt("x2"), y2=args.optInt("y2");
        int win=navigationWindow(s,epoch,swipe,x,y,x2,y2);
        if (win<0) return result.put("error","unsafe_window_or_gesture");
        if (!approve(s,s.target+" · "+(swipe ? "滑动" : "home".equals(action) ? "回到桌面" : "返回")))
            return result.put("error","declined");
        if (win!=navigationWindow(s,epoch,swipe,x,y,x2,y2) || !s.live() || epoch!=s.epoch)
            return result.put("error","stale_target");
        s.revision=null; s.anchors=null; s.fingerprint=null;
        boolean ok;
        if (swipe) {
            int ms=Math.max(120,Math.min(2000,args.optInt("ms",280)));
            Path path=new Path(); path.moveTo(x,y); path.lineTo(x2,y2);
            ok=sendGesture(new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path,0,ms)).build(),ms);
        } else {
            ok=navigate("home".equals(action) ? GLOBAL_ACTION_HOME : GLOBAL_ACTION_BACK);
        }
        result.put("performed",ok);
        if (!ok) return result.put("error",swipe ? "gesture_failed" : "navigation_failed");
        return "home".equals(action) ? result.put("screenUnavailable","outside_authorized_app") : observe(s,epoch,result);
    }

    private JSONObject waitScreen(BridgeSession s,JSONObject args,long epoch) throws Exception {
        int ms=args.optInt("ms",600);
        long end=SystemClock.elapsedRealtime()+ms;
        String want=args.optString("text","").trim();
        boolean found=want.isEmpty();
        s.progress.waiting(System.currentTimeMillis()+ms);
        try {
            while(SystemClock.elapsedRealtime()<end){
                if(!s.live() || epoch!=s.epoch)return new JSONObject().put("error","stopped");
                if(!want.isEmpty()){
                    BridgeScreen page=snapshot(s);
                    try{
                        for(int i=0;i<page.rows.length();i++)if(matches(page.rows.getJSONObject(i).optString("label"),want)){found=true;break;}
                    }finally{page.release();}
                    if(found)break;
                }
                SystemClock.sleep(Math.max(0,Math.min(120,end-SystemClock.elapsedRealtime())));
            }
            JSONObject out=new JSONObject().put("matched",found);
            if(!found)out.put("error","wait_timeout");
            if(args.optBoolean("returnScreen",true)){
                observe(s,epoch,out);
                JSONObject page=out.optJSONObject("screen");
                if(page!=null)for(Iterator<String> keys=page.keys();keys.hasNext();){
                    String key=keys.next(); out.put(key,page.get(key));
                }
            }
            return out;
        } finally {s.progress.waiting(0);}
    }

    private JSONObject batch(BridgeSession s,JSONObject args,long epoch)throws Exception{
        JSONObject out=new JSONObject().put("completed",0);
        if(!ensureTarget(s,epoch))return out.put("error","target_not_foreground");
        String app=s.target;
        s.batchApp=app;
        JSONArray steps=args.getJSONArray("steps");
        long total=(long)steps.length()*args.optInt("repeat",1);
        if(s.progress.maxSteps>0 && total>s.progress.maxSteps)return out.put("error","step_limit");
        String last=null; int unchanged=0;
        for(long i=0;i<total;i++){
            if(epoch!=s.epoch || !s.live())return out.put("error","stopped").put("screenIsLastKnown",true);
            JSONObject step=steps.getJSONObject((int)(i%steps.length()));
            String tool=step.getString("tool");
            JSONObject a=step.optJSONObject("args");
            if(a==null)a=new JSONObject();
            String current=foreground();
            if(!app.equals(current) && !("phone_prompt".equals(tool) && PromptPolicy.system(current)))
                return out.put("error","target_not_foreground").put("screenIsLastKnown",true);
            if("phone_prompt".equals(tool) && app.equals(current) && step.optBoolean("optional"))continue;
            s.progress.begin(tool,epoch);
            JSONObject r;
            try { r=perform(s,tool,a,epoch); }
            catch(Exception failure){return out.put("error",epoch!=s.epoch?"stopped":"blocked_or_unavailable");}
            if(epoch!=s.epoch || !s.live())return out.put("error","stopped").put("screenIsLastKnown",true);
            s.progress.record(tool,r,epoch);
            JSONObject page=r.optJSONObject("screen");
            if(page==null && (r.has("nodes") || r.has("manual")))page=r;
            if(page!=null)out.put("screen",page);
            current=foreground();
            if(!app.equals(current)){
                if(PromptPolicy.system(current) && !r.has("error") && r.optBoolean("performed",true)
                        && i+1<total && "phone_prompt".equals(steps.getJSONObject((int)((i+1)%steps.length())).getString("tool"))){
                    out.put("completed",i+1);continue;
                }
                if(PromptPolicy.system(current))systemPrompt(s,epoch,out,current);
                return out.put("error",r.optString("error","target_not_foreground")).put("screenIsLastKnown",true);
            }
            if(page!=null && page.has("manual"))return out.put("error","manual");
            if(r.has("error") || !r.optBoolean("performed",true)){
                if(step.optBoolean("optional") && "not_found".equals(r.optString("error")))continue;
                try{out.put("screen",read(s,epoch));s.progress.record(tool,out,epoch);}catch(Exception ignored){}
                if(r.has("risk"))out.put("risk",r.optString("risk"));
                return out.put("error",r.optString("error","unconfirmed")).put("failedStep",i);
            }
            out.put("completed",i+1);
            if(r.optBoolean("performed") && page==null)return out.put("error","screen_unavailable");
            if(page!=null && r.optBoolean("performed")){
                String hash=Progress.digest(page);
                unchanged=hash.equals(last)?unchanged+1:0; last=hash;
                if(s.progress.noProgress>0 && unchanged>=s.progress.noProgress)return out.put("error","no_progress");
            }
        }
        return out;
    }

    boolean sameWindow(String pkg,int window){
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(root==null)return false;
        try{return window==root.getWindowId() && pkg.equals(String.valueOf(root.getPackageName()));}
        finally{root.recycle();}
    }
    String foreground(){
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if(root==null)return "";
        try{return String.valueOf(root.getPackageName());}finally{root.recycle();}
    }
    String promptPackage(){
        AccessibilityNodeInfo root=SystemPrompt.findPromptRoot(this);
        if(root==null)return "";
        try{return String.valueOf(root.getPackageName());}finally{root.recycle();}
    }

    private JSONObject perform(BridgeSession s, String tool, JSONObject args, long epoch) throws Exception {
        if (!s.live() || epoch!=s.epoch) throw new SecurityException();
        JSONObject out = new JSONObject().put("app",s.target);
        boolean readOnlyPrompt = "phone_prompt".equals(tool) && !args.has("id") && !args.has("revision") && !args.has("text");
        if (!s.clicks && !readOnlyPrompt && !tool.matches("phone_(ready|screen|find|device|apps|display|wait)"))
            return out.put("error","read_only").put("next","Only authorized reading is enabled. Do not retry actions.");
        if ("phone_ready".equals(tool) || "phone_display".equals(tool)) {
            DisplayMetrics metrics=getResources().getDisplayMetrics();
            JSONObject info=new JSONObject().put("width",metrics.widthPixels).put("height",metrics.heightPixels)
                    .put("density",metrics.densityDpi).put("display",metrics.widthPixels+"x"+metrics.heightPixels+" density="+metrics.densityDpi);
            if ("phone_display".equals(tool)) return info;
            return info.put("backgroundPopupGranted",JSONObject.wrap(backgroundPopup())).put("bridgeVersion",McpContract.SERVER_VERSION).put("connected",true).put("unlocked",true).put("actionsEnabled",s.clicks)
                    .put("automatic",s.auto).put("shopping",s.shop).put("ocr",s.ocrEnabled)
                    .put("allowedAppCount",s.apps.size()).put("next","Use phone_apps for authorized apps or phone_screen for an authorized screen.");
        }
        if ("phone_prompt".equals(tool))return promptAction(s,args,epoch);
        if (!tool.matches("phone_(apps|device|open|launch)") && !ensureTarget(s,epoch)) {
            String pPkg="phone_screen".equals(tool)?promptPackage():"";
            return !pPkg.isEmpty()
                    ? systemPrompt(s,epoch,out,pPkg).put("error","system_prompt")
                    : out.put("error","target_not_foreground").put("next","Bring an authorized app to the foreground and unlock the phone.");
        }
        out.put("app",s.target);
        if ("phone_click".equals(tool) && s.visual!=null && s.visual.revision.equals(args.optString("revision")))
            tool="phone_ocr_click";
        if ("phone_ocr".equals(tool) || "phone_ocr_click".equals(tool)) {
            if (!ensureTarget(s,epoch)) return out.put("error","target_not_foreground");
            s.selectOcr();
            if (Build.VERSION.SDK_INT<34 || s.target==null || !s.target.equals(s.ocrApp))
                return out.put("error","ocr_disabled_or_protected_app");
            WindowOcr.Page previous=s.visual;
            s.visual=null;
            s.revision=null;
            boolean touch="phone_ocr_click".equals(tool);
            try {
                if(touch) {
                    if(!s.clicks || previous==null || !previous.revision.equals(args.getString("revision"))
                            || !previous.app.equals(s.target)) return out.put("error","stale_or_disabled");
                    int id=args.getInt("id");
                    if(previous.words.getJSONObject(id).has("risk") && !args.optBoolean("allowPayment"))return blocked(out);
                    if(!previous.words.getJSONObject(id).getBoolean("click")) throw new SecurityException();
                    if(!approve(s,s.target+" · OCR 点击「"+previous.words.getJSONObject(id).getString("label")+"」"))
                        return out.put("error","declined");
                    if(epoch!=s.epoch || !s.live()) throw new SecurityException();
                    WindowOcr.Page now=BridgeCapture.read(this,s,epoch);
                    Rect box=WindowOcr.match(previous,id,now);
                    if(!args.optBoolean("allowPayment"))for(int i=0;i<now.boxes.size();i++)
                        if(now.boxes.get(i).equals(box) && now.words.getJSONObject(i).has("risk"))return blocked(out);
                    if(epoch!=s.epoch || !s.live() || !now.app.equals(s.ocrApp)) throw new SecurityException();
                    boolean ok=tap(s,box.centerX(),box.centerY());
                    out.put("performed",ok);
                    return ok ? observe(s,epoch,out) : out;
                }
                WindowOcr.Page page=BridgeCapture.read(this,s,epoch);
                if (!s.live() || epoch!=s.epoch || !page.app.equals(s.ocrApp)) throw new SecurityException();
                s.visual=page;
                android.util.Log.i("PhoneMCP","ocr_words="+page.words.length());
                return page.answer();
            } catch (LinkageError | Exception problem) {
                android.util.Log.i("PhoneMCP","ocr_error="+problem.getClass().getSimpleName());
                return out.put("error","ocr_unavailable_or_target_changed");
            }
        }
        // Metadata requests must not consume an OCR target between reading and clicking.
        if ("phone_device".equals(tool)) {
            BatteryManager battery = getSystemService(BatteryManager.class);
            return new JSONObject().put("connected",true).put("unlocked",true).put("actionsEnabled",s.clicks)
                    .put("batteryPercent",battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                    .put("charging",battery.isCharging()).put("powerSave",getSystemService(PowerManager.class).isPowerSaveMode())
                    .put("backgroundPopupGranted",JSONObject.wrap(backgroundPopup())).put("android",Build.VERSION.RELEASE).put("actions",s.clicks).put("automatic",s.auto).put("shopping",s.shop)
                    .put("bridgeVersion",getPackageManager().getPackageInfo(getPackageName(),0).versionName)
                    .put("allowedAppCount",s.apps.size()).put("ocrEnabled",s.ocrEnabled && s.clicks && Build.VERSION.SDK_INT>=34)
                    .put("displayAdbEnabled",false).put("connection",s.named?"fixed":s.direct?"temporary":"relay")
                    .put("restored",s.restored);
        }
        if ("phone_apps".equals(tool)) {
            return out.put("apps",listApps(s)).put("actionsEnabled",s.clicks);
        }
        s.visual=null;
        if ("phone_launch".equals(tool) || "phone_open".equals(tool)) {
            String pkg = resolveApp(s,args);
            if (pkg==null) return out.put("error",args.has("package")?"app_not_authorized":"choose_with_phone_apps_then_phone_launch")
                    .put("next","Use phone_apps and specify one exact authorized package.");
            if (!s.apps.contains(pkg)) throw new SecurityException();
            if (pkg.equals(s.target)) {
                AccessibilityNodeInfo root=getRootInActiveWindow();
                if (root!=null) {
                    boolean visible=pkg.equals(String.valueOf(root.getPackageName()));
                    root.recycle();
                    if (visible) return verifyLaunch(s,epoch,pkg,out.put("requested",false));
                }
            }
            if (!approve(s,"打开 " + pkg)) return out.put("error","declined");
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch==null || !s.live() || epoch!=s.epoch) throw new SecurityException();
            s.revision = null;
            s.anchors=null;
            s.fingerprint=null;
            s.progress.clearTarget();
            s.target = pkg;
            launchTarget=pkg;
            launchStart=SystemClock.uptimeMillis();
            wakeDialog=-1;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                if (launch.getComponent()==null) startActivity(launch);
                else getSystemService(android.content.pm.LauncherApps.class)
                        .startMainActivity(launch.getComponent(),android.os.Process.myUserHandle(),null,null);
            } catch (SecurityException | ActivityNotFoundException denied) {
                if (!s.live() || epoch!=s.epoch) throw new SecurityException();
                startActivity(launch);
            }
            return verifyLaunch(s,epoch,pkg,out.put("app",pkg).put("requested",true));
        }
        if ("phone_swipe".equals(tool) || "phone_global".equals(tool)) return navigation(s,tool,args,epoch);
        if (tool.matches("phone_(screen|find|act|query|wait)")) {
            if (!ensureTarget(s,epoch)) return out.put("error","target_not_foreground");
            try {
                if ("phone_wait".equals(tool)) return waitScreen(s,args,epoch);
                if ("phone_screen".equals(tool)) {
                    JSONObject page=read(s,epoch);
                    JSONArray rows=page.optJSONArray("nodes");
                    if (rows!=null && args.optBoolean("clickableOnly")) {
                        JSONArray kept=new JSONArray();
                        for(int i=0;i<rows.length();i++) {
                            JSONObject row=rows.getJSONObject(i);
                            if (row.optBoolean("click") || row.optBoolean("longClick") || row.optBoolean("edit")
                                    || row.optBoolean("search") || row.optBoolean("scroll") || row.optBoolean("shop")) kept.put(row);
                        }
                        page.put("nodes",kept);
                    }
                    return page;
                }
                String text=args.getString("text");
                if ("phone_query".equals(tool)) return query(s,epoch,text,args.optBoolean("submit",true));
                boolean click="phone_act".equals(tool);
                JSONObject found=findOnScreen(s,epoch,text,click);
                if (!click || found.getJSONObject("screen").has("manual")) return found;
                JSONArray hits=found.getJSONArray("matches");
                if(click && !args.optBoolean("allowPayment"))for(int i=0;i<hits.length();i++)
                    if(hits.getJSONObject(i).has("risk"))return blocked(found);
                if(hits.length()==0 && Scope.exit(text) && text.matches("关闭|关闭广告|[×✕✖Xx]|close")){
                    JSONArray hints=found.getJSONObject("screen").optJSONArray("ocrExitHints");
                    if(hints==null && "ocr".equals(found.optString("source"))){
                        hints=new JSONArray();
                        JSONArray words=found.getJSONObject("screen").optJSONArray("nodes");
                        if(words!=null)for(int k=0;k<words.length();k++){
                            JSONObject word=words.getJSONObject(k);
                            if(word.optBoolean("cornerExit"))hints.put(new JSONObject(word.toString()).put("revision",found.getString("revision")));
                        }
                    }
                    if(hints!=null && hints.length()==1){
                        JSONObject hint=hints.getJSONObject(0);
                        if(hint.optBoolean("click"))return perform(s,"phone_ocr_click",target(hint,hint.getInt("id")),epoch);
                    }
                    if(hints!=null && hints.length()>1)return found.put("error","ambiguous_exit");
                }
                if (hits.length()!=1) return found.put("error",hits.length()==0?"not_found":"ambiguous");
                return perform(s,"phone_click",target(found,hits.getJSONObject(0).getInt("id")).put("allowPayment",args.optBoolean("allowPayment")),epoch);
            } catch (NoControls empty) {
                return out.put("error","no_readable_controls").put("next","Do not tap blindly. If loading, refresh phone_screen once.");
            }
        }
        if("phone_scroll".equals(tool) && args.optInt("count",1)>1) return multiScroll(s,args,epoch);
        return performNode(s,tool,args,epoch,null);
    }

    private JSONObject multiScroll(BridgeSession s,JSONObject args,long epoch) throws Exception {
        int count=args.getInt("count"),id=args.getInt("id");
        if (!s.auto || count<2 || count>4) return new JSONObject().put("error","requires_automatic_scroll");
        if (s.anchors==null || id<0 || id>=s.anchors.size()) return new JSONObject().put("error","stale_target");
        String key=s.anchors.get(id);
        JSONObject result=new JSONObject();
        long until=SystemClock.elapsedRealtime()+4500;
        for(int i=0;i<count;i++) {
            String before=s.fingerprint;
            result=performNode(s,"phone_scroll",args,epoch,null);
            if (!QueryPlan.performed(result)) return result.put("completed",i);
            result.put("completed",i+1);
            JSONObject page=result.optJSONObject("screen");
            if (page==null || !"native".equals(page.optString("source")) || s.anchors==null
                    || Objects.equals(before,s.fingerprint) || !s.live() || epoch!=s.epoch
                    || SystemClock.elapsedRealtime()>=until || i+1==count) break;
            id=s.anchors.indexOf(key);
            if (id<0 || id!=s.anchors.lastIndexOf(key)) break;
            boolean canContinue=false;
            JSONArray rows=page.getJSONArray("nodes");
            for(int k=0;k<rows.length();k++) {
                JSONObject row=rows.getJSONObject(k);
                if(row.getInt("id")==id && row.optBoolean("scroll"))
                    canContinue=row.optBoolean(args.getBoolean("back")?"canScrollBackward":"canScrollForward");
            }
            if(!canContinue) break;
            args=target(page,id).put("back",args.getBoolean("back"));
        }
        return result;
    }

    private static JSONObject target(JSONObject page,int id) throws JSONException {
        return new JSONObject().put("revision",page.getString("revision")).put("id",id);
    }

    private JSONObject query(BridgeSession s,long epoch,String text,boolean submit) throws Exception {
        if (!BridgeRules.query(text)) throw new SecurityException();
        JSONObject page=read(s,epoch);
        if (page.has("manual")) return page;
        int field=QueryPlan.unique(page,"field");
        if (field<0) {
            int entry=QueryPlan.unique(page,"entry");
            if (entry<0 || field==-2) return page.put("error","search_unavailable");
            JSONObject opened=perform(s,"phone_click",target(page,entry),epoch);
            if (!QueryPlan.performed(opened)) return opened.put("submitted",false);
            // Keep each owner-confirmed tool call within a single approval window.
            if (!s.auto) return opened.put("submitted",false).put("next","Search entry opened. Use phone_query in the input view.");
            for (int i=0;i<4;i++) {
                if (!s.live() || s.epoch!=epoch) throw new SecurityException();
                page=read(s,epoch);
                if (page.has("manual")) return page;
                field=QueryPlan.unique(page,"field");
                if (field>=0 || field==-2) break;
                waitForUi(230);
            }
            if (field<0) return page.put("error","search_unavailable");
        }
        JSONObject filled=perform(s,"phone_search",target(page,field).put("text",text),epoch);
        if (!QueryPlan.performed(filled)) return filled.put("submitted",false);
        if (!s.live() || s.epoch!=epoch) throw new SecurityException();
        page=read(s,epoch);
        if (page.has("manual")) return page;
        BridgeScreen check=snapshot(s);
        try {
            if (!check.hasQuery(text)) return new JSONObject().put("error","query_not_verified").put("submitted",false)
                    .put("next","Stop. The search text was not confirmed. Do not click Search.");
        } finally { check.release(); }
        filled.put("screen",page).put("verified",true).put("submitted",false);
        if (!submit) return filled;
        int button=QueryPlan.unique(page,"button");
        if (button<0 || !s.auto) return filled.put("next","Text verified. Inspect the screen before choosing a search button.");
        JSONObject result=performNode(s,"phone_click",target(page,button),epoch,text);
        return result.put("submitted",QueryPlan.performed(result));
    }

    private static JSONObject blocked(JSONObject out) throws JSONException {
        return out.put("performed",false).put("error","payment_blocked").put("risk","payment")
                .put("next","Payment or order risk. Stop for explicit owner approval.");
    }
    private JSONObject performNode(BridgeSession s,String tool,JSONObject args,long epoch,String requiredQuery) throws Exception {
        JSONObject out=new JSONObject().put("app",s.target);
        boolean shop = "phone_shop".equals(tool) && s.shop;
        boolean input = "phone_input".equals(tool);
        boolean hold = "phone_long_click".equals(tool);
        boolean search = input || "phone_search".equals(tool);
        boolean goBack = "phone_back".equals(tool);
        boolean scroll = "phone_scroll".equals(tool);
        boolean gesture = "phone_tap".equals(tool);
        if (!s.clicks || (!hold && !scroll && !gesture && !shop && !search && !goBack && !"phone_click".equals(tool))
                || !args.getString("revision").equals(s.revision)
                || SystemClock.elapsedRealtime()-s.revisionAt>90000) return out.put("error","stale_or_disabled");
        s.revision = null;
        String expected = s.fingerprint;
        List<String> original = s.anchors;
        s.fingerprint = null;
        s.anchors = null;
        if (expected==null || original==null || !s.live() || epoch!=s.epoch) return out.put("error","stale");
        if (goBack) {
            BridgeScreen before = snapshot(s);
            try { if (before.checkout || !expected.equals(before.fingerprint())) return out.put("error","stale"); }
            finally { before.release(); }
            if (!approve(s,s.target+" · 返回上一页")) return out.put("error","declined");
            BridgeScreen check = snapshot(s);
            boolean ok;
            try {
                if (epoch!=s.epoch || !s.live() || check.checkout || !expected.equals(check.fingerprint())) return out.put("error","stale");
                ok=performGlobalAction(GLOBAL_ACTION_BACK);
            } finally { check.release(); }
            out.put("performed",ok);
            return ok ? observe(s,epoch,out) : out;
        }
        String text = search ? args.getString("text") : null;
        if (search && !(input ? BridgeRules.input(text) : BridgeRules.query(text))) throw new SecurityException();
        int requestedId = args.getInt("id");
        int x = gesture ? args.getInt("x") : 0, y = gesture ? args.getInt("y") : 0;
        boolean back = scroll && args.getBoolean("back");
        String flag=shop ? "shop" : input ? "edit" : search ? "search" : hold ? "longClick" : scroll ? "scroll" : "click";
        String action;
        BridgeScreen before = snapshot(s);
        try {
            if (requiredQuery!=null && !before.hasQuery(requiredQuery)) return out.put("error","query_not_verified");
            int id = before.resolve(original,requestedId,shop,expected);
            if (id<0) { android.util.Log.d("PhoneMCP","changed_before revision="+args.optString("revision")+" id="+requestedId); return out.put("error","stale_target"); }
            JSONObject row = before.rows.getJSONObject(id);
            if (row.has("risk") && !args.optBoolean("allowPayment")) return blocked(out);
            if (!row.optBoolean(flag)) return out.put("error","disabled_or_protected");
            if (!expected.equals(before.fingerprint())) android.util.Log.i("PhoneMCP","revision=target_verified");
            Rect box = new Rect();
            before.nodes.get(id).getBoundsInScreen(box);
            if(!search && !scroll)s.progress.target(row.optString("label"));
            if(gesture && !args.optBoolean("allowPayment") && before.paymentAt(x,y))return blocked(out);
            if (gesture && row.has("role") && !("com.taobao.taobao".equals(s.target) && "product".equals(row.optString("role"))))
                return out.put("error","use_phone_click_for_semantic_control");
            if (gesture && !box.contains(x,y)) throw new SecurityException();
            action = hold ? "长按「"+row.getString("label")+"」" : input ? "填写普通文本（"+text.length()+" 字符）" : search ? "填写搜索词「"+text+"」" : scroll ? (back ? "向前滚动" : "向后滚动")
                    : "点击「" + row.getString("label") + "」" + (gesture ? " ("+x+", "+y+")" : "");
        } finally { before.release(); }
        if (!approve(s,s.target+" · "+action)) return out.put("error","declined");
        boolean ok;
        long pulse=windowPulse;
        BridgeScreen after = snapshot(s);
        try {
            int id = after.resolve(original,requestedId,shop,expected);
            if (!s.live() || epoch!=s.epoch || id<0) return out.put("error","stale_target").put("dispatched",false);
            JSONObject currentRow=after.rows.getJSONObject(id);
            if (currentRow.has("risk") && !args.optBoolean("allowPayment")) return blocked(out);
            if (!currentRow.optBoolean(flag))
                throw new SecurityException();
            AccessibilityNodeInfo node = after.nodes.get(id);
            if (!node.refresh() || !node.isVisibleToUser() || !node.isEnabled()) return out.put("error","stale_target");
            if (!original.get(requestedId).equals(after.identity(id,node))) {
                android.util.Log.d("PhoneMCP","target=changed_on_refresh");
                return out.put("error","stale_target");
            }
            boolean isTaobaoProduct = "com.taobao.taobao".equals(s.target) && "product".equals(currentRow.optString("role"));
            String nodeText = node.getText()==null ? "" : node.getText().toString();
            String nodeDesc = node.getContentDescription()==null ? "" : node.getContentDescription().toString();
            boolean nodeSafe = isTaobaoProduct
                    ? ((nodeText.isEmpty() || BridgeRules.safeProductCard(nodeText))
                       && (nodeDesc.isEmpty() || BridgeRules.safeProductCard(nodeDesc)))
                    : (BridgeRules.safe(nodeText) && BridgeRules.safe(nodeDesc));
            if (!String.valueOf(node.getPackageName()).equals(s.target) || node.isPassword()
                    || (Build.VERSION.SDK_INT>=34 && node.isAccessibilityDataSensitive())
                    || (shop && !BridgeScreen.shopButton(node))
                    || (!shop && !search && !nodeSafe)
                    || node.isEditable()!=search || !s.live() || epoch!=s.epoch) throw new SecurityException();
            if (requiredQuery!=null && (!after.hasQuery(requiredQuery) || !s.live() || s.epoch!=epoch))
                return out.put("error","query_not_verified");
            if (gesture) {
                Rect current = new Rect();
                node.getBoundsInScreen(current);
                if (!args.optBoolean("allowPayment") && after.paymentAt(x,y))return blocked(out);
                if (!current.contains(x,y) || !after.clearPoint(id,x,y)) throw new SecurityException();
            }
            pulse=windowPulse;
            String trace=" revision="+args.optString("revision")+" id="+id+" box="+currentRow.optJSONArray("box");
            android.util.Log.d("PhoneMCP","dispatch before="+SystemClock.elapsedRealtime()+trace);
            if(!s.live() || epoch!=s.epoch) return out.put("error","stopped");
            if (hold) {
                Rect box=new Rect();
                node.getBoundsInScreen(box);
                int cx=box.centerX(), cy=box.centerY();
                DisplayMetrics m=getResources().getDisplayMetrics();
                if (!args.optBoolean("allowPayment") && after.paymentAt(cx,cy))return blocked(out);
                if (!after.clearPoint(id,cx,cy) || cx<0 || cx>=m.widthPixels || cy<0 || cy>=m.heightPixels)
                    throw new SecurityException();
                if (!s.live() || epoch!=s.epoch) throw new SecurityException();
                if (node.isLongClickable()) ok=node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
                else {
                    Path path=new Path(); path.moveTo(cx,cy);
                    ok=sendGesture(new GestureDescription.Builder()
                            .addStroke(new GestureDescription.StrokeDescription(path,0,650)).build(),650);
                }
            } else if (input) {
                ok=after.fillEdit(id,node,text);
                if (!ok || !s.live() || epoch!=s.epoch || !node.refresh() || node.isPassword()
                        || (Build.VERSION.SDK_INT>=34 && node.isAccessibilityDataSensitive()) || !text.contentEquals(Objects.toString(node.getText(),"")))
                    return out.put("performed",false).put("error","input_not_verified").put("next","Do not submit or retry automatically.");
            } else if (search) {
                ok = after.fillField(id,node,text);
            } else if (gesture) {
                ok = tap(s,x,y);
            } else if (scroll) {
                ok = node.performAction(back ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            } else {
                ok = BridgeScreen.click(node);
                if (!ok && !shop && isTaobaoProduct) {
                    Rect box=new Rect();
                    node.getBoundsInScreen(box);
                    int cx=box.centerX(), cy=box.centerY();
                    DisplayMetrics m=getResources().getDisplayMetrics();
                    if (!box.isEmpty() && cx>=0 && cx<m.widthPixels && cy>=0 && cy<m.heightPixels
                            && !after.paymentAt(cx,cy) && after.clearPoint(id,cx,cy)) {
                        ok = tap(s,cx,cy);
                    }
                }
            }
            android.util.Log.d("PhoneMCP","dispatch after="+SystemClock.elapsedRealtime()+trace+" returned="+ok);
            if (scroll) {
                out.put("canScrollForward",currentRow.optBoolean("canScrollForward"))
                        .put("canScrollBackward",currentRow.optBoolean("canScrollBackward"));
            }
        } finally { after.release(); }
        observe(s,epoch,out.put("performed",ok).put("dispatched",true));
        boolean changed=windowPulse!=pulse;
        android.util.Log.d("PhoneMCP","windowChanged="+changed+" revision="+args.optString("revision"));
        return out.put("windowChanged",changed).put("executionStatus",ok?"accepted":changed?"window_changed_unconfirmed":"unconfirmed");
    }
}
