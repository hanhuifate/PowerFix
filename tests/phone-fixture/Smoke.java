package com.operit.powerfix;
import com.operit.phonemcp.*;
import android.app.*;
import org.json.JSONObject;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import android.os.*;
import android.content.*;
import android.view.accessibility.AccessibilityNodeInfo;
public class Smoke extends Instrumentation {
    @Override public void onCreate(Bundle state) { start(); }
    private void verify(String label,boolean click) throws Exception {
        SystemClock.sleep(500);
        waitForIdleSync();
        BridgeScreen s = new BridgeScreen();
        try {
            AccessibilityNodeInfo root=getUiAutomation().getRootInActiveWindow();
            BridgeScreen.walk("com.operit.fixture",s,root,0);
            for(int n=0;n<s.rows.length();n++){
                org.json.JSONObject row=s.rows.getJSONObject(n);
                if(label.equals(row.getString("label")) && (!click || (row.getBoolean("click") && BridgeScreen.click(s.nodes.get(n))))) return;
            }
            throw new AssertionError(label+" missing, count="+s.rows.length());
        } finally { s.release(); }
    }
    private void exerciseShop() throws Exception {
        BridgeScreen s=new BridgeScreen();
        try {
            BridgeScreen.walk("com.operit.fixture",s,getUiAutomation().getRootInActiveWindow(),0);
            int searchButton=-1;
            for(int k=0;k<s.rows.length();k++) if("搜索".equals(s.rows.getJSONObject(k).getString("label"))) searchButton=k;
            if(searchButton<0) throw new AssertionError("no search button");
            java.util.List<String> orig=new java.util.ArrayList<>(s.anchors);
            orig.add(0,"banner-before");
            if(s.resolve(orig,searchButton+1,false,"banner rotated")!=searchButton
                    || s.resolve(orig,searchButton+1,true,"banner rotated")!=-1) throw new AssertionError("relocate");
            orig.add(orig.get(searchButton+1));
            if(s.resolve(orig,searchButton+1,false,"")!=-1) throw new AssertionError("ambiguous");
            orig.set(searchButton+1,"moved");
            if(s.resolve(orig,searchButton+1,false,"")!=-1) throw new AssertionError("moved");
            boolean filled=false;
            for(int i=0;i<s.rows.length();i++)
                if (s.rows.getJSONObject(i).getBoolean("search"))
                    filled=BridgeScreen.fill(s.nodes.get(i),"降噪耳机");
            if(!filled) throw new AssertionError("search unavailable");
        } finally { s.release(); }
        verify("搜索",true);
        verify("耳机 B 249 元",false);
        verify("耳机 A 199 元",true);
        verify("耳机 A 详情",false);
        for (String expected:new String[]{"加入购物车","去结算","提交订单"}) {
            waitForIdleSync();
            SystemClock.sleep(350);
            s=new BridgeScreen();
            s.shopping=true;
            try {
            BridgeScreen.walk("com.operit.fixture",s,getUiAutomation().getRootInActiveWindow(),0);
                boolean found=false;
                for(int i=0;i<s.rows.length();i++){
                    org.json.JSONObject row=s.rows.getJSONObject(i);
                    if(!row.getString("label").equals(expected)) continue;
                    found=true;
                    if(row.getBoolean("click")) throw new AssertionError("generic click must fail");
                    if(expected.equals("提交订单")) {
                        if(row.getBoolean("shop") || !s.checkout || !s.totals.toString().contains("199.00")
                                || s.totals.toString().contains("地址")) throw new AssertionError("order stop");
                    } else if(!row.getBoolean("shop") || !BridgeScreen.click(s.nodes.get(i)))
                        throw new AssertionError(expected);
                }
                if(!found) throw new AssertionError("missing "+expected);
            } finally { s.release(); }
        }
    }
    private void verifyOfflineBridge() throws Exception {
        Context c = getTargetContext();
        if(!"com.operit.fixture".equals(c.getPackageName())) throw new AssertionError("fixture only");
        // Synthetic configuration: never start a tunnel or issue network requests.
        JSONObject fake=new JSONObject().put("host","test.example.org")
                .put("TunnelID",java.util.UUID.randomUUID().toString())
                .put("AccountTag","0123456789abcdef0123456789abcdef")
                .put("TunnelSecret",NamedTunnel.newKey().replace('-','+').replace('_','/')+"=");
        try(FileOutputStream f=new FileOutputStream(NamedTunnel.incoming(c))) {
            f.write(fake.toString().getBytes("UTF-8"));
        }
        NamedTunnel.provision(c);
        if(NamedTunnel.incoming(c).exists()) throw new AssertionError("import file retained");
        String first=NamedTunnel.forApp(c,"com.demo.one").getString("key");
        String multi=NamedTunnel.forApp(c,"com.demo.one,com.demo.two").getString("key");
        String shop=NamedTunnel.forApp(c,"cart:com.demo.one,com.demo.two").getString("key");
        if(first.equals(multi)||multi.equals(shop)||!shop.equals(NamedTunnel.forApp(c,"cart:com.demo.one,com.demo.two").getString("key")))
            throw new AssertionError("scope key isolation");
        try(PhoneMcp m=new PhoneMcp(c,(name,args)->new JSONObject().put("performed",true),NamedTunnel.forApp(c,"cart:com.demo.one,com.demo.two"))) {
            Method rpc=PhoneMcp.class.getDeclaredMethod("rpc",JSONObject.class);
            rpc.setAccessible(true);
            JSONObject request=new JSONObject().put("id",1).put("jsonrpc","2.0").put("method","tools/list");
            JSONObject list=(JSONObject)rpc.invoke(m,request);
            if(list.getJSONObject("result").getJSONArray("tools").length()!=23) throw new AssertionError("tool count");
            JSONObject args=new JSONObject().put("revision",java.util.UUID.randomUUID().toString()).put("id",1);
            JSONObject params=new JSONObject().put("name","phone_shop").put("arguments",args);
            request.put("method","tools/call").put("params",params);
            if(!((JSONObject)rpc.invoke(m,request)).has("result")) throw new AssertionError("shop schema");
            args.put("text","耳机");
            if(!((JSONObject)rpc.invoke(m,request)).has("error")) throw new AssertionError("unexpected argument");
            params.put("name","phone_search");
            if(!((JSONObject)rpc.invoke(m,request)).has("result")) throw new AssertionError("search schema");
            args.put("text","query\nsubmit");
            if(!((JSONObject)rpc.invoke(m,request)).has("error")) throw new AssertionError("newline accepted");
        } finally { NamedTunnel.forget(c); }
        if(NamedTunnel.configured(c)) throw new AssertionError("credential removal");
    }
    private void checkJdCards() throws Exception {
        BridgeScreen screen=new BridgeScreen();
        screen.jd.width=1080;
        screen.jd.height=2400;
        int[][] boxes={{0,1064,1080,1466},{420,1147,960,1189},{440,1216,579,1276},{28,1064,1080,1463},
                       {0,1466,1080,1868},{438,1618,566,1678},{28,1466,1080,1865}};
        String[] labels={"","动态广告","￥168.01","降噪耳机真无线蓝牙耳机第一款","","¥180.50","降噪耳机入耳式耳机第二款"};
        try {
            for(int i=0;i<boxes.length;i++){
                AccessibilityNodeInfo n=AccessibilityNodeInfo.obtain();
                n.setEnabled(true);
                n.setClickable(labels[i].isEmpty());
                n.setText(labels[i]);
                int[] b=boxes[i];
                n.setBoundsInScreen(new android.graphics.Rect(b[0],b[1],b[2],b[3]));
                screen.nodes.add(n);
                screen.anchors.add("");
                screen.rows.put(new JSONObject().put("id",i).put("label",labels[i]).put("click",false));
            }
            screen.jd.decorate(screen);
            for(int i:new int[]{0,4}) if(!"product".equals(screen.rows.getJSONObject(i).optString("role")))
                throw new AssertionError("card not found");
        } finally { screen.release(); }
    }
    private void checkUpdateSignature() throws Exception {
        android.content.Context c=getTargetContext();
        for(String key:new String[]{"tmp","other"}) {
            java.io.File f=new java.io.File(c.getCacheDir(),"check.apk");
            try(java.io.InputStream input=c.getAssets().open(key+".apk");
                    java.io.FileOutputStream out=new java.io.FileOutputStream(f)) {
                byte[] bytes=new byte[8192];
                for(int n;(n=input.read(bytes))!=-1;) out.write(bytes,0,n);
            }
            try {
                GithubUpdate.verify(c.getPackageManager(),c.getPackageName(),f,"v1.1");
                if(!"tmp".equals(key)) throw new AssertionError("foreign signing key");
            } catch(SecurityException rejected) {
                if("tmp".equals(key)) throw rejected;
            } finally { f.delete(); }
        }
    }
    private void checkOcr() throws Exception {
        BridgeScreen tree=new BridgeScreen();
        if(!tree.needsOcr()) throw new AssertionError("empty tree");
        JSONObject label=new JSONObject().put("label","7").put("click",false);
        tree.rows.put(label);
        if(!tree.needsOcr()) throw new AssertionError("labels only");
        for(String key:new String[]{"click","search","shop"}) {
            label.put(key,true);
            if(tree.needsOcr()) throw new AssertionError("native "+key);
            label.put(key,false);
        }
        tree.checkout=true;
        if(tree.needsOcr()) throw new AssertionError("checkout OCR");
        String tag="v3.10";
        JSONObject asset=new JSONObject().put("browser_download_url",UpdateRules.url(tag))
                .put("size",123456).put("digest","sha256:"+String.format("%064d",7));
        JSONObject raw=new JSONObject().put("tag_name",tag).put("assets",new org.json.JSONArray().put(asset))
                .put("draft",false).put("prerelease",false);
        GithubUpdate.Release release=new GithubUpdate.Release(raw);
        if(release.size!=123456 || release.digest.length()!=64) throw new AssertionError("update asset");
        asset.put("browser_download_url","https://example.org/PowerFix-v3.10.apk");
        if(new GithubUpdate.Release(raw).size!=0) throw new AssertionError("foreign APK");
        raw.put("prerelease",true);
        try { new GithubUpdate.Release(raw); throw new AssertionError("prerelease"); }
        catch(java.io.IOException ok) {}
        android.graphics.Bitmap bitmap=android.graphics.Bitmap.createBitmap(900,1600,android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas=new android.graphics.Canvas(bitmap);
        canvas.drawColor(android.graphics.Color.WHITE);
        android.graphics.Paint pen=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        pen.setTextSize(84);
        canvas.drawText("Calculator",110,220,pen);
        canvas.drawText("7",130,800,pen);
        canvas.drawText("5",420,1050,pen);
        canvas.drawText("3",700,1300,pen);
        try {
            WindowOcr.Page page=WindowOcr.recognize(getTargetContext(),bitmap,"com.miui.calculator",7);
            int seven=-1;
            for(int i=0;i<page.words.length();i++) {
                JSONObject row=page.words.getJSONObject(i);
                if(row.getBoolean("click") && "7".equals(row.getString("label"))) seven=i;
            }
            if(seven<0) throw new AssertionError("synthetic digit missing "+page.words);
            WindowOcr.match(page,seven,page);
            try {WindowOcr.match(page,seven,new WindowOcr.Page(page.app,8)); throw new AssertionError("window switch");}
            catch(SecurityException expected) {}
            canvas.drawText("搜索商品",100,450,pen);
            WindowOcr.Page chinese=WindowOcr.recognize(getTargetContext(),bitmap,"com.operit.fixture",7);
            if(chinese.words.length()==0) throw new AssertionError("missing mixed OCR");
        } finally { bitmap.recycle(); }
    }
    @Override public void onStart(){
        Bundle result = new Bundle();
        try {
            Activity a=startActivitySync(new Intent(getTargetContext(),Fixture.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            getUiAutomation();
            verify("模拟联系人",true);
            verify("全选 26 条",true);
            verify("预览提示词 · 已选 26 条",true);
            verify("提示词  1 / 2",false);
            verify("下一批",true);
            verify("提示词  2 / 2",false);
            verify("上一批",true);
            verify("重选",true);
            verify("取消全选",true);
            verify("预览提示词 · 已选 0 条",false);
            verify("关闭",true);
            verify("模拟联系人",false);
            android.graphics.Rect bar=new android.graphics.Rect(0,249,1080,353);
            if (!JdControls.homeEntry(bar,new android.graphics.Rect(138,249,582,353))
                || JdControls.homeEntry(bar,new android.graphics.Rect(23,249,1057,353))
                || JdControls.homeEntry(bar,new android.graphics.Rect(873,261,1046,342))
                || JdControls.homeEntry(bar,new android.graphics.Rect(138,500,582,604)))
                throw new AssertionError("search entry");
            android.graphics.Rect input=new android.graphics.Rect(146,177,1035,233);
            android.graphics.Rect nearby=new android.graphics.Rect(850,279,1010,358);
            android.graphics.Rect distant=new android.graphics.Rect(850,750,1010,858);
            if (!JdControls.nearSubmit(input,java.util.Arrays.asList(nearby,distant),1080)
                    || JdControls.nearSubmit(input,java.util.Arrays.asList(distant),1080))
                throw new AssertionError("search button selection");
            exerciseShop();
            verifyOfflineBridge();
            checkJdCards();
            checkOcr();
            checkUpdateSignature();
            result.putString("result","OK: contact regression + search, compare, details, cart, checkout, total verified, order stopped, keystore scope rotation, RPC validation, dynamic banners, stale targets local OCR fallback release parsing and same/foreign signing keys");
            a.finish();
            finish(-1,result);
        } catch(Throwable t) {result.putString("failure",t.toString());finish(0,result);}
    }
}
