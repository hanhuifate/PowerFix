package com.operit.powerfix;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.*;
import java.util.*;

/** JD puts text on children but exposes ACTION_CLICK on their unlabelled container.
 * Only bind controls inside the verified search header or a labelled product card.
 * Never return an editable value or use a blind coordinate as a fallback.
 */
final class JdControls {
    final Rect home = new Rect(), editor = new Rect();
    int width, height, field=-1, editCount;
    final List<Rect> submitBoxes=new ArrayList<>();
    static boolean nearSubmit(Rect input,List<Rect> candidates,int width) {
        for (Rect b:candidates) {
            if (b.left>=width*2/3 && b.width()<=width/3 && b.top>=0
                && Math.abs(b.centerY()-input.centerY())<width/5) return true;
        }
        return false;
    }
    boolean submit;
    static boolean homeEntry(Rect bar,Rect b) {
        return !bar.isEmpty() && bar.contains(b) && b.left>bar.left+bar.width()/12
                && b.right<bar.right-bar.width()/6 && b.width()>=bar.width()/6
                && b.height()>=bar.height()/2;
    }
    void inspect(AccessibilityNodeInfo n,Rect b,int depth) {
        if (depth==0) { width=b.width(); height=b.height(); }
        if (b.isEmpty() || width<=0 || height<=0 || b.top<0 || b.top>width/2) return;
        String res=String.valueOf(n.getViewIdResourceName());
        String desc=String.valueOf(n.getContentDescription());
        if (res.endsWith(":id/b51") && b.width()>width*3/4 &&
                (desc.contains("搜索") || String.valueOf(n.getText()).contains("搜索"))) home.set(b);
        if ((res.endsWith(":id/zz") || res.endsWith(":id/z5")) && b.width()>width*3/4) editor.set(b);
        if (n.isEditable() && n.isVisibleToUser()) editCount++;
        if (b.left>width/2 && (desc.contains("搜索") || "搜索".contentEquals(String.valueOf(n.getText())))) {
            submit=true;
            submitBoxes.add(new Rect(b));
        }
    }
    boolean validField(AccessibilityNodeInfo n) {
        Rect b=new Rect();
        n.getBoundsInScreen(b);
        return b.width()>width/2 && b.top>=0 && b.bottom<width*2/5 && b.left>=0
                && n.isEditable() && n.isEnabled() && !n.isPassword()
                && (n.isFocused() || (!editor.isEmpty() && editor.contains(b)))
                && "com.jingdong.app.mall".equals(String.valueOf(n.getPackageName()));
    }
    private void label(BridgeScreen s,int i,String role,String label) throws JSONException {
        JSONObject row=s.rows.getJSONObject(i);
        row.put("label",label).put("role",role).put("click",true);
        s.anchors.set(i,s.identity(i,s.nodes.get(i)));
    }
    void decorate(BridgeScreen s) throws JSONException {
        Rect fieldBox=new Rect();
        if (field>=0) s.nodes.get(field).getBoundsInScreen(fieldBox);
        if (field>=0 && editCount==1 && submit && validField(s.nodes.get(field))
                && nearSubmit(fieldBox,submitBoxes,width)
                && (editor.contains(fieldBox) || s.nodes.get(field).isFocused())) {
            s.rows.getJSONObject(field).put("search",true).put("role","search_field");
            s.anchors.set(field,s.identity(field,s.nodes.get(field)));
        }
        int entry=-1;
        boolean duplicate=false;
        for(int i=0;i<s.nodes.size();i++) {
            AccessibilityNodeInfo n=s.nodes.get(i);
            JSONObject row=s.rows.getJSONObject(i);
            if (!n.isEnabled() || !n.isClickable() || n.isEditable()) continue;
            if (!BridgeRules.safe(row.getString("label")) || !BridgeRules.safe(String.valueOf(n.getContentDescription()))) continue;
            Rect b=new Rect();
            n.getBoundsInScreen(b);
            if (submit && row.getString("label").isEmpty() && homeEntry(home,b)) {
                if (entry>=0) duplicate=true;
                entry=i;
                continue;
            }
            if (width<=0 || b.width()<width*2/3 || b.height()<width/5 || b.height()>width*4/5
                    || b.top<width/3 || n.isScrollable()) continue;
            String title=null,price=null;
            for(int j=0;j<s.nodes.size();j++) {
                if(i==j) continue;
                AccessibilityNodeInfo part=s.nodes.get(j);
                if(part.isEditable() || part.isClickable()) continue;
                Rect inner=new Rect();
                part.getBoundsInScreen(inner);
                if(!b.contains(inner.centerX(),inner.centerY()) || inner.top<b.top-4 || inner.bottom>b.bottom+4) continue;
                String text=s.rows.getJSONObject(j).getString("label").trim();
                if(text.length()>=10 && inner.width()>=b.width()*2/5 && inner.top<b.centerY()
                        && BridgeRules.safe(text) && (title==null || text.length()>title.length())) title=text;
                if(price==null && text.length()<=28 && text.matches("(?s).*[¥￥]\\s*[0-9]+.*")) price=text;
            }
            if (title!=null && price!=null)
                label(s,i,"product","查看商品 "+price+" "+title.substring(0,Math.min(65,title.length())));
        }
        if (entry>=0 && !duplicate) label(s,entry,"search_entry","输入搜索词 · 打开京东搜索框");
        int cards=0,fields=0;
        for(int i=0;i<s.rows.length();i++) {
            JSONObject row=s.rows.getJSONObject(i);
            if ("product".equals(row.optString("role"))) cards++;
            if (row.optBoolean("search")) fields++;
        }
        android.util.Log.d("PowerFixMCP","jd entry="+(entry>=0 && !duplicate)+" fields="+fields+" cards="+cards+" header="+!editor.isEmpty()+" submit="+submit+" inputs="+editCount+" candidate="+(field>=0)+" nearby="+nearSubmit(fieldBox,submitBoxes,width));

    }
}
