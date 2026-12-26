package com.operit.phonemcp;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import javax.net.ssl.HttpsURLConnection;

/** Session shared by the phone-hosted server and the optional self-hosted relay. */
final class BridgeSession implements Runnable {
    final Progress progress;
    final String scope;
    final BridgeHealth health=new BridgeHealth();
    boolean restored;
    void refreshStatus() {
        main.post(() -> {
            if (connected() && PhoneBridgeService.changed!=null) PhoneBridgeService.changed.run();
        });
    }
    final java.util.SortedSet<String> apps;
    volatile String target,batchApp;
    boolean ocrEnabled;
    volatile String ocrApp;
    void selectOcr() {
        String pkg=target;
        ocrApp=null;
        if(!clicks || !ocrEnabled || pkg==null || !apps.contains(pkg)) return;
        try {
            android.content.pm.PackageManager pm=service.getPackageManager();
            String label=pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString();
            if (BridgeRules.ocrEligible(pkg,label)) ocrApp=pkg;
        } catch(android.content.pm.PackageManager.NameNotFoundException missing) { }
    }
    volatile SystemPrompt prompt;
    volatile WindowOcr.Page visual;
    void clearOcr() { prompt=null; ocrApp=null; visual=null; }
    volatile String fingerprint;
    volatile java.util.List<String> anchors;
    volatile String revision;
    volatile long epoch;
    long revisionAt;
    final boolean clicks, auto, keep, named, shop;
    final long started = SystemClock.elapsedRealtime();
    private final PhoneBridgeService service;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String base, token;
    private volatile HttpsURLConnection active;
    private volatile boolean closed;
    private volatile PhoneMcp server;
    volatile String publicUrl;
    private boolean firstAddress=true;
    final boolean direct;
    private final Runnable timeout = () -> stop("已达 10 分钟，连接结束");

    BridgeSession(PhoneBridgeService service, String url, String target, boolean clicks,
                  boolean auto, boolean keep, boolean named, boolean shop) {
        direct = url.isEmpty();
        this.auto = clicks && auto;
        this.shop = clicks && shop;
        this.keep = keep;
        this.named = direct && named;
        if (!direct && !BridgeRules.validEndpoint(url)) throw new IllegalArgumentException();
        this.service = service;
        int pos = direct ? 0 : url.lastIndexOf('/');
        base = url.substring(0, pos);
        token = direct ? "" : url.substring(pos+1);
        this.apps = BridgeRules.scope(target);
        this.scope = android.text.TextUtils.join(",",apps);
        this.target = apps.size()==1 ? apps.first() : null;
        this.clicks = clicks;
        progress=new Progress(this,service);
    }

    void start() {
        if (!keep) main.postDelayed(timeout, 600_000);
        new Thread(this, "PowerFixBridge").start();
    }
    void close() {
        closed = true;
        progress.end("done");
        synchronized (this) { notifyAll(); }
        publicUrl = null;
        main.removeCallbacks(timeout);
        new Thread(() -> {
            PhoneMcp current = server;
            if (current != null) current.close();
            HttpsURLConnection c = active;
            if (c != null) c.disconnect();
        }, "StopBridge").start();
    }
    boolean connected() {
        return !closed && service.session == this &&
                BridgeRules.connected(keep,SystemClock.elapsedRealtime()-started,keep || service.unlocked());
    }
    boolean live() { return connected() && service.unlocked(); }
    synchronized void screenChanged(boolean off) {
        if (off) { progress.end("done"); clearOcr(); revision = null; fingerprint = null; anchors = null; if (apps.size()>1) target = null; }
        notifyAll();
    }
    private synchronized void awaitUnlock() throws InterruptedException {
        while (connected() && !live()) wait();
    }
    private void stop(String msg) {
        main.post(() -> { if (service.session == this) service.end(msg); });
    }
    private JSONObject post(String path, JSONObject data) throws Exception {
        if (!connected()) throw new IOException();
        HttpsURLConnection c = (HttpsURLConnection)new URL(base+path).openConnection();
        active = c;
        try {
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setConnectTimeout(6000);
            c.setReadTimeout(26000);
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            byte[] payload = data.toString().getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = c.getOutputStream()) { out.write(payload); }
            if (c.getResponseCode() != 200) throw new IOException();
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[1024];
                int n;
                while ((n=in.read(buf))!=-1) {
                    if (out.size()+n>131072) throw new IOException();
                    out.write(buf,0,n);
                }
                return new JSONObject(out.toString("UTF-8"));
            }
        } finally { active = null; c.disconnect(); }
    }

    @Override public void run() {
        while (connected()) {
            try {
                if (direct) host();
                else relay();
            } catch (Exception failure) {
                if (!connected()) break;
                if (!keep && !direct) {
                    stop("连接已断开，请检查网络和中转地址。");
                    return;
                }
                screenChanged(true);
                publicUrl = null;
                int retry=health.disconnected()*1000;
                main.post(() -> { if (connected()) service.update("连接中断，正在重连…"); });
                synchronized (this) {
                    try { if (connected()) wait(retry); }
                    catch (InterruptedException done) { Thread.currentThread().interrupt(); break; }
                }
                continue;
            }
            break;
        }
        stop("会话已结束");
    }
    private void host() throws Exception {
            JSONObject config;
            synchronized (NamedTunnel.class) {
                if (!connected()) return;
                config=named ? NamedTunnel.forApp(service,shop ? "cart:"+scope : scope,auto) : null;
            }
            try (PhoneMcp mcp = new PhoneMcp(service,
                    (name,args) -> service.execute(this,name,args),config,health,this::refreshStatus)) {
                server = mcp;
                if (!connected()) return;
                mcp.run(this::connected, address -> main.post(() -> {
                    if (connected() && server == mcp) {
                        publicUrl = address;
                        health.connected(named && config.optBoolean("pendingChange"));
                        service.update(named ? "手机 MCP 已上线 · 固定地址" : firstAddress ?
                                "手机 MCP 已上线 · 临时地址" : "临时隧道已重连，请复制新地址并更新客户端");
                        firstAddress=false;
                    }
                }));
            } finally {
                PhoneMcp previous=server;
                server=null;
                publicUrl=null;
                if (previous!=null) android.util.Log.i("PhoneMCP","tunnel ended stage="+previous.stage);
            }
    }
    private void relay() throws Exception {
            org.json.JSONArray tools=McpContract.tools(service);
            post("/check", new JSONObject());
            health.connected(false);
            main.post(() -> { if (connected()) service.update(keep ? "已连接 · 锁屏暂停" : "已连接 · 息屏自动断开"); });
            while (connected()) {
                awaitUnlock();
                if (!live()) continue;
                long requestEpoch = epoch;
                JSONObject req = post("/poll", new JSONObject());
                if (!req.has("id")) continue;
                if (!req.getString("id").matches("[0-9a-f]{32}")) break;
                JSONObject result;
                try {
                    if (requestEpoch != epoch || !live()) throw new SecurityException();
                    String tool=req.getString("name");
                    JSONObject args=req.getJSONObject("arguments");
                    if (!tool.matches("session_(status|keepalive)") && !McpContract.valid(tools,tool,args)) throw new SecurityException();
                    result = service.execute(this,tool,args);
                } catch (Exception error) {
                    result = new JSONObject().put("error","blocked_or_unavailable");
                }
                if (!connected()) break;
                if (!live()) result = new JSONObject().put("error","locked");
                else if(requestEpoch!=epoch && "stopped".equals(progress.state))result.put("error","stopped");
                post("/reply", new JSONObject().put("id",req.getString("id")).put("result",result));
            }
    }
}
