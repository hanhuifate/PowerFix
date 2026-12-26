package com.operit.phonemcp;

import android.graphics.*;
import android.os.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.*;
import org.json.*;

/** A capability for one freshly observed system dialog. No general system access. */
final class SystemPrompt {
    final String pkg,app;
    final int window;
    final boolean permission;
    final String revision=UUID.randomUUID().toString();
    final long at=SystemClock.elapsedRealtime();
    final ArrayList<String> labels=new ArrayList<>();
    final ArrayList<Rect> boxes=new ArrayList<>();
    final ArrayList<AccessibilityNodeInfo> controls=new ArrayList<>();
    int visited;
    boolean owner,chooser,ocr;
    int identity;
    SystemPrompt(String pkg,String app,int window){
        this.pkg=pkg;this.app=app;this.window=window;permission=pkg.endsWith(".permissioncontroller");
    }
    void release(){for(AccessibilityNodeInfo n:controls)if(n!=null)n.recycle();controls.clear();}
    void add(String text,Rect box,AccessibilityNodeInfo action){
        String label=text.trim();
        if(label.isEmpty())return;
        identity=31*identity+label.hashCode();
        if(!app.isEmpty() && (label.equals(app) || label.startsWith(app+"(") || label.equals(app+"分身")
                || label.contains("“"+app+"”") || label.contains("「"+app+"」") || label.contains(" "+app+" ")
                || label.contains("允许"+app) || label.endsWith(" "+app+"?") || label.startsWith(app+"要")
                || label.startsWith(app+"想") || label.startsWith(app+"请求")))owner=true;
        if(label.matches("(?is).*(选择应用|打开方式|应用双开|选择要使用|选择分身|Open with|Choose an app|使用以下应用|双开应用).*"))chooser=true;
        if(!PromptPolicy.permitted(label,permission,app) || box.isEmpty())return;
        if(!ocr && action==null)return;
        for(int i=0;i<boxes.size();i++)if(box.equals(boxes.get(i)) && label.equals(labels.get(i)))return;
        labels.add(label);boxes.add(box);controls.add(action==null?null:AccessibilityNodeInfo.obtain(action));
    }
    void walk(AccessibilityNodeInfo n,AccessibilityNodeInfo parent,int depth){
        if(n==null)return;
        try{
            if(++visited>600 || depth>36 || n.isPassword() || n.isEditable()
                    || (Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive()))throw new SecurityException();
            if(!pkg.contentEquals(Objects.toString(n.getPackageName(),"")) || n.getWindowId()!=window)return;
            AccessibilityNodeInfo action=n.isClickable() && n.isEnabled() && n.isVisibleToUser()?n:parent;
            if(n.isVisibleToUser() && n.isEnabled()){
                String label=Objects.toString(n.getText(),"").trim();
                if(label.isEmpty())label=Objects.toString(n.getContentDescription(),"");
                Rect b=new Rect();n.getBoundsInScreen(b);
                add(label,b,action);
            }
            for(int i=0;i<n.getChildCount();i++)walk(n.getChild(i),action,depth+1);
        }finally{n.recycle();}
    }
    static SystemPrompt scan(PhoneBridgeService svc,BridgeSession s,long epoch)throws Exception{
        if(s.target==null || !s.apps.contains(s.target) || !s.live() || epoch!=s.epoch)return null;
        android.content.pm.PackageManager pm=svc.getPackageManager();
        String app=pm.getApplicationLabel(pm.getApplicationInfo(s.target,0)).toString().trim();
        if(app.isEmpty() || BridgeRules.risk(app))return null;
        AccessibilityNodeInfo root=svc.getRootInActiveWindow();
        if(root==null)return null;
        String pkg=String.valueOf(root.getPackageName());
        if(!PromptPolicy.system(pkg)){root.recycle();return null;}
        SystemPrompt p=new SystemPrompt(pkg,app,root.getWindowId());
        try{
            p.walk(root,null,0);
            if((p.labels.isEmpty() || !p.owner) && s.ocrEnabled && Build.VERSION.SDK_INT>=34){
                Bitmap bitmap=BridgeCapture.capture(svc,p.window);
                try{
                    WindowOcr.Page page=WindowOcr.recognize(svc,bitmap,pkg,p.window);
                    Rect display=svc.getSystemService(android.view.WindowManager.class).getMaximumWindowMetrics().getBounds();
                    if(display.width()!=bitmap.getWidth() || display.height()!=bitmap.getHeight())return null;
                    p.release();p.labels.clear();p.boxes.clear();p.ocr=true;
                    for(int i=0;i<page.words.length();i++){
                        JSONObject word=page.words.getJSONObject(i);
                        if(word.optInt("confidence")>=75)p.add(word.optString("label"),page.boxes.get(i),null);
                    }
                }finally{bitmap.recycle();}
            }
            if(!p.owner || (!p.permission && !p.chooser && !pkg.endsWith(".intentresolver") && !pkg.endsWith(".xspace"))
                    || !s.live() || epoch!=s.epoch || p.labels.isEmpty()){p.release();return null;}
            return p;
        }catch(Exception | LinkageError e){p.release();throw e;}
    }
    JSONObject describe(JSONObject out)throws JSONException{
        JSONArray actions=new JSONArray();
        for(int i=0;i<labels.size();i++){
            String l=labels.get(i);
            actions.put(new JSONObject().put("id",i).put("label",l).put("confirmOnPhone",PromptPolicy.consent(l)));
        }
        return out.put("source",ocr?"system_ocr":"system_native").put("promptHints",new JSONArray(labels))
                .put("promptRevision",revision).put("promptActions",actions).put("next","Use phone_prompt with promptRevision as revision and exactly one listed id.");
    }
    boolean same(SystemPrompt other){
        return other!=null && window==other.window && pkg.equals(other.pkg) && app.equals(other.app)
                && identity==other.identity && labels.equals(other.labels) && boxes.equals(other.boxes) && ocr==other.ocr;
    }
}
