package com.operit.powerfix;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.*;
import android.graphics.Path;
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
            android.util.Log.i("PowerFixMCP","restore=started");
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
            if (sleep && changed!=null) changed.run();
        }
    };

    @Override protected void onServiceConnected() {
        instance = this;
        if (session==null) { update("未连接"); restoreConnection(); }
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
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
    void begin(String url, String target, boolean clicks, boolean adb, boolean auto, boolean keep, boolean named, boolean restore) {
        if (session != null || !unlocked()) return;
        BridgeSession s = new BridgeSession(this,url,target,clicks,adb,auto,keep,named,clicks);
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

    private BridgeScreen snapshot(BridgeSession s) throws Exception {
        if (!s.live() || !s.apps.contains(s.target == null ? "" : s.target)) throw new SecurityException();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root==null) throw new SecurityException();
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

    private boolean approve(BridgeSession s, String action) throws InterruptedException {
        if (s.auto) return BridgeRules.mayAct(s.connected(),unlocked(),s.clicks,s.auto,false);
        ArrayBlockingQueue<Boolean> decision = new ArrayBlockingQueue<>(1);
        long deadline = SystemClock.elapsedRealtime()+18_000;
        main.post(() -> {
            if (!s.live() || SystemClock.elapsedRealtime()>=deadline) { decision.offer(false); return; }
            AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_Material_Light_Dialog_Alert)
                    .setTitle("PowerFix · 确认一次操作")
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
        ArrayBlockingQueue<Boolean> done = new ArrayBlockingQueue<>(1);
        boolean sent = dispatchGesture(gesture,new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription g) { done.offer(true); }
            @Override public void onCancelled(GestureDescription g) { done.offer(false); }
        },main);
        return sent && Boolean.TRUE.equals(done.poll(2,TimeUnit.SECONDS));
    }

    JSONObject execute(BridgeSession s, String tool, JSONObject args) throws Exception {
        if (!tool.matches("phone_(apps|launch|open|screen|tap|click|scroll|display|search|back|device|shop|ocr|ocr_click)")) throw new SecurityException();
        long epoch = s.epoch;
        String status = "blocked";
        try {
            JSONObject result = perform(s,tool,args,epoch);
            if (!s.live() || epoch!=s.epoch) throw new SecurityException();
            status = result.has("error") || !result.optBoolean("performed",true) ? "failed" : "ok";
            if ("stale_target".equals(result.optString("error"))) status = "stale_target";
            if ("stale_or_disabled".equals(result.optString("error"))) status = "stale_or_disabled";
            return result;
        } finally {
            android.util.Log.i("PowerFixMCP","tool="+tool+" result="+status);
        }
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
                        android.util.Log.i("PowerFixMCP","ocr=fallback_unavailable");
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
            return new JSONObject().put("app",snap.app).put("revision",id)
                    .put("nodes",snap.rows).put("actionsEnabled",s.clicks);
        } finally { snap.release(); }
    }

    // A single action can include its next observation. Never replay the action if the UI is late.
    private JSONObject observe(BridgeSession s,long epoch,JSONObject out) throws JSONException {
        for(int attempt=0;attempt<3;attempt++) {
            SystemClock.sleep(350);
            if (epoch!=s.epoch || !s.live()) break;
            try { return out.put("screen",read(s,epoch)); }
            catch (Exception unavailable) { /* wait for launch or transition */ }
        }
        return out.put("next","Read phone_screen when ready. Do not repeat the action.");
    }

    // A vendor permission gate may silently abort startActivity(). Confirm the actual
    // active package without reading labels from any other window or sending a second launch.
    private JSONObject verifyLaunch(BridgeSession s,long epoch,String pkg,JSONObject out) throws Exception {
        long until=SystemClock.elapsedRealtime()+6000;
        boolean seen=false;
        do {
            SystemClock.sleep(250);
            if (!s.live() || epoch!=s.epoch || !pkg.equals(s.target)) throw new SecurityException();
            AccessibilityNodeInfo root=getRootInActiveWindow();
            if (root==null) { seen=false; continue; }
            try { seen=pkg.equals(String.valueOf(root.getPackageName())); }
            finally { root.recycle(); }
            if (!seen) continue;
            try {
                JSONObject screen=read(s,epoch);
                android.util.Log.i("PowerFixMCP","launch=foreground screen=available");
                return out.put("foreground",true).put("screen",screen);
            } catch (Exception waiting) { /* still loading or protected */ }
        } while (SystemClock.elapsedRealtime()<until);
        s.revision=null;
        android.util.Log.i("PowerFixMCP",seen ? "launch=foreground screen=unavailable" : "launch=unconfirmed");
        if (seen) return out.put("foreground",true).put("next","Target visible but controls unavailable. Do not repeat launch. Ask owner if protected.");
        return out.put("foreground",false).put("error","foreground_not_confirmed")
                .put("next","Do not repeat launch. Check the phone. HyperOS may require PowerFix permission to display pop-ups in background.");
    }

    private JSONObject perform(BridgeSession s, String tool, JSONObject args, long epoch) throws Exception {
        if (!s.live()) throw new SecurityException();
        JSONObject out = new JSONObject().put("app",s.target);
        if ("phone_click".equals(tool) && s.visual!=null && s.visual.revision.equals(args.optString("revision")))
            tool="phone_ocr_click";
        if ("phone_ocr".equals(tool) || "phone_ocr_click".equals(tool)) {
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
                android.util.Log.i("PowerFixMCP","ocr_words="+page.words.length());
                return page.answer();
            } catch (LinkageError | Exception problem) {
                android.util.Log.i("PowerFixMCP","ocr_error="+problem.getClass().getSimpleName());
                return out.put("error","ocr_unavailable_or_target_changed");
            }
        }
        s.visual=null;
        if ("phone_device".equals(tool)) {
            BatteryManager battery = getSystemService(BatteryManager.class);
            return out.put("batteryPercent",battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
                    .put("charging",battery.isCharging()).put("powerSave",getSystemService(PowerManager.class).isPowerSaveMode())
                    .put("android",Build.VERSION.RELEASE).put("actions",s.clicks).put("automatic",s.auto).put("shopping",s.shop);
        }
        if ("phone_apps".equals(tool)) {
            JSONArray apps = new JSONArray();
            for (String pkg:s.apps) {
                try {
                    android.content.pm.PackageManager pm = getPackageManager();
                    if (pm.getLaunchIntentForPackage(pkg)!=null)
                        apps.put(new JSONObject().put("package",pkg)
                                .put("label",pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString()));
                } catch (android.content.pm.PackageManager.NameNotFoundException gone) { }
            }
            return out.put("apps",apps).put("actionsEnabled",s.clicks);
        }
        if ("phone_display".equals(tool) && s.adb) return out.put("display",s.display.bridgeDisplay(this));
        if (("phone_launch".equals(tool) || "phone_open".equals(tool)) && s.clicks) {
            String pkg = "phone_launch".equals(tool) ? args.getString("package") : s.target;
            if (pkg==null) return out.put("error","choose_with_phone_apps_then_phone_launch");
            if (!s.apps.contains(pkg)) throw new SecurityException();
            if (!approve(s,"打开 " + pkg)) return out.put("error","declined");
            Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch==null || !s.live() || epoch!=s.epoch) throw new SecurityException();
            s.revision = null;
            s.anchors=null;
            s.fingerprint=null;
            s.target = pkg;
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return verifyLaunch(s,epoch,pkg,out.put("app",pkg).put("requested",true));
        }
        if ("phone_screen".equals(tool)) {
            if (s.target==null && s.clicks) return out.put("error","choose_with_phone_apps_then_phone_launch");
            if (!s.clicks || s.target==null) {
                AccessibilityNodeInfo root=getRootInActiveWindow();
                if (root==null) return out.put("error","choose_with_phone_apps_then_phone_launch");
                try {
                    String visible=String.valueOf(root.getPackageName());
                    if (!s.apps.contains(visible) || !s.live() || s.epoch!=epoch)
                        return out.put("error","choose_with_phone_apps_then_phone_launch");
                    s.target=visible;
                } finally { root.recycle(); }
            }
            return read(s,epoch);
        }
        boolean shop = "phone_shop".equals(tool) && s.shop;
        boolean search = "phone_search".equals(tool);
        boolean goBack = "phone_back".equals(tool);
        boolean scroll = "phone_scroll".equals(tool);
        boolean gesture = "phone_tap".equals(tool);
        if (!s.clicks || (!scroll && !gesture && !shop && !search && !goBack && !"phone_click".equals(tool))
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
        if (search && !BridgeRules.query(text)) throw new SecurityException();
        int requestedId = args.getInt("id");
        int x = gesture ? args.getInt("x") : 0, y = gesture ? args.getInt("y") : 0;
        boolean back = scroll && args.getBoolean("back");
        String action;
        BridgeScreen before = snapshot(s);
        try {
            int id = before.resolve(original,requestedId,shop,expected);
            if (id<0) { android.util.Log.d("PowerFixMCP","target=changed_before"); return out.put("error","stale_target"); }
            JSONObject row = before.rows.getJSONObject(id);
            if (!row.getBoolean(shop ? "shop" : search ? "search" : scroll ? "scroll" : "click")) throw new SecurityException();
            if (!expected.equals(before.fingerprint())) android.util.Log.i("PowerFixMCP","revision=target_verified");
            Rect box = new Rect();
            before.nodes.get(id).getBoundsInScreen(box);
            if (gesture && row.has("role")) return out.put("error","use_phone_click_for_semantic_control");
            if (gesture && !box.contains(x,y)) throw new SecurityException();
            action = search ? "填写搜索词「"+text+"」" : scroll ? (back ? "向前滚动" : "向后滚动")
                    : "点击「" + row.getString("label") + "」" + (gesture ? " ("+x+", "+y+")" : "");
        } finally { before.release(); }
        if (!approve(s,s.target+" · "+action)) return out.put("error","declined");
        boolean ok;
        BridgeScreen after = snapshot(s);
        try {
            int id = after.resolve(original,requestedId,shop,expected);
            if (!s.live() || epoch!=s.epoch || id<0) return out.put("error","stale_target");
            if (!after.rows.getJSONObject(id).getBoolean(shop ? "shop" : search ? "search" : scroll ? "scroll" : "click"))
                throw new SecurityException();
            AccessibilityNodeInfo node = after.nodes.get(id);
            if (!node.refresh() || !node.isVisibleToUser() || !node.isEnabled()) throw new SecurityException();
            if (!original.get(requestedId).equals(after.identity(id,node))) {
                android.util.Log.d("PowerFixMCP","target=changed_on_refresh");
                return out.put("error","stale_target");
            }
            if (!String.valueOf(node.getPackageName()).equals(s.target) || node.isPassword()
                    || (Build.VERSION.SDK_INT>=34 && node.isAccessibilityDataSensitive())
                    || (shop && !BridgeScreen.shopButton(node))
                    || (!shop && !search && (!BridgeRules.safe(String.valueOf(node.getText()))
                        || !BridgeRules.safe(String.valueOf(node.getContentDescription()))))
                    || node.isEditable()!=search || !s.live() || epoch!=s.epoch) throw new SecurityException();
            if (gesture) {
                Rect current = new Rect();
                node.getBoundsInScreen(current);
                if (!current.contains(x,y) || !after.clearPoint(id,x,y)) throw new SecurityException();
            }
            ok = search ? after.fillField(id,node,text) : gesture ? tap(s,x,y) : !scroll ? BridgeScreen.click(node)
                    : node.performAction(back ? AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD : AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        } finally { after.release(); }
        if (ok && "com.jingdong.app.mall".equals(s.target) && "phone_click".equals(tool))
            SystemClock.sleep(460);
        out.put("performed",ok);
        return ok ? observe(s,epoch,out) : out;
    }
}
