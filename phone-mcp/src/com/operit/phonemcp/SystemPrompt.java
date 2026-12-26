package com.operit.phonemcp;

import android.graphics.*;
import android.os.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.*;
import org.json.*;

/** A capability for one freshly observed system dialog. No general system access. */
final class SystemPrompt {
    final String pkg,app;
    final int window;
    boolean permission;
    final String revision=UUID.randomUUID().toString();
    final long at=SystemClock.elapsedRealtime();
    final ArrayList<String> labels=new ArrayList<>();
    final ArrayList<Rect> boxes=new ArrayList<>();
    final ArrayList<AccessibilityNodeInfo> controls=new ArrayList<>();
    private final ArrayList<String> rawLabels=new ArrayList<>();
    private final ArrayList<Rect> rawBoxes=new ArrayList<>();
    private final ArrayList<AccessibilityNodeInfo> rawControls=new ArrayList<>();
    int visited;
    boolean owner,chooser,dangerous,ocr,fromBridge;
    int identity;
    SystemPrompt(String pkg,String app,int window){
        this.pkg=pkg;this.app=app;this.window=window;permission=pkg.endsWith(".permissioncontroller");
    }
    void release(){
        for(AccessibilityNodeInfo n:controls)if(n!=null)n.recycle();
        controls.clear();
        for(AccessibilityNodeInfo n:rawControls)if(n!=null)n.recycle();
        rawControls.clear();
    }
    void observe(String text,Rect box,AccessibilityNodeInfo action){
        String label=text==null?"":text.trim();
        if(label.isEmpty())return;
        identity=31*identity+label.hashCode();
        String compact=label.replace(" ","").replace("　","");
        if(compact.contains("手机MCP") || compact.contains("手機MCP") || compact.contains("com.operit.phonemcp"))fromBridge=true;
        if(PromptPolicy.isDangerousText(label))dangerous=true;
        if(PromptPolicy.isPermissionText(label))permission=true;
        if(!app.isEmpty()){
            if(PromptPolicy.appVariant(label,app)
                    || (app.length()>=2 && label.contains(app))
                    || label.contains("“"+app+"”") || label.contains("「"+app+"」") || label.contains(" "+app+" ")
                    || label.contains("允许"+app) || label.contains("打开"+app)
                    || label.endsWith(" "+app+"?") || label.startsWith(app+"要")
                    || label.startsWith(app+"想") || label.startsWith(app+"请求"))owner=true;
        }
        if(PromptPolicy.isLaunchText(label))chooser=true;
        if(box.isEmpty())return;
        rawLabels.add(label);
        rawBoxes.add(new Rect(box));
        rawControls.add(action==null?null:AccessibilityNodeInfo.obtain(action));
    }
    private void finalizeActions(){
        boolean launchConfirm=!permission && !dangerous && (chooser || PromptPolicy.isChooserPackage(pkg) || owner);
        for(int i=0;i<rawLabels.size();i++){
            String label=rawLabels.get(i);
            Rect box=rawBoxes.get(i);
            AccessibilityNodeInfo action=rawControls.get(i);
            if(dangerous && !PromptPolicy.dismiss(label))continue;
            if(!PromptPolicy.permitted(label,permission,launchConfirm,app))continue;
            boolean allowBoxFallback=ocr || (launchConfirm && (PromptPolicy.appVariant(label,app) || PromptPolicy.isChooserPackage(pkg)));
            if(!allowBoxFallback && action==null)continue;
            boolean dup=false;
            for(int j=0;j<boxes.size();j++){
                if(label.equals(labels.get(j)) && (box.equals(boxes.get(j))
                        || (Math.abs(box.centerX()-boxes.get(j).centerX())<24 && Math.abs(box.centerY()-boxes.get(j).centerY())<24))){
                    dup=true;break;
                }
            }
            if(dup)continue;
            labels.add(label);
            boxes.add(new Rect(box));
            controls.add(action==null?null:AccessibilityNodeInfo.obtain(action));
        }
        for(AccessibilityNodeInfo n:rawControls)if(n!=null)n.recycle();
        rawControls.clear();
        rawLabels.clear();
        rawBoxes.clear();
    }
    void walk(AccessibilityNodeInfo n,AccessibilityNodeInfo parent,int depth){
        if(n==null)return;
        try{
            if(++visited>800 || depth>36 || n.isPassword() || n.isEditable()
                    || (Build.VERSION.SDK_INT>=34 && n.isAccessibilityDataSensitive()))throw new SecurityException();
            if(!pkg.contentEquals(Objects.toString(n.getPackageName(),"")) || n.getWindowId()!=window)return;
            AccessibilityNodeInfo action=n.isClickable() && n.isEnabled() && n.isVisibleToUser() && !n.isScrollable()?n:parent;
            if(n.isVisibleToUser() && n.isEnabled()){
                String label=Objects.toString(n.getText(),"").trim();
                if(label.isEmpty())label=Objects.toString(n.getContentDescription(),"").trim();
                Rect b=new Rect();n.getBoundsInScreen(b);
                if(!label.isEmpty())observe(label,b,action);
            }
            for(int i=0;i<n.getChildCount();i++)walk(n.getChild(i),action,depth+1);
        }finally{n.recycle();}
    }
    static AccessibilityNodeInfo findPromptRoot(PhoneBridgeService svc){
        AccessibilityNodeInfo active=svc.getRootInActiveWindow();
        if(active!=null){
            if(PromptPolicy.system(String.valueOf(active.getPackageName())))return active;
            active.recycle();
        }
        if(Build.VERSION.SDK_INT>=21){
            List<AccessibilityWindowInfo> windows=svc.getWindows();
            if(windows!=null){
                AccessibilityNodeInfo best=null;
                int bestLayer=Integer.MIN_VALUE;
                for(AccessibilityWindowInfo w:windows){
                    if(w==null || w.getType()==AccessibilityWindowInfo.TYPE_INPUT_METHOD)continue;
                    AccessibilityNodeInfo r=w.getRoot();
                    if(r==null)continue;
                    String p=String.valueOf(r.getPackageName());
                    Rect b=new Rect();r.getBoundsInScreen(b);
                    if(PromptPolicy.system(p) && b.width()>100 && b.height()>100 && w.getLayer()>=bestLayer){
                        if(best!=null)best.recycle();
                        best=r;bestLayer=w.getLayer();
                    }else r.recycle();
                }
                return best;
            }
        }
        return null;
    }
    static SystemPrompt scan(PhoneBridgeService svc,BridgeSession s,long epoch)throws Exception{
        if(s.target==null || !s.apps.contains(s.target) || !s.live() || epoch!=s.epoch)return null;
        android.content.pm.PackageManager pm=svc.getPackageManager();
        String app=pm.getApplicationLabel(pm.getApplicationInfo(s.target,0)).toString().trim();
        if(app.isEmpty() || BridgeRules.risk(app))return null;
        AccessibilityNodeInfo root=findPromptRoot(svc);
        if(root==null)return null;
        String pkg=String.valueOf(root.getPackageName());
        if(!PromptPolicy.system(pkg)){root.recycle();return null;}
        SystemPrompt p=new SystemPrompt(pkg,app,root.getWindowId());
        try{
            p.walk(root,null,0);
            p.finalizeActions();
            if((p.labels.isEmpty() || !p.owner) && s.ocrEnabled && Build.VERSION.SDK_INT>=34){
                Bitmap bitmap=BridgeCapture.capture(svc,p.window);
                try{
                    WindowOcr.Page page=WindowOcr.recognize(svc,bitmap,pkg,p.window);
                    Rect display=svc.getSystemService(android.view.WindowManager.class).getMaximumWindowMetrics().getBounds();
                    if(display.width()!=bitmap.getWidth() || display.height()!=bitmap.getHeight())return null;
                    p.release();p.labels.clear();p.boxes.clear();p.ocr=true;
                    for(int i=0;i<page.words.length();i++){
                        JSONObject word=page.words.getJSONObject(i);
                        if(word.optInt("confidence")>=75)p.observe(word.optString("label"),page.boxes.get(i),null);
                    }
                    p.finalizeActions();
                }finally{bitmap.recycle();}
            }
            boolean recognized=p.permission || p.chooser || PromptPolicy.isChooserPackage(pkg) || p.owner;
            if(!p.owner || !recognized || !s.live() || epoch!=s.epoch || p.labels.isEmpty()){
                p.release();return null;
            }
            return p;
        }catch(Exception | LinkageError e){p.release();throw e;}
    }
    JSONObject describe(JSONObject out)throws JSONException{
        JSONArray actions=new JSONArray();
        for(int i=0;i<labels.size();i++){
            String l=labels.get(i);
            actions.put(new JSONObject().put("id",i).put("label",l).put("confirmOnPhone",PromptPolicy.permanent(l) || (permission && PromptPolicy.consent(l))));
        }
        return out.put("source",ocr?"system_ocr":"system_native").put("promptHints",new JSONArray(labels))
                .put("promptRevision",revision).put("promptActions",actions)
                .put("next","Use phone_prompt with promptRevision as revision and exactly one listed id.");
    }
    boolean same(SystemPrompt other){
        return other!=null && window==other.window && pkg.equals(other.pkg) && app.equals(other.app)
                && identity==other.identity && labels.equals(other.labels) && boxes.equals(other.boxes) && ocr==other.ocr;
    }
}
