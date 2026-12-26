package com.operit.phonemcp;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.*;
import android.graphics.Path;
import android.util.DisplayMetrics;
import android.graphics.Rect;
import android.os.*;
import android.view.WindowManager;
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
    private AlertDialog question;
    private boolean registered;
    private final Object uiLock = new Object();
    private long uiPulse;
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
            if (sleep && question != null) question.dismiss();
            s.screenChanged(sleep);
            if (changed!=null) changed.run();
        }
    };

    @Override protected void onServiceConnected() {
        instance = this;
        if (session==null) { update("未连接"); restoreConnection(); }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (session==null) return;
        int type = event.getEventType();
        if (type==AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || type==AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                || type==AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            synchronized (uiLock) { uiPulse++; uiLock.notifyAll(); }
        }
    }
    @Override public void onInterrupt() { disconnect("已中断"); }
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
        if (question != null) question.dismiss();
        question = null;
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
        if (s.auto) return BridgeRules.mayAct(s.connected(),unlocked(),s.clicks,s.auto,false);
        ArrayBlockingQueue<Boolean> decision = new ArrayBlockingQueue<>(1);
        long deadline = SystemClock.elapsedRealtime()+18_000;
        main.post(() -> {
            if (!s.live() || SystemClock.elapsedRealtime()>=deadline) { decision.offer(false); return; }
            AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("手机 MCP · 确认一次操作")
                    .setMessage(action)
                    .setNegativeButton("拒绝", null)
                    .setPositiveButton("允许这一次", (dlg,i) -> decision.offer(true)).create();
            d.getWindow().setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
            d.setOnDismissListener(x -> { decision.offer(false); if (question == d) question = null; });
            question = d;
            try {
                d.show();
                d.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
                main.postDelayed(() -> { if (question == d) d.dismiss(); }, 18000);
            } catch (RuntimeException failure) { decision.offer(false); question = null; }
        });
        boolean granted = Boolean.TRUE.equals(decision.poll(18,TimeUnit.SECONDS));
        if (granted) SystemClock.sleep(250); // worker only, allow the confirmation overlay to close
        return BridgeRules.mayAct(s.connected(),unlocked(),s.clicks,false,granted)
                && SystemClock.elapsedRealtime()<deadline;
    }

    private boolean tap(BridgeSession s, int x, int y) throws Exception {
        if (!s.live()) return false;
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

    JSONObject execute(BridgeSession s, String tool, JSONObject args) throws Exception {
        if (!BridgeHealth.knownTool(tool)) throw new SecurityException();
        long epoch = s.epoch;
        String status = "blocked";
        String detail = "blocked";
        try {
            if (s.named && s.keep && s.connected() && !unlocked()) {
                JSONObject reply = lockedReply(tool);
                if (!s.connected() || epoch!=s.epoch) throw new SecurityException();
                status = detail = reply.has("error") ? "locked" : "locked_status";
                return reply;
            }
            JSONObject result = perform(s,tool,args,epoch);
            if (!s.live() || epoch!=s.epoch) throw new SecurityException();
            status = result.has("error") || !result.optBoolean("performed",true) ? "failed" : "ok";
            detail=result.has("manual") || (result.optJSONObject("screen")!=null && result.optJSONObject("screen").has("manual"))
                    ? "manual" : result.optString("error",status);
            if ("stale_target".equals(result.optString("error"))) status = "stale_target";
            if ("stale_or_disabled".equals(result.optString("error"))) status = "stale_or_disabled";
            return result;
        } finally {
            s.health.result(tool,detail);
            s.refreshStatus();
            android.util.Log.i("PhoneMCP","tool="+tool+" result="+status);
        }
    }

    private boolean ensureTarget(BridgeSession s, long epoch) {
        if (!s.live() || s.epoch!=epoch) return false;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null) return false;
        try {
            String visible=String.valueOf(root.getPackageName());
            if (!s.apps.contains(visible) || !s.live() || s.epoch!=epoch) return false;
            if (!visible.equals(s.target)) { s.revision=null; s.anchors=null; s.fingerprint=null; }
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
                if (clickableOnly && (!row.optBoolean("click") || row.optBoolean("shop") || row.optBoolean("search"))) continue;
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
            boolean fallback=s.ocrEnabled && snap.needsOcr();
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
                        if(page.words.length()>0 && (actionable || snap.nodes.isEmpty())) {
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
                    .put("nodes",snap.rows).put("actionsEnabled",s.clicks).put("source","native")
                    .put("ocrFallback",!fallback?"not_needed":s.ocrApp==null?"not_allowed":"no_safe_target");
        } finally { snap.release(); }
    }

    // A single action can include its next observation. Never replay the action if the UI is late.
    private JSONObject observe(BridgeSession s,long epoch,JSONObject out) throws JSONException {
        for(int attempt=0;attempt<3;attempt++) {
            waitForUi(attempt==0 ? 420 : 280);
            if (epoch!=s.epoch || !s.live()) break;
            try { return out.put("screen",read(s,epoch)); }
            catch (Exception unavailable) { /* wait for launch or transition */ }
        }
        return out.put("next","Read phone_screen when ready. Do not repeat the action.");
    }

    // A vendor permission gate may silently abort startActivity(). Confirm the actual
    // active package without reading labels from any other window or sending a second launch.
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
                if (BridgeRules.chooser(current)) return out.put("foreground",false).put("error","system_chooser_blocked")
                        .put("next","Ask the owner to check the system dialog. Do not repeat launch.");
                seen=pkg.equals(current);
            }
            finally { root.recycle(); }
            if (!seen) continue;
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
                            || !BridgeRules.safe(row.optString("label")))) return -1;
                }
            }
            return window;
        } finally { screen.release(); }
    }

    private JSONObject navigation(BridgeSession s,String tool,JSONObject args,long epoch) throws Exception {
        JSONObject result=new JSONObject();
        if (s.target==null && !ensureTarget(s,epoch)) return result.put("error","target_not_foreground");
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
        return "home".equals(action) ? result : observe(s,epoch,result);
    }

    private JSONObject waitScreen(BridgeSession s,JSONObject args,long epoch) throws Exception {
        long end=SystemClock.elapsedRealtime()+Math.max(100,Math.min(5000,args.optInt("ms",600)));
        String want=args.optString("text","").trim();
        String last=null;
        do {
            if (!s.live() || epoch!=s.epoch) throw new SecurityException();
            BridgeScreen page=snapshot(s);
            boolean found=false;
            try {
                String fp=page.fingerprint();
                found=page.checkout || (want.isEmpty() && fp.equals(last));
                if (!want.isEmpty()) for(int i=0;i<page.rows.length();i++)
                    if(matches(page.rows.getJSONObject(i).optString("label"),want)) { found=true; break; }
                last=fp;
            } finally { page.release(); }
            if (found) {
                JSONObject screen=read(s,epoch);
                if (want.isEmpty() || screen.has("manual")) return screen;
                JSONArray rows=screen.optJSONArray("nodes");
                if (rows!=null) for(int i=0;i<rows.length();i++)
                    if (matches(rows.getJSONObject(i).optString("label"),want)) return screen.put("matched",true);
            }
            long left=end-SystemClock.elapsedRealtime();
            if (left>0) waitForUi(Math.min(180,left));
        } while(SystemClock.elapsedRealtime()<end);
        return new JSONObject().put("error","wait_timeout").put("next","Check phone_screen before any new action.");
    }

    private JSONObject perform(BridgeSession s, String tool, JSONObject args, long epoch) throws Exception {
        if (!s.live() || epoch!=s.epoch) throw new SecurityException();
        JSONObject out = new JSONObject().put("app",s.target);
        if (!s.clicks && !tool.matches("phone_(ready|screen|find|device|apps|display|wait)"))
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
        if ("phone_click".equals(tool) && s.visual!=null && s.visual.revision.equals(args.optString("revision")))
            tool="phone_ocr_click";
        if ("phone_ocr".equals(tool) || "phone_ocr_click".equals(tool)) {
            if (!ensureTarget(s,epoch)) return out.put("error","choose_with_phone_apps_then_phone_launch");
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
                    if(!previous.words.getJSONObject(id).getBoolean("click")) throw new SecurityException();
                    if(!approve(s,s.target+" · OCR 点击「"+previous.words.getJSONObject(id).getString("label")+"」"))
                        return out.put("error","declined");
                    if(epoch!=s.epoch || !s.live()) throw new SecurityException();
                    WindowOcr.Page now=BridgeCapture.read(this,s,epoch);
                    Rect box=WindowOcr.match(previous,id,now);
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
            s.target = pkg;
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
            if (!ensureTarget(s,epoch)) return out.put("error","choose_with_phone_apps_then_phone_launch");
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
                if (hits.length()!=1) return found.put("error",hits.length()==0?"not_found":"ambiguous");
                return perform(s,"phone_click",target(found,hits.getJSONObject(0).getInt("id")),epoch);
            } catch (NoControls empty) {
                return out.put("error","no_readable_controls").put("next","Do not tap blindly. If loading, refresh phone_screen once.");
            }
        }
        return performNode(s,tool,args,epoch,null);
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
            if (id<0) { android.util.Log.d("PhoneMCP","target=changed_before"); return out.put("error","stale_target"); }
            JSONObject row = before.rows.getJSONObject(id);
            if (!row.optBoolean(flag) || (row.has("risk") && !shop)) throw new SecurityException();
            if (!expected.equals(before.fingerprint())) android.util.Log.i("PhoneMCP","revision=target_verified");
            Rect box = new Rect();
            before.nodes.get(id).getBoundsInScreen(box);
            if (gesture && row.has("role")) return out.put("error","use_phone_click_for_semantic_control");
            if (gesture && !box.contains(x,y)) throw new SecurityException();
            action = hold ? "长按「"+row.getString("label")+"」" : input ? "填写普通文本（"+text.length()+" 字符）" : search ? "填写搜索词「"+text+"」" : scroll ? (back ? "向前滚动" : "向后滚动")
                    : "点击「" + row.getString("label") + "」" + (gesture ? " ("+x+", "+y+")" : "");
        } finally { before.release(); }
        if (!approve(s,s.target+" · "+action)) return out.put("error","declined");
        boolean ok;
        BridgeScreen after = snapshot(s);
        try {
            int id = after.resolve(original,requestedId,shop,expected);
            if (!s.live() || epoch!=s.epoch || id<0) return out.put("error","stale_target");
            JSONObject currentRow=after.rows.getJSONObject(id);
            if (!currentRow.optBoolean(flag) || (currentRow.has("risk") && !shop))
                throw new SecurityException();
            AccessibilityNodeInfo node = after.nodes.get(id);
            if (!node.refresh() || !node.isVisibleToUser() || !node.isEnabled()) throw new SecurityException();
            if (!original.get(requestedId).equals(after.identity(id,node))) {
                android.util.Log.d("PhoneMCP","target=changed_on_refresh");
                return out.put("error","stale_target");
            }
            if (!String.valueOf(node.getPackageName()).equals(s.target) || node.isPassword()
                    || (Build.VERSION.SDK_INT>=34 && node.isAccessibilityDataSensitive())
                    || (shop && !BridgeScreen.shopButton(node))
                    || (!shop && !search && (!BridgeRules.safe(String.valueOf(node.getText()))
                        || !BridgeRules.safe(String.valueOf(node.getContentDescription()))))
                    || node.isEditable()!=search || !s.live() || epoch!=s.epoch) throw new SecurityException();
            if (requiredQuery!=null && (!after.hasQuery(requiredQuery) || !s.live() || s.epoch!=epoch))
                return out.put("error","query_not_verified");
            if (gesture) {
                Rect current = new Rect();
                node.getBoundsInScreen(current);
                if (!current.contains(x,y) || !after.clearPoint(id,x,y)) throw new SecurityException();
            }
            if (hold) {
                Rect box=new Rect();
                node.getBoundsInScreen(box);
                int cx=box.centerX(), cy=box.centerY();
                DisplayMetrics m=getResources().getDisplayMetrics();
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
            } else ok = search ? after.fillField(id,node,text) : gesture ? tap(s,x,y) : !scroll ? BridgeScreen.click(node)
                    : node.performAction(back ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if (scroll) {
                out.put("canScrollForward",currentRow.optBoolean("canScrollForward"))
                        .put("canScrollBackward",currentRow.optBoolean("canScrollBackward"));
            }
        } finally { after.release(); }
        out.put("performed",ok);
        return ok ? observe(s,epoch,out) : out;
    }
}
