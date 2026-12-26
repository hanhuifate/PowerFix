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
    final List<Integer> orders = new ArrayList<>();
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
        boolean actionable=false, unlabeled=false;
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i);
            if(row.optBoolean("click") || row.optBoolean("search") || row.optBoolean("shop") || row.optBoolean("edit")) actionable=true;
            if(!BridgeRules.meaningful(row.optString("label")) && nodes.get(i).isClickable()) unlabeled=true;
        }
        return !actionable || (unlabeled && rows.length()<4);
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
    boolean hasQuery(String expected) throws JSONException {
        if (checkout || !BridgeRules.query(expected)) return false;
        AccessibilityNodeInfo field=null;
        for(int i=0;i<nodes.size();i++) {
            if (!rows.getJSONObject(i).optBoolean("search")) continue;
            if (field!=null) return false;
            field=nodes.get(i);
        }
        return field!=null && field.refresh() && field.isVisibleToUser() && field.isEnabled()
                && field.isEditable() && !field.isPassword() && app.contentEquals(field.getPackageName())
                && (Build.VERSION.SDK_INT<34 || !field.isAccessibilityDataSensitive())
                && (Build.VERSION.SDK_INT<26 || !field.isShowingHintText())
                && field.getText()!=null && expected.contentEquals(field.getText());
    }

    boolean fillField(int id,AccessibilityNodeInfo n,String text) throws JSONException {
        if (!rows.getJSONObject(id).getBoolean("search")) return false;
        if (id==jd.field && jd.validField(n)) return setQuery(n,text);
        return fill(n,text);
    }
    boolean fillEdit(int id,AccessibilityNodeInfo n,String text) throws JSONException {
        if (!rows.getJSONObject(id).optBoolean("edit") || n.isPassword() || !BridgeRules.input(text)) return false;
        android.os.Bundle data = new android.os.Bundle();
        data.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,data);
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
    private static boolean allowedParent(AccessibilityNodeInfo child,AccessibilityNodeInfo parent) {
        return child.getWindowId()==parent.getWindowId() && child.getPackageName()!=null
                && child.getPackageName().equals(parent.getPackageName()) && parent.isVisibleToUser()
                && parent.isEnabled() && !parent.isPassword() && !parent.isEditable()
                && (Build.VERSION.SDK_INT<34 || !parent.isAccessibilityDataSensitive())
                && BridgeRules.safe(String.valueOf(parent.getText()))
                && BridgeRules.safe(String.valueOf(parent.getContentDescription()))
                && BridgeRules.safe(String.valueOf(parent.getViewIdResourceName()));
    }
    static boolean click(AccessibilityNodeInfo node) {
        if (node.isClickable()) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        AccessibilityNodeInfo parent=node.getParent();
        int hops=0;
        while (parent!=null) {
            if (++hops>8) { parent.recycle(); break; }
            if (!allowedParent(node,parent)) { parent.recycle(); return false; }
            if (parent.isClickable()) {
                try { return parent.performAction(AccessibilityNodeInfo.ACTION_CLICK); }
                finally { parent.recycle(); }
            }
            AccessibilityNodeInfo next=parent.getParent();
            parent.recycle();
            parent=next;
        }
        return false;
    }
    static boolean ancestorClickable(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo parent=n.getParent();
        int hops=0;
        while (parent!=null) {
            if (++hops>8) { parent.recycle(); break; }
            if (!allowedParent(n,parent)) { parent.recycle(); return false; }
            boolean click=parent.isClickable();
            AccessibilityNodeInfo next=parent.getParent();
            parent.recycle();
            parent=next;
            if (click) {
                if (parent!=null) parent.recycle();
                return true;
            }
        }
        return false;
    }
    void finish() throws JSONException {
        if (nodes.isEmpty()) return;
        Rect screen=new Rect();
        nodes.get(0).getBoundsInScreen(screen);
        for (AccessibilityNodeInfo n: nodes) {
            Rect b=new Rect();
            n.getBoundsInScreen(b);
            screen.union(b);
        }
        int area=Math.max(1, screen.width()*screen.height());
        boolean[] drop=new boolean[nodes.size()];
        for (int i=0;i<nodes.size();i++) {
            Rect cover=new Rect();
            nodes.get(i).getBoundsInScreen(cover);
            if (!nodes.get(i).isClickable() || nodes.get(i).isScrollable()
                    || (long)cover.width()*cover.height() < (long)area*55/100) continue;
            for (int j=0;j<i;j++) {
                Rect inner=new Rect();
                nodes.get(j).getBoundsInScreen(inner);
                if (cover.contains(inner) && orders.get(i)>orders.get(j)) drop[j]=true;
            }
        }
        for (int i=0;i<nodes.size();i++) {
            if (drop[i]) continue;
            Rect a=new Rect();
            nodes.get(i).getBoundsInScreen(a);
            String label=rows.getJSONObject(i).optString("label");
            for (int j=i+1;j<nodes.size();j++) {
                if (drop[j] || label.isEmpty() || !anchors.get(i).equals(anchors.get(j)) || !label.equals(rows.getJSONObject(j).optString("label"))) continue;
                Rect b=new Rect();
                nodes.get(j).getBoundsInScreen(b);
                if (Rect.intersects(a,b) && Math.abs(a.centerX()-b.centerX())<24 && Math.abs(a.centerY()-b.centerY())<24)
                    drop[j]=true;
            }
        }
        JSONArray keptRows=new JSONArray();
        List<AccessibilityNodeInfo> keptNodes=new ArrayList<>();
        List<String> keptAnchors=new ArrayList<>();
        List<Integer> keptOrders=new ArrayList<>();
        for (int i=0;i<nodes.size();i++) {
            if (drop[i]) { nodes.get(i).recycle(); continue; }
            JSONObject row=rows.getJSONObject(i);
            row.put("id", keptNodes.size());
            keptRows.put(row);
            keptNodes.add(nodes.get(i));
            keptAnchors.add(anchors.get(i));
            keptOrders.add(orders.get(i));
        }
        while (rows.length()>0) rows.remove(0);
        for (int i=0;i<keptRows.length();i++) rows.put(keptRows.getJSONObject(i));
        nodes.clear(); nodes.addAll(keptNodes);
        anchors.clear(); anchors.addAll(keptAnchors);
        orders.clear(); orders.addAll(keptOrders);
    }

    static void walk(String target, BridgeScreen screen, AccessibilityNodeInfo n, int depth) throws Exception {
        if (n == null) return;
        try {
            if (depth>50 || ++screen.visited>2400 || screen.nodes.size()>=400
                    || n.isPassword() || (Build.VERSION.SDK_INT >= 34 && n.isAccessibilityDataSensitive()))
                throw new SecurityException();
            String pkg=String.valueOf(n.getPackageName());
            if (!target.contentEquals(pkg)) return;
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            boolean jdPage = "com.jingdong.app.mall".equals(target);
            if (jdPage) screen.jd.inspect(n,b,depth);
            if (n.isVisibleToUser() && !b.isEmpty() && b.left>=0 && b.top>=0 && (!n.isEditable() || search(n) || n.isEnabled() || (jdPage && screen.jd.validField(n)))) {
                CharSequence label = n.getText();
                if (label == null || label.length()==0) label = n.getContentDescription();
                if ((label==null || label.length()==0) && Build.VERSION.SDK_INT>=26) label = n.getHintText();
                if (BridgeRules.privateView(String.valueOf(label)) ||
                        BridgeRules.privateView(String.valueOf(n.getContentDescription()))) throw new SecurityException();
                boolean input = n.isEditable();
                String hint = Build.VERSION.SDK_INT>=26 ? String.valueOf(n.getHintText()) : "";
                String field = hint+" "+n.getContentDescription()+" "+n.getViewIdResourceName();
                if (input && BridgeRules.privateView(field)) throw new SecurityException();
                String text = input ? (search(n) ? "搜索框" : "输入框") : label==null ? "" : label.toString();
                if (BridgeRules.wheel(text) && text.contains("\n")) text="";
                if (text.isEmpty()) text=BridgeRules.closeLabel(String.valueOf(n.getViewIdResourceName()), n.getContentDescription()==null ? "" : n.getContentDescription().toString());
                screen.observeLabel(text);
                if (n.getContentDescription()!=null) screen.observeLabel(n.getContentDescription().toString());
                if (!text.isEmpty() || n.isClickable() || n.isScrollable() || input) {
                    boolean clickable = n.isClickable() || ancestorClickable(n);
                    boolean safe = !input && n.isEnabled() && BridgeRules.safe(text)
                            && BridgeRules.safe(String.valueOf(n.getContentDescription()))
                            && BridgeRules.safe(String.valueOf(n.getViewIdResourceName()))
                            && !BridgeRules.risk(text);
                    boolean fwd=false, bak=false;
                    if (n.isScrollable() && Build.VERSION.SDK_INT>=21) {
                        for (AccessibilityNodeInfo.AccessibilityAction action: n.getActionList()) {
                            if (action.getId()==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) fwd=true;
                            if (action.getId()==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) bak=true;
                        }
                    }
                    if (jdPage && input && screen.jd.validField(n)) screen.jd.field=screen.nodes.size();
                    JSONObject row=new JSONObject().put("id",screen.nodes.size())
                            .put("label",text.substring(0,Math.min(120,text.length())))
                            .put("box",new JSONArray(Arrays.asList(b.left,b.top,b.right,b.bottom)))
                            .put("click",safe && clickable && BridgeRules.meaningful(text))
                            .put("shop",screen.shopping && shopButton(n))
                            .put("search",input && n.isEnabled() && search(n))
                            .put("edit",input && n.isEnabled() && !n.isPassword() && BridgeRules.safe(field)
                                    && !field.matches("(?is).*(otp|passcode|credit.?card|pin.?code|cvv|security.?code|身份证|银行卡|口令|verification.?code|auth.?code).*"))
                            .put("longClick",safe && (n.isLongClickable() || n.isClickable()) && BridgeRules.meaningful(text))
                            .put("scroll",safe && n.isScrollable())
                            .put("canScrollForward",fwd).put("canScrollBackward",bak);
                    if (BridgeRules.risk(text) || BridgeRules.risk(String.valueOf(n.getContentDescription())) || (input && BridgeRules.risk(field)))
                        row.put("risk","payment");
                    screen.rows.put(row);
                    screen.anchors.add(anchor(n));
                    screen.nodes.add(AccessibilityNodeInfo.obtain(n));
                    screen.orders.add(Build.VERSION.SDK_INT>=24 ? n.getDrawingOrder() : screen.nodes.size());
                }
            }
            for (int i=0; i<n.getChildCount(); i++) walk(target,screen,n.getChild(i),depth+1);
            if (jdPage && depth==0 && !screen.checkout) screen.jd.decorate(screen);
            if (depth==0 && !jdPage) screen.finish();
        } finally { n.recycle(); }
    }
}
