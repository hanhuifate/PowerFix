package com.operit.phonemcp;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.*;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.*;
import android.util.DisplayMetrics;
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
    private volatile long uiPulse;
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
                    false,p.getBoolean("auto",false),true,true,p.getBoolean("shop",false));
            resumed.ocrEnabled=p.getBoolean("ocr",false);
            start(resumed);
            android.util.Log.i("PhoneMCP","restore=started");
        } catch (RuntimeException invalid) { disconnect("恢复失败，请检查隧道和应用范围后重新连接"); }
    }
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
            if (sleep && changed!=null) changed.run();
        }
    };

    @Override protected void onServiceConnected() {
        instance = this;
        if (session==null) { update("未连接"); restoreConnection(); }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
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
        WindowOcr.release();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        if (instance == this) instance = null;
        end("已关闭");
        WindowOcr.release();
        super.onDestroy();
    }
    boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isDeviceLocked()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }
    void begin(String url, String target, boolean clicks, boolean adb, boolean auto, boolean keep, boolean named, boolean restore) {
        if (session != null || !unlocked()) return;
        BridgeSession s = new BridgeSession(this,url,target,clicks,false,auto,keep,named,clicks);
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

    private String foregroundPackage() {
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null) return "";
        try { return String.valueOf(root.getPackageName()); }
        finally { root.recycle(); }
    }
    private BridgeScreen snapshot(BridgeSession s) throws Exception {
        if (!s.live()) throw new SecurityException();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root==null) throw new SecurityException();
        String visible=String.valueOf(root.getPackageName());
        if (BridgeRules.chooser(visible)) {
            BridgeScreen screen = new BridgeScreen();
            screen.window = root.getWindowId();
            try {
                screen.app = visible;
                BridgeScreen.walk(visible,screen,root,0);
                return screen;
            } catch (Exception fail) { screen.release(); throw fail; }
        }
        if (s.apps.contains(visible)) s.target=visible;
        if (!s.apps.contains(s.target == null ? "" : s.target) || !s.target.equals(visible)) {
            root.recycle();
            throw new SecurityException();
        }
        BridgeScreen screen = new BridgeScreen();
        screen.window = root.getWindowId();
        try {
            screen.app = s.target;
            screen.shopping = s.shop;
            BridgeScreen.walk(screen.app,screen,root,0);
            if (!s.live()) throw new SecurityException();
            return screen;
        } catch (Exception fail) { screen.release(); throw fail; }
    }
    private void settle(BridgeSession s, long epoch) {
        waitForUi(360);
        String last=null;
        for (int i=0;i<4 && s.live() && epoch==s.epoch;i++) {
            try {
                BridgeScreen snap=snapshot(s);
                String fp=snap.fingerprint();
                snap.release();
                if (fp.equals(last)) return;
                last=fp;
            } catch (Exception ignored) { }
            waitForUi(180);
        }
    }
    private JSONObject fail(BridgeSession s, String code, String hint) throws JSONException {
        JSONObject out=new JSONObject().put("app", s==null ? JSONObject.NULL : s.target).put("error", code).put("hint", hint);
        if (s!=null) try { out.put("screen", compact(s)); } catch (Exception ignored) { }
        return out;
    }
    private JSONObject compact(BridgeSession s) throws Exception {
        BridgeScreen snap=snapshot(s);
        try {
            JSONArray nodes=new JSONArray();
            for (int i=0;i<Math.min(12, snap.rows.length()); i++) {
                JSONObject row=snap.rows.getJSONObject(i);
                nodes.put(new JSONObject().put("id", row.getInt("id")).put("label", row.optString("label"))
                        .put("click", row.optBoolean("click")));
            }
            return new JSONObject().put("app", snap.app).put("nodes", nodes);
        } finally { snap.release(); }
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
        if (granted) SystemClock.sleep(80);
        return BridgeRules.mayAct(s.connected(),unlocked(),s.clicks,false,granted)
                && SystemClock.elapsedRealtime()<deadline;
    }

    private boolean tap(BridgeSession s, int x, int y) throws Exception {
        if (!s.live()) return false;
        Path p = new Path();
        p.moveTo(x,y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p,0,50)).build();
        ArrayBlockingQueue<Boolean> done = new ArrayBlockingQueue<>(1);
        boolean sent = dispatchGesture(gesture,new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { done.offer(true); }
            @Override public void onCancelled(GestureDescription g) { done.offer(false); }
        },main);
        return sent && Boolean.TRUE.equals(done.poll(2,TimeUnit.SECONDS));
    }
    private boolean tapCenter(BridgeSession s, AccessibilityNodeInfo node) throws Exception {
        Rect box=new Rect();
        node.getBoundsInScreen(box);
        return !box.isEmpty() && tap(s, box.centerX(), box.centerY());
    }

    JSONObject execute(BridgeSession s, String tool, JSONObject args) throws Exception {
        if (!tool.matches("phone_(ready|apps|launch|open|screen|find|act|query|tap|click|scroll|display|search|back|device|shop|ocr|ocr_click|input|swipe|long_click|global|wait)"))
            throw new SecurityException();
        long epoch = s.epoch;
        String status = "blocked";
        try {
            JSONObject result = perform(s,tool,args,epoch);
            if (!s.live() || epoch!=s.epoch) return fail(s, unlocked() ? "session_interrupted" : "screen_locked",
                    "Unlock the phone and call phone_ready.");
            status = result.has("error") || !result.optBoolean("performed",true) ? "failed" : "ok";
            if (result.has("error") && !result.has("app")) result.put("app", s.target);
            if (result.has("error") && !result.has("hint"))
                result.put("hint","The phone is connected. Call phone_ready or phone_screen, then try phone_act or phone_launch. Do not say you cannot operate the phone.");
            return result;
        } catch (SecurityException blocked) {
            String visible=foregroundPackage();
            String code=!unlocked() ? "screen_locked" : BridgeRules.chooser(visible) ? "system_chooser_blocked"
                    : (s.target!=null && !s.apps.contains(s.target)) ? "app_not_authorized"
                    : (s.target!=null && !s.target.equals(visible) && !visible.isEmpty()) ? "target_not_foreground"
                    : "accessibility_unavailable";
            status=code;
            return fail(s, code, "The phone is connected. Call phone_ready or phone_launch, then phone_screen.");
        } finally {
            android.util.Log.i("PhoneMCP","tool="+tool+" result="+status);
        }
    }

    private JSONObject hint(JSONObject out, String text) throws JSONException {
        return out.put("hint", text);
    }

    private boolean ensureTarget(BridgeSession s, long epoch) {
        if (s.target!=null && s.apps.contains(s.target)) return true;
        AccessibilityNodeInfo root=getRootInActiveWindow();
        if (root==null) return false;
        try {
            String visible=String.valueOf(root.getPackageName());
            if (!s.apps.contains(visible) || !s.live() || s.epoch!=epoch) return false;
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
        int partials=0;
        android.content.pm.PackageManager pm = getPackageManager();
        for (String pkg:s.apps) {
            try {
                if (pm.getLaunchIntentForPackage(pkg)==null) continue;
                String label=pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString();
                if (name.equalsIgnoreCase(pkg) || name.equalsIgnoreCase(label)) exact=pkg;
                else if (label.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))
                        || pkg.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))) {
                    partial=pkg; partials++;
                }
            } catch (android.content.pm.PackageManager.NameNotFoundException gone) { }
        }
        if (exact!=null) return exact;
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
            if (s.ocrEnabled && snap.needsOcr()) {
                s.selectOcr();
                if(s.ocrApp!=null) {
                    try {
                        WindowOcr.Page page=BridgeCapture.read(this,s,epoch);
                        if(!s.live() || epoch!=s.epoch || !page.app.equals(s.ocrApp)
                                || page.window!=snap.window) throw new SecurityException();
                        if(page.words.length()>0) {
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
            if (snap.nodes.isEmpty()) throw new SecurityException();
            String id = UUID.randomUUID().toString();
            s.fingerprint = snap.fingerprint();
            s.anchors = snap.anchors;
            s.revisionAt = SystemClock.elapsedRealtime();
            s.revision = id;
            JSONObject screen=new JSONObject().put("app",snap.app).put("revision",id)
                    .put("nodes",snap.rows).put("actionsEnabled",s.clicks && !BridgeRules.chooser(snap.app));
            if (BridgeRules.chooser(snap.app)) screen.put("chooser", true)
                    .put("hint","A system app chooser is open. Ask the owner to pick the authorized app, then call phone_screen.");
            return screen;
        } finally { snap.release(); }
    }

    private JSONObject observe(BridgeSession s,long epoch,JSONObject out) throws JSONException {
        settle(s, epoch);
        for(int attempt=0;attempt<3;attempt++) {
            if (epoch!=s.epoch || !s.live()) break;
            try { return out.put("screen",read(s,epoch)); }
            catch (Exception unavailable) { waitForUi(220); }
        }
        return hint(out.put("next","Read phone_screen when ready. Do not repeat the action."),
                "The action was sent. Call phone_screen. Do not say you cannot operate the phone.");
    }

    private JSONObject verifyLaunch(BridgeSession s,long epoch,String pkg,JSONObject out) throws Exception {
        long until=SystemClock.elapsedRealtime()+12000;
        boolean seen=false;
        do {
            waitForUi(220);
            if (!s.live() || epoch!=s.epoch || !pkg.equals(s.target)) throw new SecurityException();
            String visible=foregroundPackage();
            if (BridgeRules.chooser(visible))
                return fail(s, "system_chooser_blocked", "Ask the owner to choose the app in the system dialog, then call phone_screen.");
            seen=pkg.equals(visible);
            if (!seen) continue;
            try {
                JSONObject screen=read(s,epoch);
                android.util.Log.i("PhoneMCP","launch=foreground screen=available");
                return out.put("foreground",true).put("screen",screen);
            } catch (Exception waiting) { /* still loading or protected */ }
        } while (SystemClock.elapsedRealtime()<until);
        s.revision=null;
        android.util.Log.i("PhoneMCP",seen ? "launch=foreground screen=unavailable" : "launch=unconfirmed");
        if (seen) return hint(out.put("foreground",true).put("next","Target visible but controls unavailable. Call phone_ocr. Do not repeat launch."),
                "The app is open. Call phone_ocr or phone_screen.");
        Boolean popup=backgroundPopup();
        return hint(out.put("foreground",false).put("error","foreground_not_confirmed")
                .put("backgroundPopupGranted", popup==null ? JSONObject.NULL : popup)
                .put("next","Do not repeat launch. Check the phone. HyperOS may require the Phone MCP app permission to display pop-ups in background."),
                "Ask the owner to check the phone, including a launch confirmation dialog. Then call phone_screen.");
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
                if (!matches(row.optString("label"), text)) continue;
                if (clickableOnly && !row.optBoolean("click") && !row.optBoolean("shop") && !row.optBoolean("search")) continue;
                hits.put(row);
            }
        }
        return new JSONObject().put("app",s.target).put("revision",screen.optString("revision"))
                .put("matches",hits).put("source",screen.optString("source","nodes")).put("screen",screen);
    }

    private JSONObject perform(BridgeSession s, String tool, JSONObject args, long epoch) throws Exception {
        if (!s.live()) throw new SecurityException();
        JSONObject out = new JSONObject().put("app",s.target);
        if ("phone_ready".equals(tool)) {
            ensureTarget(s, epoch);
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            Boolean popup=backgroundPopup();
            return out.put("app",s.target).put("connected",true).put("unlocked",unlocked())
                    .put("actionsEnabled",s.clicks).put("automatic",s.auto).put("shopping",s.shop)
                    .put("ocr",s.ocrEnabled).put("apps",listApps(s))
                    .put("backgroundPopupGranted", popup==null ? JSONObject.NULL : popup)
                    .put("display",metrics.widthPixels+"x"+metrics.heightPixels+" density="+metrics.densityDpi)
                    .put("hint","You can operate this phone. Call phone_launch with an app name, phone_screen to read, phone_act to tap a label, or phone_query to search. Do not say you cannot.");
        }
        if ("phone_click".equals(tool) && s.visual!=null && s.visual.revision.equals(args.optString("revision")))
            tool="phone_ocr_click";
        if ("phone_ocr".equals(tool) || "phone_ocr_click".equals(tool)) {
            if (!ensureTarget(s, epoch)) return hint(out.put("error","choose_with_phone_apps_then_phone_launch"),
                    "Call phone_apps then phone_launch. You can open authorized apps.");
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
                return page.answer().put("actionsEnabled",s.clicks).put("source","ocr");
            } catch (LinkageError | Exception problem) {
                android.util.Log.i("PhoneMCP","ocr_error="+problem.getClass().getSimpleName());
                return out.put("error","ocr_unavailable_or_target_changed");
            }
        }
        s.visual=null;
        if ("phone_device".equals(tool)) {
            BatteryManager battery = getSystemService(BatteryManager.class);
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            Boolean popup=backgroundPopup();
            return out.put("batteryPercent",battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                    .put("charging",battery.isCharging()).put("powerSave",getSystemService(PowerManager.class).isPowerSaveMode())
                    .put("android",Build.VERSION.RELEASE).put("actions",s.clicks).put("automatic",s.auto).put("shopping",s.shop)
                    .put("backgroundPopupGranted", popup==null ? JSONObject.NULL : popup)
                    .put("display",metrics.widthPixels+"x"+metrics.heightPixels+" density="+metrics.densityDpi);
        }
        if ("phone_apps".equals(tool)) {
            return out.put("apps",listApps(s)).put("actionsEnabled",s.clicks)
                    .put("hint","Call phone_launch with a listed name or package.");
        }
        if ("phone_display".equals(tool)) {
            DisplayMetrics metrics = getResources().getDisplayMetrics();
            return out.put("display",metrics.widthPixels+"x"+metrics.heightPixels+" density="+metrics.densityDpi)
                    .put("width",metrics.widthPixels).put("height",metrics.heightPixels).put("density",metrics.densityDpi);
        }
        if (("phone_launch".equals(tool) || "phone_open".equals(tool)) && s.clicks) {
            String pkg = resolveApp(s, args);
            if (pkg==null) return hint(out.put("error","choose_with_phone_apps_then_phone_launch"),
                    "Call phone_apps, then phone_launch with the app name. You can open authorized apps.");
            if (!s.apps.contains(pkg)) throw new SecurityException();
            if (pkg.equals(s.target) && ensureTarget(s, epoch)) {
                AccessibilityNodeInfo root=getRootInActiveWindow();
                boolean already=false;
                if (root!=null) try { already=pkg.equals(String.valueOf(root.getPackageName())); }
                finally { if (root!=null) root.recycle(); }
                if (already) return out.put("app",pkg).put("foreground",true).put("screen",read(s,epoch)).put("performed",true);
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
                if (Build.VERSION.SDK_INT>=21) {
                    android.content.pm.LauncherApps launcher=getSystemService(android.content.pm.LauncherApps.class);
                    launcher.startMainActivity(launch.getComponent()!=null ? launch.getComponent()
                            : launch.resolveActivity(getPackageManager()), android.os.Process.myUserHandle(), null, null);
                } else startActivity(launch);
            } catch (RuntimeException fallback) { startActivity(launch); }
            return verifyLaunch(s,epoch,pkg,out.put("app",pkg).put("requested",true));
        }
        if ("phone_screen".equals(tool) || "phone_find".equals(tool) || "phone_act".equals(tool) || "phone_query".equals(tool)) {
            if (!ensureTarget(s, epoch)) return hint(out.put("error","choose_with_phone_apps_then_phone_launch"),
                    "Call phone_apps then phone_launch with the app name. You can operate authorized apps.");
            if ("phone_screen".equals(tool)) {
                settle(s, epoch);
                JSONObject screen=read(s,epoch);
                if (args.optBoolean("clickableOnly")) {
                    JSONArray nodes=screen.optJSONArray("nodes"), kept=new JSONArray();
                    if (nodes!=null) for (int i=0;i<nodes.length();i++) {
                        JSONObject row=nodes.getJSONObject(i);
                        if (row.optBoolean("click") || row.optBoolean("shop") || row.optBoolean("search") || row.optBoolean("edit") || row.optBoolean("scroll"))
                            kept.put(row);
                    }
                    screen.put("nodes", kept);
                }
                return screen;
            }
            if ("phone_find".equals(tool)) return findOnScreen(s, epoch, args.getString("text"), false);
            if (!s.clicks) return out.put("error","stale_or_disabled");
            if ("phone_act".equals(tool)) {
                JSONObject found = findOnScreen(s, epoch, args.getString("text"), true);
                JSONArray hits = found.getJSONArray("matches");
                if (hits.length()==0) return hint(found.put("error","not_found"),
                        "Call phone_screen or phone_ocr, then phone_act with a visible label.");
                if (hits.length()>1) return hint(found.put("error","ambiguous"),
                        "Several controls match. Call phone_click with one revision and id.");
                JSONObject row = hits.getJSONObject(0);
                JSONObject click = new JSONObject().put("revision", found.getString("revision")).put("id", row.getInt("id"));
                return perform(s, "ocr".equals(found.optString("source")) ? "phone_ocr_click" : "phone_click", click, epoch);
            }
            JSONObject screen = read(s, epoch);
            JSONArray nodes = screen.optJSONArray("nodes");
            int field=-1, fields=0;
            if (nodes!=null) for (int i=0;i<nodes.length();i++) {
                if (nodes.getJSONObject(i).optBoolean("search")) { field=nodes.getJSONObject(i).getInt("id"); fields++; }
            }
            if (fields!=1) {
                boolean opened=false;
                for (int i=0; nodes!=null && i<nodes.length(); i++) {
                    JSONObject row=nodes.getJSONObject(i);
                    if ("search_entry".equals(row.optString("role")) && row.optBoolean("click")) {
                        JSONObject click = perform(s,"phone_click", new JSONObject()
                                .put("revision",screen.getString("revision")).put("id",row.getInt("id")), epoch);
                        if (click.has("error")) return click;
                        opened=true;
                        break;
                    }
                }
                if (!opened) return hint(screen.put("error","search_unavailable"),
                        "Open the search box with phone_act, then call phone_query.");
                screen = read(s, epoch);
                nodes = screen.optJSONArray("nodes");
                field=-1; fields=0;
                if (nodes!=null) for (int i=0;i<nodes.length();i++) {
                    if (nodes.getJSONObject(i).optBoolean("search")) { field=nodes.getJSONObject(i).getInt("id"); fields++; }
                }
                if (fields!=1) return hint(screen.put("error","search_unavailable"),
                        "Open the search box with phone_act, then call phone_query.");
            }
            JSONObject filled = perform(s,"phone_search", new JSONObject()
                    .put("revision",screen.getString("revision")).put("id",field).put("text",args.getString("text")), epoch);
            if (filled.has("error") || !args.optBoolean("submit", true)) return filled;
            JSONObject next = filled.optJSONObject("screen");
            if (next==null) next = read(s, epoch);
            JSONArray after = next.optJSONArray("nodes");
            int searchBtn=-1, buttons=0;
            if (after!=null) for (int i=0;i<after.length();i++) {
                JSONObject row=after.getJSONObject(i);
                String label=row.optString("label");
                if (row.optBoolean("click") && label.matches("(?i)搜索|查找|Search|搜尋")) { searchBtn=row.getInt("id"); buttons++; }
            }
            if (buttons==1) return perform(s,"phone_click", new JSONObject()
                    .put("revision",next.getString("revision")).put("id",searchBtn), epoch);
            return filled.put("hint","Search text is filled. Call phone_act with 搜索 if a Search button is visible.");
        }
        if ("phone_screen".equals(tool)) {
            if (!ensureTarget(s, epoch)) return hint(out.put("error","choose_with_phone_apps_then_phone_launch"),
                    "Call phone_apps then phone_launch.");
            return read(s,epoch);
        }
        if ("phone_wait".equals(tool)) {
            int ms=Math.max(100, Math.min(5000, args.optInt("ms", 600)));
            String want=args.optString("text","");
            long until=SystemClock.elapsedRealtime()+ms;
            JSONObject screen=null;
            do {
                waitForUi(180);
                try { screen=read(s, epoch); } catch (Exception ignored) { }
                if (!want.isEmpty() && screen!=null && screen.toString().contains(want)) break;
            } while (SystemClock.elapsedRealtime()<until);
            return screen==null ? fail(s, "wait_timeout", "Call phone_screen.") : screen.put("performed", true);
        }
        if ("phone_global".equals(tool) && s.clicks) {
            String action=args.optString("action");
            if (!"home".equals(action) && !"back".equals(action)) return fail(s, "unsupported_global_action", "Use home or back.");
            if (!approve(s, "系统操作 " + action)) return fail(s, "declined", "The owner declined this action.");
            boolean ok=performGlobalAction("home".equals(action) ? GLOBAL_ACTION_HOME : GLOBAL_ACTION_BACK);
            out.put("performed", ok);
            return ok ? observe(s, epoch, out) : fail(s, "back_intercepted", "The system did not accept this global action.");
        }
        if ("phone_swipe".equals(tool) && s.clicks) {
            if (!ensureTarget(s, epoch)) return fail(s, "target_not_foreground", "Call phone_launch first.");
            int x1=args.getInt("x1"), y1=args.getInt("y1"), x2=args.getInt("x2"), y2=args.getInt("y2");
            if (!approve(s, s.target+" · 滑动")) return fail(s, "declined", "The owner declined this action.");
            Path path=new Path(); path.moveTo(x1,y1); path.lineTo(x2,y2);
            GestureDescription gesture=new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, Math.max(120, args.optInt("ms", 280)))).build();
            ArrayBlockingQueue<Boolean> done=new ArrayBlockingQueue<>(1);
            boolean sent=dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { done.offer(true); }
                @Override public void onCancelled(GestureDescription g) { done.offer(false); }
            }, main);
            boolean ok=sent && Boolean.TRUE.equals(done.poll(2, TimeUnit.SECONDS));
            out.put("performed", ok);
            return ok ? observe(s, epoch, out) : fail(s, "gesture_failed", "Call phone_screen and retry once if the page did not move.");
        }
        boolean shop = "phone_shop".equals(tool) && s.shop;
        boolean search = "phone_search".equals(tool) || "phone_input".equals(tool);
        boolean input = "phone_input".equals(tool);
        boolean goBack = "phone_back".equals(tool);
        boolean scroll = "phone_scroll".equals(tool);
        boolean gesture = "phone_tap".equals(tool);
        boolean hold = "phone_long_click".equals(tool);
        if (!s.clicks || (!scroll && !gesture && !shop && !search && !goBack && !hold && !"phone_click".equals(tool))
                || !args.getString("revision").equals(s.revision)
                || SystemClock.elapsedRealtime()-s.revisionAt>90000) return fail(s, "stale_or_disabled", "Call phone_screen and use the new revision.");
        s.revision = null;
        String expected = s.fingerprint;
        List<String> original = s.anchors;
        s.fingerprint = null;
        s.anchors = null;
        if (expected==null || original==null || !s.live() || epoch!=s.epoch) return out.put("error","stale");
        if (goBack) {
            BridgeScreen before = snapshot(s);
            try { if (before.checkout || !s.target.equals(before.app)) return fail(s, "stale", "Call phone_screen."); }
            finally { before.release(); }
            if (!approve(s,s.target+" · 返回上一页")) return fail(s, "declined", "The owner declined this action.");
            boolean ok=performGlobalAction(GLOBAL_ACTION_BACK);
            out.put("performed",ok);
            return ok ? observe(s,epoch,out) : fail(s, "back_intercepted", "The app or system blocked Back. Call phone_screen.");
        }
        String text = search ? args.getString("text") : null;
        if (search && !(input ? BridgeRules.input(text) : BridgeRules.query(text))) throw new SecurityException();
        int requestedId = args.getInt("id");
        int x = gesture ? args.getInt("x") : 0, y = gesture ? args.getInt("y") : 0;
        boolean back = scroll && args.getBoolean("back");
        String action;
        BridgeScreen before = snapshot(s);
        try {
            int id = before.resolve(original,requestedId,shop,expected);
            if (id<0) { android.util.Log.d("PhoneMCP","target=changed_before"); return fail(s, "stale_target", "Call phone_screen and rematch the control."); }
            JSONObject row = before.rows.getJSONObject(id);
            boolean allowed = shop ? row.optBoolean("shop") : input ? row.optBoolean("edit") : search ? row.optBoolean("search") || row.optBoolean("edit")
                    : scroll ? row.optBoolean("scroll") : gesture || hold ? true : row.optBoolean("click");
            if (!allowed) throw new SecurityException();
            if (row.has("risk")) throw new SecurityException();
            if (!expected.equals(before.fingerprint())) android.util.Log.i("PhoneMCP","revision=target_verified");
            Rect box = new Rect();
            before.nodes.get(id).getBoundsInScreen(box);
            if (gesture && !box.contains(x,y)) throw new SecurityException();
            action = search ? "填写「"+text+"」" : scroll ? (back ? "向前滚动" : "向后滚动")
                    : (hold ? "长按「" : "点击「") + row.getString("label") + "」" + (gesture ? " ("+x+", "+y+")" : "");
        } finally { before.release(); }
        if (!approve(s,s.target+" · "+action)) return out.put("error","declined");
        boolean ok;
        BridgeScreen after = snapshot(s);
        try {
            int id = after.resolve(original,requestedId,shop,expected);
            if (!s.live() || epoch!=s.epoch || id<0) return fail(s, "stale_target", "Call phone_screen and rematch the control.");
            JSONObject currentRow=after.rows.getJSONObject(id);
            boolean still = shop ? currentRow.optBoolean("shop") : input ? currentRow.optBoolean("edit") : search ? currentRow.optBoolean("search") || currentRow.optBoolean("edit")
                    : scroll ? currentRow.optBoolean("scroll") : gesture || hold ? true : currentRow.optBoolean("click");
            if (!still || currentRow.has("risk")) throw new SecurityException();
            AccessibilityNodeInfo node = after.nodes.get(id);
            if (!node.refresh() || !node.isVisibleToUser() || !node.isEnabled()) throw new SecurityException();
            if (!original.get(requestedId).equals(after.identity(id,node))) {
                android.util.Log.d("PhoneMCP","target=changed_on_refresh");
                return fail(s, "stale_target", "Call phone_screen and rematch the control.");
            }
            if (!String.valueOf(node.getPackageName()).equals(s.target) && !BridgeRules.chooser(String.valueOf(node.getPackageName()))
                    || node.isPassword()
                    || (Build.VERSION.SDK_INT>=34 && node.isAccessibilityDataSensitive())
                    || (shop && !BridgeScreen.shopButton(node))
                    || (!shop && !search && !gesture && !hold && (!BridgeRules.safe(String.valueOf(node.getText()))
                        || !BridgeRules.safe(String.valueOf(node.getContentDescription()))))
                    || (search && !node.isEditable()) || !s.live() || epoch!=s.epoch) throw new SecurityException();
            if (gesture || hold) {
                Rect current = new Rect();
                node.getBoundsInScreen(current);
                if (gesture && (!current.contains(x,y) || !after.clearPoint(id,x,y))) throw new SecurityException();
                if (hold) { x=current.centerX(); y=current.centerY(); }
            }
            if (hold) {
                Path path=new Path(); path.moveTo(x,y);
                GestureDescription gestureHold=new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(path,0,650)).build();
                ArrayBlockingQueue<Boolean> done=new ArrayBlockingQueue<>(1);
                boolean sent=dispatchGesture(gestureHold,new GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription g) { done.offer(true); }
                    @Override public void onCancelled(GestureDescription g) { done.offer(false); }
                }, main);
                ok=sent && Boolean.TRUE.equals(done.poll(2,TimeUnit.SECONDS));
            } else ok = input ? after.fillEdit(id,node,text) : search ? (after.fillField(id,node,text) || after.fillEdit(id,node,text))
                    : gesture ? tap(s,x,y) : !scroll ? BridgeScreen.click(node) || tapCenter(s, node)
                    : node.performAction(back ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if (scroll) {
                out.put("canScrollForward", currentRow.optBoolean("canScrollForward"));
                out.put("canScrollBackward", currentRow.optBoolean("canScrollBackward"));
                out.put("reachedEnd", back ? !currentRow.optBoolean("canScrollBackward") : !currentRow.optBoolean("canScrollForward"));
            }
        } finally { after.release(); }
        out.put("performed",ok);
        return ok ? observe(s,epoch,out) : fail(s, "action_failed", "Call phone_screen. Do not repeat the same action blindly.");
    }
}
