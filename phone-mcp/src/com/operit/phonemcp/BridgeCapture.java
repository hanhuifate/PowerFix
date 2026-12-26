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
    static Bitmap capture(PhoneBridgeService service,int id) throws Exception {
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
    static void corners(Bitmap image,WindowOcr.Page page)throws JSONException{
        int width=image.getWidth(),height=image.getHeight(),base=Math.min(width,height);
        int w=width/4,h=Math.min(height/4,base/2);
        if(w<16 || h<16)return;
        int[] pixels=new int[w*h];
        for(int left:new int[]{0,width-w}){
            image.getPixels(pixels,0,w,left,0,w,h);
            for(int i=0;i<pixels.length;i++){
                int c=pixels[i];
                pixels[i]=(Color.red(c)*3+Color.green(c)*6+Color.blue(c))/10;
            }
            Arrays.fill(pixels,0,Math.min(pixels.length,w*(base/24)),127);
            int[] hit=CornerX.find(pixels,w,h,Math.max(5,base/110),base/24);
            if(hit==null)continue;
            int x=left+hit[0],y=hit[1],r=hit[2]+2;
            if(y<base/24)continue;
            boolean overlaps=false;
            for(Rect b:page.boxes)if(b.contains(x,y)){overlaps=true;break;}
            if(overlaps)continue;
            Rect box=new Rect(x-r,y-r,x+r+1,y+r+1);
            page.words.put(new JSONObject().put("label","关闭").put("id",page.boxes.size())
                .put("click",true).put("cornerExit",true).put("source","corner_x")
                .put("box",new JSONArray(Arrays.asList(box.left,box.top,box.right,box.bottom))));
            page.boxes.add(box);
        }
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
            if(("com.smile.gifmaker".equals(app)||"com.kuaishou.nebula".equals(app))
                    && (check.promo || p.words.toString().contains("免费选一件")))
                WindowOcr.detectClose(p,image,check.promo);
            else if(check.adWithoutClose() || p.words.toString().matches("(?s).*(广告|已成功领取|秒后可领取|[0-9]+s后).*"))
                corners(image,p);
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
