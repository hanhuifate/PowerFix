package com.operit.phonemcp;

import android.graphics.Rect;
import android.os.Build;
import android.view.accessibility.AccessibilityNodeInfo;
import org.json.*;
import java.util.*;

final class BridgeScreen {
    final JSONArray rows = new JSONArray();
    JSONArray compact() throws JSONException {
        JSONArray result=new JSONArray();
        for(int i=0;i<rows.length();i++) {
            JSONObject row=rows.getJSONObject(i), copy=new JSONObject();
            if(row.optString("label").trim().isEmpty() && !row.optBoolean("scroll")
                    && !row.optBoolean("click") && !row.optBoolean("edit") && !row.optBoolean("longClick") && !row.optBoolean("shop") && !row.has("risk")) continue;
            for(Iterator<String> keys=row.keys();keys.hasNext();) {
                String key=keys.next();
                Object value=row.get(key);
                if(!Boolean.FALSE.equals(value)) copy.put(key,value);
            }
            result.put(copy);
        }
        return result;
    }
    boolean sensitiveGesture, promo;
    final JdControls jd = new JdControls();
    final TaobaoControls tb = new TaobaoControls();
    int screenW, screenH;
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
    final List<Scope> scopes=new ArrayList<>();
    final List<Integer> orders = new ArrayList<>();
    int visited, window;
    String app;
    boolean shopping, checkout, loading;
    final JSONArray exitHints=new JSONArray();
    boolean adWithoutClose()throws JSONException{
        boolean ad=promo;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            String label=row.optString("label");
            if(label.matches("(?i)关闭(广告)?|close|[×✕✖X]") && row.optBoolean("click"))return false;
            if(label.matches("(?s).*(广告|已成功领取|秒后可领取|[0-9]+s后|领取额外奖励).*")
                    || "action_bar_view".equals(row.optString("viewId")))ad=true;
        }
        return ad;
    }
    // Only forward amounts with an explicit total label, never names or shipping addresses.
    final JSONArray totals = new JSONArray();
    private static final java.util.regex.Pattern TOTAL = java.util.regex.Pattern.compile(
            "(?:实付|合计|应付金额|到手价|total)\\s*[:：]?\\s*[¥￥$]?\\s*[0-9]{1,7}(?:\\.[0-9]{1,2})?(?![0-9])",java.util.regex.Pattern.CASE_INSENSITIVE);
    void observeLabel(String label) {
        checkout |= BridgeRules.checkout(label);
        promo |= label.contains("免费选一件") || label.contains("免费选1件") || label.contains("免费任选一件");

        sensitiveGesture |= label.matches("(?is).*(输入密码|登录验证|请输入验证码|安全验证|滑动验证|滑块验证|滑动支付|确认转账|确认扣款|滑动确认|slide to (pay|confirm)|sign in to continue).*");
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
        return !actionable || (unlabeled && (rows.length()<4 || rows.toString().matches("(?s).*(开启通知|推送通知|消息推送|选择应用|应用双开).*")));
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

    boolean isLargeContainer(Rect b, AccessibilityNodeInfo n, String viewId) {
        if (n.isEditable() || n.isPassword() || shopButton(n)) return false;
        if (BridgeRules.isLayoutContainerId(viewId)) return true;
        if (screenW <= 0 || screenH <= 0) return false;
        long area = (long) b.width() * b.height();
        long full = Math.max(1L, (long) screenW * screenH);
        if (n.isScrollable() && area >= full * 25L / 100L) return true;
        return area >= full * 45L / 100L;
    }

    // Reject a touch through another control (e.g. a checkout button on a product card).
    boolean paymentAt(int x,int y)throws JSONException{
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if(!row.has("risk"))continue;
            Rect box=new Rect();
            nodes.get(i).getBoundsInScreen(box);
            if(isLargeContainer(box,nodes.get(i),row.optString("viewId","")))continue;
            JSONArray b=row.getJSONArray("box");
            if(x>=b.getInt(0) && y>=b.getInt(1) && x<b.getInt(2) && y<b.getInt(3))return true;
        }
        return false;
    }
    boolean clearPoint(int id,int x,int y) {
        Rect targetBox = new Rect();
        nodes.get(id).getBoundsInScreen(targetBox);
        Rect bounds = new Rect();
        for(int i=0;i<nodes.size();i++) {
            if(i==id) continue;
            AccessibilityNodeInfo n=nodes.get(i);
            n.getBoundsInScreen(bounds);
            if (!bounds.contains(x,y)) continue;
            JSONObject row = rows.optJSONObject(i);
            boolean enclosing = bounds.contains(targetBox) && !bounds.equals(targetBox);
            boolean enclosed = targetBox.contains(bounds) && !bounds.equals(targetBox);
            boolean realRisk = (row != null && (row.has("risk") || row.optBoolean("shop")))
                    || n.isEditable() || n.isPassword() || shopButton(n)
                    || BridgeRules.checkout(String.valueOf(n.getText()))
                    || BridgeRules.checkout(String.valueOf(n.getContentDescription()))
                    || BridgeRules.risk(String.valueOf(n.getText()))
                    || BridgeRules.risk(String.valueOf(n.getContentDescription()));
            if (realRisk) {
                boolean harmlessLayout = enclosing && !n.isEditable() && !n.isPassword() && !shopButton(n)
                        && (row == null || (!row.has("risk") && !row.optBoolean("shop")))
                        && isLargeContainer(bounds, n, String.valueOf(n.getViewIdResourceName()));
                if (!harmlessLayout) return false;
            }
            if (enclosing) continue;
            if (enclosed) {
                String txt = String.valueOf(n.getText());
                String desc = String.valueOf(n.getContentDescription());
                boolean isTaobaoProduct = "com.taobao.taobao".equals(app)
                        && rows.optJSONObject(id) != null && "product".equals(rows.optJSONObject(id).optString("role"));
                boolean safeText = isTaobaoProduct
                        ? ((txt.isEmpty() || "null".equals(txt) || BridgeRules.safeProductCard(txt))
                           && (desc.isEmpty() || "null".equals(desc) || BridgeRules.safeProductCard(desc)))
                        : (BridgeRules.safe(txt) && BridgeRules.safe(desc));
                if (!safeText) return false;
                if (n.isClickable() && (long) bounds.width() * bounds.height() < (long) targetBox.width() * targetBox.height() * 60L / 100L)
                    return false;
                continue;
            }
            if (n.isClickable() || n.isEditable()
                    || !BridgeRules.safe(String.valueOf(n.getText()))
                    || !BridgeRules.safe(String.valueOf(n.getContentDescription()))) return false;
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
        String pText = parent.getText()==null ? "" : parent.getText().toString();
        String pDesc = parent.getContentDescription()==null ? "" : parent.getContentDescription().toString();
        boolean tb = "com.taobao.taobao".equals(String.valueOf(child.getPackageName()));
        boolean textOk = pText.isEmpty() || (tb ? BridgeRules.safeProductCard(pText) : BridgeRules.safe(pText));
        boolean descOk = pDesc.isEmpty() || (tb ? BridgeRules.safeProductCard(pDesc) : BridgeRules.safe(pDesc));
        return child.getWindowId()==parent.getWindowId() && child.getPackageName()!=null
                && child.getPackageName().equals(parent.getPackageName()) && parent.isVisibleToUser()
                && parent.isEnabled() && !parent.isPassword() && !parent.isEditable()
                && (Build.VERSION.SDK_INT<34 || !parent.isAccessibilityDataSensitive())
                && textOk && descOk
                && BridgeRules.safeViewId(String.valueOf(parent.getViewIdResourceName()));
    }
    private static boolean isOversizedParent(Rect childBox, Rect parentBox) {
        if (childBox.isEmpty() || parentBox.isEmpty()) return false;
        long pArea = (long) parentBox.width() * parentBox.height();
        long cArea = Math.max(1L, (long) childBox.width() * childBox.height());
        return pArea > 900_000L && pArea > cArea * 36L;
    }
    static boolean click(AccessibilityNodeInfo node) {
        if (node.isClickable()) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        Rect childBox = new Rect();
        node.getBoundsInScreen(childBox);
        AccessibilityNodeInfo parent=node.getParent();
        int hops=0;
        while (parent!=null) {
            if (++hops>14) { parent.recycle(); break; }
            if (!allowedParent(node,parent)) { parent.recycle(); return false; }
            if (parent.isClickable() && !parent.isScrollable()) {
                Rect pb = new Rect();
                parent.getBoundsInScreen(pb);
                if (!isOversizedParent(childBox, pb)) {
                    try { return parent.performAction(AccessibilityNodeInfo.ACTION_CLICK); }
                    finally { parent.recycle(); }
                }
            }
            AccessibilityNodeInfo next=parent.getParent();
            parent.recycle();
            parent=next;
        }
        return false;
    }
    static boolean ancestorClickable(AccessibilityNodeInfo n) {
        Rect childBox = new Rect();
        n.getBoundsInScreen(childBox);
        AccessibilityNodeInfo parent=n.getParent();
        int hops=0;
        while (parent!=null) {
            if (++hops>14) { parent.recycle(); break; }
            if (!allowedParent(n,parent)) { parent.recycle(); return false; }
            boolean click=parent.isClickable() && !parent.isScrollable();
            if (click) {
                Rect pb = new Rect();
                parent.getBoundsInScreen(pb);
                if (isOversizedParent(childBox, pb)) click = false;
            }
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
    void markRisk(long area) throws JSONException {
        List<Integer> sources=new ArrayList<>();
        for(int i=0;i<rows.length();i++) if(rows.getJSONObject(i).has("risk")) sources.add(i);
        // Only original evidence can spread. A marked parent never becomes a second source.
        Rect box=new Rect();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i);
            if(Scope.exit(row.optString("label")) || row.has("risk"))continue;
            AccessibilityNodeInfo node=nodes.get(i);
            node.getBoundsInScreen(box);
            if(isLargeContainer(box,node,row.optString("viewId","")))continue;
            if(!(node.isClickable() || row.optBoolean("click") || row.optBoolean("longClick") || row.optBoolean("shop")))continue;
            for(int k:sources){
                // Do not spread payment risk laterally between unrelated clickable icons/buttons in a non-panel grid (e.g. home icon bar).
                if(nodes.get(k).isClickable() && node.isClickable() && scopes.get(k).overlap(scopes.get(i))==0){
                    Scope common=scopes.get(k).common(scopes.get(i));
                    if(common==null || !common.panel)continue;
                }
                if(scopes.get(k).related(scopes.get(i),area) || adAction(k,i)){
                    row.put("risk","payment").put("riskReason","related_payment_control");
                    break;
                }
            }
        }
    }
    // Some ad SDKs put their CTA and payment copy in separate full-window branches.
    // Never cross a collection boundary or generalize this exception to list labels.
    boolean adAction(int source,int action)throws JSONException{
        Scope a=scopes.get(action),b=scopes.get(source);
        JSONObject row=rows.getJSONObject(action);
        boolean bar="action_bar_view".equals(row.optString("viewId"));
        if(!bar && !row.optString("label").matches("领取额外奖励|立即领取|看详情"))return false;
        for(Scope p=a;p!=null;p=p.parent)if(p.list)return false;
        for(Scope p=b;p!=null;p=p.parent)if(p.list)return false;
        if(!bar && !"领取额外奖励".equals(row.optString("label"))){
            boolean inBar=false;
            for(int i=0;i<rows.length();i++)if("action_bar_view".equals(rows.getJSONObject(i).optString("viewId"))
                    && scopes.get(i).overlap(a)*2>=a.area()){inBar=true;break;}
            if(!inBar)return false;
        }
        return rows.getJSONObject(source).optString("label").matches("(?s).*(支付宝|并付费|付钱|扣款|下单|1分钱|0[.]01元).*");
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
        Scope root=scopes.get(0);
        while(root.parent!=null)root=root.parent;
        long area=Math.max(root.area(),Math.max(1,(long)screen.width()*screen.height()));
        markRisk(area);
        boolean[] drop=new boolean[nodes.size()];
        for(int i=0;i<nodes.size();i++){
            JSONObject row=rows.getJSONObject(i);
            String label=row.optString("label");
            Scope a=scopes.get(i);
            if(label.isEmpty() || label.matches("[a-zA-Z0-9]+(_[a-zA-Z0-9]+)+")){
                if(!label.isEmpty() && !row.has("viewId"))row.put("viewId",label);
                String id=row.optString("viewId");
                String semantic=BridgeRules.closeLabel(id,"");
                for(int k=i+1;k<nodes.size() && semantic.isEmpty();k++){
                    if(a.common(scopes.get(k))!=a)break;
                    JSONObject child=rows.getJSONObject(k);
                    String value=child.optString("label");
                    if(!child.optBoolean("edit") && !value.contains("_") && BridgeRules.meaningful(value))semantic=value;
                }
                if(Scope.exit(semantic) && row.has("riskReason") && !BridgeRules.risk(id) && !BridgeRules.risk(String.valueOf(nodes.get(i).getContentDescription()))){
                    boolean sameBox=false;
                    for(int k=i+1;k<nodes.size() && a.common(scopes.get(k))==a;k++)
                        if(Scope.exit(rows.getJSONObject(k).optString("label")) && a.overlap(scopes.get(k))==a.area())sameBox=true;
                    if(sameBox){row.remove("risk");row.remove("riskReason");}
                }
                if(semantic.isEmpty() && id.endsWith("privacy_view"))semantic="隐私说明";
                if(semantic.isEmpty() && id.endsWith("action_bar_view"))semantic="广告操作";
                row.put("label",semantic);
                if(!BridgeRules.safe(semantic) || BridgeRules.risk(semantic))row.put("click",false).put("longClick",false);
                label=semantic;
            }
            if(label.matches(".*(已成功领取.*金币|已完成|已领取.*金币).*"))row.put("exitCandidate",true);
            Long value=Scope.reward(label);
            if(value!=null)row.put("rewardValue",value);
            if(i>=2 && label.matches("[0-9]+") && ".".equals(rows.getJSONObject(i-1).optString("label"))){
                JSONObject first=rows.getJSONObject(i-2);
                Scope left=scopes.get(i-2),dot=scopes.get(i-1);
                if(first.optString("label").matches("[0-9]+") && left.adjacent(dot) && dot.adjacent(a)
                        && !nodes.get(i-2).isClickable() && !nodes.get(i-1).isClickable() && !nodes.get(i).isClickable()){
                    first.put("label",first.getString("label")+"."+label).put("box",new JSONArray(Arrays.asList(left.l,Math.min(left.t,a.t),a.r,Math.max(left.b,a.b))));
                    first.remove("rewardValue");
                    first.put("click",false).put("longClick",false);
                    drop[i-1]=drop[i]=true;
                }
            }
        }
        for(int i=0;i<nodes.size();i++){
            if(drop[i])continue;
            Scope a=scopes.get(i);
            JSONObject row=rows.getJSONObject(i);
            String label=row.optString("label");
            for(int k=i+1;k<nodes.size();k++){
                if(drop[k])continue;
                Scope b=scopes.get(k);
                long overlap=a.overlap(b);
                if(overlap==0)continue;
                JSONObject other=rows.getJSONObject(k);
                boolean same=!label.isEmpty() && label.equals(other.optString("label"));
                if(same && a.common(b)==a && overlap==a.area() && overlap==b.area()
                        && row.optBoolean("click") && other.optBoolean("click")
                        && !row.optBoolean("scroll") && !other.optBoolean("scroll")){
                    if(other.has("risk"))row.put("risk","payment");
                    drop[k]=true;
                }else if(same && overlap*10>=8*Math.min(a.area(),b.area()) && (a.above(b)||b.above(a))){
                    if(a.above(b))drop[k]=true;
                    else{drop[i]=true;break;}
                }else if(same && anchors.get(i).equals(anchors.get(k)))drop[k]=true;
                else if(b.above(a) && overlap==a.area() && nodes.get(k).isClickable() && !nodes.get(k).isScrollable()
                        && b.area()*100>=area*55){drop[i]=true;break;}
            }
        }
        Map<String,Integer> counts=new HashMap<>();
        List<Scope> keptScopes=new ArrayList<>();
        JSONArray keptRows=new JSONArray();
        List<AccessibilityNodeInfo> keptNodes=new ArrayList<>();
        List<String> keptAnchors=new ArrayList<>();
        List<Integer> keptOrders=new ArrayList<>();
        for (int i=0;i<nodes.size();i++) {
            if (drop[i]) { nodes.get(i).recycle(); continue; }
            JSONObject row=rows.getJSONObject(i);
            row.put("id", keptNodes.size());
            keptScopes.add(scopes.get(i));
            if(row.optBoolean("click"))counts.merge(row.optString("label"),1,Integer::sum);
            keptRows.put(row);
            keptNodes.add(nodes.get(i));
            keptAnchors.add(anchors.get(i));
            keptOrders.add(orders.get(i));
        }
        Map<String,Integer> ordinals=new HashMap<>();
        for(int i=0;i<keptRows.length();i++){
            JSONObject row=keptRows.getJSONObject(i);
            Scope a=keptScopes.get(i);
            if(!row.optBoolean("click"))continue;
            String label=row.optString("label");
            if(counts.getOrDefault(label,0)>1){
                int index=ordinals.merge(label,1,Integer::sum);
                row.put("parentLabel",label+" #"+index);
            }
            long covered=0;
            for(int k=0;k<keptRows.length();k++){
                Scope b=keptScopes.get(k);
                if(k==i || !keptNodes.get(k).isClickable() || keptNodes.get(k).isScrollable())continue;
                long overlap=a.overlap(b);
                if(overlap>covered && b.above(a)){
                    covered=overlap;
                    row.put("occludedBy",k).put("coveredFraction",overlap/(double)a.area());
                }
            }
        }
        scopes.clear(); scopes.addAll(keptScopes);
        while (rows.length()>0) rows.remove(0);
        for (int i=0;i<keptRows.length();i++) rows.put(keptRows.getJSONObject(i));
        nodes.clear(); nodes.addAll(keptNodes);
        anchors.clear(); anchors.addAll(keptAnchors);
        orders.clear(); orders.addAll(keptOrders);
    }

    static void walk(String target, BridgeScreen screen, AccessibilityNodeInfo n, int depth) throws Exception {
        walk(target,screen,n,depth,null);
    }
    private static void walk(String target,BridgeScreen screen,AccessibilityNodeInfo n,int depth,Scope parent) throws Exception {
        if (n == null) return;
        try {
            if (depth>50 || ++screen.visited>2400 || screen.nodes.size()>=400
                    || n.isPassword() || (Build.VERSION.SDK_INT >= 34 && n.isAccessibilityDataSensitive()))
                throw new SecurityException();
            String pkg=String.valueOf(n.getPackageName());
            if (!target.contentEquals(pkg)) return;
            Rect b = new Rect();
            n.getBoundsInScreen(b);
            if (depth==0) { screen.screenW = b.width(); screen.screenH = b.height(); }
            String view=Objects.toString(n.getViewIdResourceName(),"");
            view=view.substring(view.lastIndexOf('/')+1);
            Scope path=new Scope(parent,b.left,b.top,b.right,b.bottom,n.getDrawingOrder(),
                    n.isScrollable(),view+" "+n.getClassName());
            boolean jdPage = "com.jingdong.app.mall".equals(target);
            boolean tbPage = "com.taobao.taobao".equals(target);
            if (jdPage) screen.jd.inspect(n,b,depth);
            if (tbPage) screen.tb.inspect(n,b,depth);
            if(n.isVisibleToUser() && String.valueOf(n.getClassName()).endsWith("ProgressBar"))screen.loading=true;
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
                if("close_view".equalsIgnoreCase(text)){
                    if(view.isEmpty())view=text;
                    text="关闭";
                }
                if (text.isEmpty()) text=BridgeRules.closeLabel(String.valueOf(n.getViewIdResourceName()), n.getContentDescription()==null ? "" : n.getContentDescription().toString());
                if(text.matches("加载中[.…。]*|请稍候[.…。]*|Loading[.]*"))screen.loading=true;
                if("close_view".equalsIgnoreCase(text))text="关闭";
                if(text.isEmpty() && view.matches("action_bar_view|neo_bottom_privacy_view"))text=view;
                screen.observeLabel(text);
                if (n.getContentDescription()!=null) screen.observeLabel(n.getContentDescription().toString());
                if (!text.isEmpty() || n.isClickable() || n.isScrollable() || input) {
                    String descStr = n.getContentDescription()==null ? "" : n.getContentDescription().toString();
                    String viewIdStr = String.valueOf(n.getViewIdResourceName());
                    boolean largeLayout = screen.isLargeContainer(b, n, viewIdStr);
                    boolean risky = !largeLayout && (BridgeRules.risk(text) || BridgeRules.risk(descStr)
                            || (input && BridgeRules.risk(field)) || !BridgeRules.safeViewId(view));
                    boolean clickable = n.isClickable() || ancestorClickable(n);
                    boolean safe = !input && n.isEnabled() && BridgeRules.safe(text)
                            && BridgeRules.safe(descStr)
                            && BridgeRules.safeViewId(viewIdStr)
                            && !risky;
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
                    if (risky) row.put("risk","payment");
                    if (!view.isEmpty()) row.put("viewId",view);
                    if (tbPage && row.optBoolean("click") && !row.has("risk")
                            && text.length()>6 && !row.optBoolean("shop")
                            && text.matches("(?s).*(?:[¥￥] *[0-9]|[0-9]+(?:[.][0-9]+)?元).*")
                            && (text.contains("人付款") || text.contains("已售") || text.contains("热销")))
                        row.put("role","product");
                    screen.scopes.add(path);
                    screen.rows.put(row);
                    screen.anchors.add(anchor(n));
                    screen.nodes.add(AccessibilityNodeInfo.obtain(n));
                    screen.orders.add(Build.VERSION.SDK_INT>=24 ? n.getDrawingOrder() : screen.nodes.size());
                }
            }
            for (int i=0; i<n.getChildCount(); i++) walk(target,screen,n.getChild(i),depth+1,path);
            if (jdPage && depth==0 && !screen.checkout) { screen.markRisk(path.area()); screen.jd.decorate(screen); }
            if (depth==0 && !jdPage) {
                screen.finish();
                if (tbPage && !screen.checkout) screen.tb.decorate(screen);
            }
        } finally { n.recycle(); }
    }
}
