package com.operit.phonemcp;

import android.graphics.Rect;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.*;
import java.util.*;

final class BridgeScreen {
    final JSONArray rows = new JSONArray();
    final JdControls jd = new JdControls();
    String identity(int i,AccessibilityNodeInfo n) throws JSONException {
        JSONObject row=rows.getJSONObject(i);
        // JD resizes the recommendation container when the carousel changes. Only the
        // trailing edge may move. No raw touch is permitted for this semantic action.
        if ("search_entry".equals(row.optString("role"))) {
            Rect box=new Rect();
            n.getBoundsInScreen(box);
            if (JdControls.homeEntry(jd.home,box) && n.isClickable() && n.isEnabled()
                    && !n.isEditable() && !n.isPassword()
                    && android.text.TextUtils.isEmpty(n.getText()) && android.text.TextUtils.isEmpty(n.getContentDescription()))
                return "jd-entry:"+n.getPackageName()+":"+n.getWindowId()+":"+n.getClassName()+":"
                        +jd.home.flattenToString()+":"+box.left+":"+box.top+":"+box.bottom;
        }
        return anchor(n)+(row.has("role") ? row.getString("role")+":"+row.getString("label") : "");
    }
    // Retain control identities only, never AccessibilityNodeInfo references across calls.
    final List<String> anchors = new ArrayList<>();
    static String anchor(AccessibilityNodeInfo n) {
        Rect box = new Rect();
        n.getBoundsInScreen(box);
        boolean hint = Build.VERSION.SDK_INT>=26 && n.isShowingHintText();
        return new JSONArray(Arrays.asList(String.valueOf(n.getPackageName()), n.getWindowId(),
                String.valueOf(n.getClassName()), n.getViewIdResourceName(), box.flattenToString(),
                n.isEditable(), n.isClickable(), n.isScrollable(), n.isEnabled(), n.isChecked(), n.isSelected(),
                hint || (n.isEditable() && "com.jingdong.app.mall".equals(String.valueOf(n.getPackageName()))) ? "" : String.valueOf(n.getText()), String.valueOf(n.getContentDescription()))).toString();
    }
    int resolve(List<String> original,int id,boolean strict,String oldPage) {
        if (checkout || original==null || id<0 || id>=original.size()) return -1;
        if (strict && !fingerprint().equals(oldPage)) return -1;
        String key=original.get(id);
        if (original.indexOf(key)!=original.lastIndexOf(key)) return -1;
        int found=anchors.indexOf(key);
        if (found<0 || anchors.lastIndexOf(key)!=found || (strict && found!=id)) return -1;
        return found;
    }
    final List<AccessibilityNodeInfo> nodes = new ArrayList<>();
    int visited, window;
    String app;
    boolean shopping, checkout;
    // Only forward amounts with an explicit total label, never names or shipping addresses.
    final JSONArray totals = new JSONArray();
    private static final java.util.regex.Pattern TOTAL = java.util.regex.Pattern.compile(
            "(?:实付|合计|应付金额|到手价|total)\\s*[:：]?\\s*[¥￥$]?\\s*[0-9]{1,7}(?:\\.[0-9]{1,2})?(?![0-9])",java.util.regex.Pattern.CASE_INSENSITIVE);
    void observeLabel(String label) {
        checkout |= BridgeRules.checkout(label);
        java.util.regex.Matcher m=TOTAL.matcher(label);
        if (totals.length()<6 && m.find()) totals.put(m.group());
    }
    // A page may expose dozens of labels but no actionable controls.
    boolean needsOcr() throws JSONException {
        if(checkout) return false;
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            if(row.optBoolean("click") || row.optBoolean("search") || row.optBoolean("shop")) return false;
        }
        return true;
    }
    String fingerprint() { return app + ":" + window + ":" + checkout + ":" + rows; }
    static boolean search(AccessibilityNodeInfo n) {
        if (!n.isEditable() || n.isPassword()) return false;
        return BridgeRules.searchBox(Build.VERSION.SDK_INT>=26 ? String.valueOf(n.getHintText()) : "",
                String.valueOf(n.getViewIdResourceName()),String.valueOf(n.getContentDescription()));
    }
    static boolean fill(AccessibilityNodeInfo n,String text) {
        return search(n) && setQuery(n,text);
    }
    boolean fillField(int id,AccessibilityNodeInfo n,String text) throws JSONException {
        if (!rows.getJSONObject(id).getBoolean("search")) return false;
        if (id==jd.field && jd.validField(n)) return setQuery(n,text);
        return fill(n,text);
    }
    private static boolean setQuery(AccessibilityNodeInfo n,String text) {
        if (!BridgeRules.query(text)) return false;
        android.os.Bundle data = new android.os.Bundle();
        data.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,data);
    }
    void release() { for (AccessibilityNodeInfo n : nodes) n.recycle(); }

    // Reject a touch through another control (e.g. a checkout button on a product card).
    boolean clearPoint(int id,int x,int y) {
        Rect bounds = new Rect();
        for(int i=0;i<nodes.size();i++) {
            if(i==id) continue;
            AccessibilityNodeInfo n=nodes.get(i);
            n.getBoundsInScreen(bounds);
            if (bounds.contains(x,y) && (n.isClickable() || n.isEditable()
                    || !BridgeRules.safe(String.valueOf(n.getText()))
                    || !BridgeRules.safe(String.valueOf(n.getContentDescription())))) return false;
        }
        return true;
    }
    static boolean shopButton(AccessibilityNodeInfo n) {
        if (!n.isClickable() || !n.isEnabled() || n.isEditable() || n.isPassword()) return false;
        String text=n.getText()==null ? "" : n.getText().toString();
        String desc=n.getContentDescription()==null ? "" : n.getContentDescription().toString();
        String id=String.valueOf(n.getViewIdResourceName()).toLowerCase(Locale.ROOT);
        return (!text.isEmpty() || !desc.isEmpty())
                && (text.isEmpty() || BridgeRules.shopButton(text))
                && (desc.isEmpty() || BridgeRules.shopButton(desc))
                && !id.matches(".*(payment|pay_now|order_submit|submit_order|buy_now|confirm_order).*");
    }
    static boolean click(AccessibilityNodeInfo node) {
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    static void walk(String target, BridgeScreen screen, AccessibilityNodeInfo n, int depth) throws Exception {
        if (n == null) return;
        try {
            if (depth>50 || ++screen.visited>1800 || screen.nodes.size()>=240
                    || n.isPassword() || (Build.VERSION.SDK_INT >= 34 && n.isAccessibilityDataSensitive()))
                throw new SecurityException();
            if (!target.contentEquals(String.valueOf(n.getPackageName()))) return;
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            boolean jdPage = "com.jingdong.app.mall".equals(target);
            if (jdPage) screen.jd.inspect(n,b,depth);
            if (n.isVisibleToUser() && !b.isEmpty() && b.left>=0 && b.top>=0 && (!n.isEditable() || search(n) || (jdPage && screen.jd.validField(n)))) {
                CharSequence label = n.getText();
                if (label == null || label.length()==0) label = n.getContentDescription();
                if (BridgeRules.privateView(String.valueOf(label)) ||
                        BridgeRules.privateView(String.valueOf(n.getContentDescription()))) throw new SecurityException();
                boolean input = n.isEditable();
                String text = input ? "搜索框" : label==null ? "" : label.toString();
                screen.observeLabel(text);
                if (n.getContentDescription()!=null) screen.observeLabel(n.getContentDescription().toString());
                if (!text.isEmpty() || n.isClickable() || n.isScrollable()) {
                    boolean safe = !input && n.isEnabled() && BridgeRules.safe(text)
                            && BridgeRules.safe(String.valueOf(n.getContentDescription()))
                            && BridgeRules.safe(String.valueOf(n.getViewIdResourceName()));
                    if (jdPage && input && screen.jd.validField(n)) screen.jd.field=screen.nodes.size();
                    screen.rows.put(new JSONObject().put("id",screen.nodes.size())
                            .put("label",text.substring(0,Math.min(120,text.length())))
                            .put("box",new JSONArray(Arrays.asList(b.left,b.top,b.right,b.bottom)))
                            .put("click",safe && n.isClickable() && !text.trim().isEmpty())
                            .put("shop",screen.shopping && shopButton(n))
                            .put("search",input && n.isEnabled() && search(n))
                            .put("scroll",safe && n.isScrollable()));
                    screen.anchors.add(anchor(n));
                    screen.nodes.add(AccessibilityNodeInfo.obtain(n));
                }
            }
            for (int i=0; i<n.getChildCount(); i++) walk(target,screen,n.getChild(i),depth+1);
            if (jdPage && depth==0 && !screen.checkout) screen.jd.decorate(screen);
        } finally { n.recycle(); }
    }
}
