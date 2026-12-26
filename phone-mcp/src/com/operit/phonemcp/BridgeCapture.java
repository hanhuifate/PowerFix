package com.operit.phonemcp;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

final class BridgeCapture {
    private static int active(PhoneBridgeService service,BridgeSession s,String app,long epoch) {
        if(!s.live() || s.epoch!=epoch || !app.equals(s.target) || !app.equals(s.ocrApp)
                || !s.apps.contains(app)) throw new SecurityException();
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(root==null) throw new SecurityException();
        try {
            if (!app.equals(String.valueOf(root.getPackageName())) || root.isPassword()
                    || root.isAccessibilityDataSensitive()) throw new SecurityException();
            return root.getWindowId();
        } finally { root.recycle(); }
    }
    private static Bitmap capture(PhoneBridgeService service,int id) throws Exception {
        if ((service.getServiceInfo().getCapabilities() & android.accessibilityservice.AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT)==0)
            throw new IOException("capability");
        CompletableFuture<Bitmap> result=new CompletableFuture<>();
        service.takeScreenshotOfWindow(id,service.getMainExecutor(),new AccessibilityService.TakeScreenshotCallback(){
            @Override public void onSuccess(AccessibilityService.ScreenshotResult shot) {
                try(HardwareBuffer buffer=shot.getHardwareBuffer()) {
                    if (result.isDone()) return;
                    Bitmap hw=Bitmap.wrapHardwareBuffer(buffer,shot.getColorSpace());
                    if (hw==null) throw new IOException();
                    try {
                        Bitmap copy=hw.copy(Bitmap.Config.ARGB_8888,false);
                        if(!result.complete(copy)) copy.recycle();
                    } finally { hw.recycle(); }
                } catch(Exception problem) { result.completeExceptionally(problem); }
            }
            @Override public void onFailure(int code) {
                android.util.Log.i("PhoneMCP","ocr_capture_error="+code);
                result.completeExceptionally(new IOException());
            }
        });
        try { return result.get(3,TimeUnit.SECONDS); }
        finally { result.cancel(false); }
    }
    // Never expose system-window text or coordinates. Only report fixed prompt categories.
    static JSONArray prompt(PhoneBridgeService service,BridgeSession s,long epoch,String pkg)throws Exception{
        AccessibilityNodeInfo n=service.getRootInActiveWindow();
        if(n==null)throw new IOException();
        int id=n.getWindowId();
        try{
            if(!pkg.equals(String.valueOf(n.getPackageName())) || n.isPassword() || n.isAccessibilityDataSensitive()
                    || !s.live() || epoch!=s.epoch)throw new SecurityException();
        }finally{n.recycle();}
        Bitmap bitmap=capture(service,id);
        try{
            WindowOcr.Page page=WindowOcr.recognize(service,bitmap,pkg,id);
            JSONArray hints=new JSONArray();
            if(!s.live() || s.epoch!=epoch)throw new SecurityException();
            for(int i=0;i<page.words.length();i++){
                String label=page.words.getJSONObject(i).optString("label").replace(" ","");
                if(label.matches("仅此一次|始终|取消|应用双开|双开|选择应用|允许|不允许|拒绝|稍后|Justonce|Always|Cancel|Allow|Deny"))hints.put(label);
            }
            return hints;
        }finally{bitmap.recycle();}
    }
    static WindowOcr.Page read(PhoneBridgeService service,BridgeSession s,long epoch) throws Exception {
        String app=s.ocrApp;
        if(Build.VERSION.SDK_INT<34 || app==null || !app.equals(s.target)) throw new SecurityException();
        int window=active(service,s,app,epoch);
        // Veto protected screens even when there are no usable clickable nodes.
        AccessibilityNodeInfo root=service.getRootInActiveWindow();
        if(root==null) throw new SecurityException();
        if(root.getWindowId()!=window) {root.recycle();throw new SecurityException();}
        BridgeScreen check=new BridgeScreen();
        try {
            BridgeScreen.walk(app,check,root,0);
            if(check.checkout) throw new SecurityException();
        } finally { check.release(); }
        if(active(service,s,app,epoch)!=window) throw new SecurityException();
        Bitmap image=capture(service,window);
        try {
            WindowOcr.Page p=WindowOcr.recognize(service,image,app,window);
            for(int i=0;i<p.boxes.size();i++){
                Rect box=p.boxes.get(i);
                JSONObject word=p.words.getJSONObject(i);
                for(int k=0;k<check.rows.length();k++){
                    JSONObject row=check.rows.getJSONObject(k);
                    JSONArray b=row.getJSONArray("box");
                    if(row.has("risk") && new Rect(b.getInt(0),b.getInt(1),b.getInt(2),b.getInt(3))
                            .contains(box.centerX(),box.centerY()))word.put("risk","payment");
                }
            }
            // Window-local coordinates cannot safely drive a display gesture in split/freeform mode.
            android.graphics.Rect display=service.getSystemService(android.view.WindowManager.class)
                    .getMaximumWindowMetrics().getBounds();
            if(display.width()!=image.getWidth() || display.height()!=image.getHeight())
                for(int i=0;i<p.words.length();i++) p.words.getJSONObject(i).put("click",false);
            if(active(service,s,app,epoch)!=window) throw new SecurityException();
            return p;
        } finally {image.recycle();}
    }
}
