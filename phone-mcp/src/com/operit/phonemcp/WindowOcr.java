package com.operit.phonemcp;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import com.googlecode.tesseract.android.*;
import java.io.*;
import java.util.*;
import org.json.*;

/** Android 14+ single-window OCR. Never capture the display, store an image or send pixels. */
final class WindowOcr {
    static final class Page {
        final String app, revision=UUID.randomUUID().toString();
        final int window;
        final long time=SystemClock.elapsedRealtime();
        final List<Rect> boxes=new ArrayList<>();
        final JSONArray words=new JSONArray();
        Page(String app,int window) { this.app=app; this.window=window; }
        JSONObject answer() throws JSONException {
            return new JSONObject().put("app",app).put("revision",revision).put("words",words);
        }
    }
    private static void data(Context c,String name) throws IOException {
        String path="tessdata/"+name+".traineddata";
        File dest=new File(c.getNoBackupFilesDir(),path);
        if(dest.isFile() && dest.length()>0) return;
        dest.getParentFile().mkdirs();
        File tmp=new File(dest.getPath()+".part");
        try(InputStream in=c.getAssets().open(path); FileOutputStream out=new FileOutputStream(tmp)) {
            byte[] buffer=new byte[65536];
            for(int n;(n=in.read(buffer))!=-1;) out.write(buffer,0,n);
        }
        if(!tmp.renameTo(dest)) throw new IOException();
    }
    private static TessBaseAPI engApi, mixedApi;
    private static synchronized TessBaseAPI engine(Context c, boolean calc) throws Exception {
        data(c,"eng");
        if(!calc) data(c,"chi_sim");
        TessBaseAPI api = calc ? engApi : mixedApi;
        if (api!=null) return api;
        api = new TessBaseAPI();
        if (!api.init(c.getNoBackupFilesDir().getAbsolutePath(),calc?"eng":"chi_sim+eng",1)) {
            api.recycle();
            throw new IOException("init");
        }
        if (calc) engApi=api; else mixedApi=api;
        return api;
    }
    static synchronized void release() {
        if (engApi!=null) { engApi.recycle(); engApi=null; }
        if (mixedApi!=null) { mixedApi.recycle(); mixedApi=null; }
    }
    static synchronized Page recognize(Context c,Bitmap image,String app,int window) throws Exception {
        boolean calc="com.miui.calculator".equals(app);
        Page page=new Page(app,window);
        TessBaseAPI api=engine(c,calc);
        try {
            return recognizeWith(api,image,page,calc);
        } finally {
            if (calc) api.setVariable("tessedit_char_whitelist","");
            api.clear();
        }
    }
    private static Page recognizeWith(TessBaseAPI api,Bitmap image,Page page,boolean calc) throws Exception {
        api.setPageSegMode(11);
        api.setImage(image);
        String all=api.getUTF8Text();
        String normalizedAll=BridgeRules.withoutSales(all);
        if (all==null || BridgeRules.privateView(all) || BridgeRules.checkout(all)
                || BridgeRules.privateView(normalizedAll) || BridgeRules.checkout(normalizedAll)
                || normalizedAll.matches("(?is).*(密码|验证码|收货地址|立即付款|确认付款|去付款|请他人付款|银行卡|账号登录|短信验证|password|verificationcode|payment).*"))
            throw new SecurityException();
        ResultIterator it=api.getResultIterator();
        if(it!=null) try {
            it.begin();
            do {
                String word=it.getUTF8Text(3);
                if(word==null || word.trim().isEmpty() || it.confidence(3)<40) continue;
                add(page,word.trim(),it.getBoundingRect(3),it.confidence(3),calc);
            } while(page.words.length()<120 && it.next(3));
        } finally {it.delete();}
        if(calc) calculatorDigits(api,image,page);
        boolean payment=BridgeRules.risk(all);
        for(int i=0;i<page.words.length();i++){
            JSONObject row=page.words.getJSONObject(i);
            String label=row.optString("label").replace(" ","");
            Rect b=page.boxes.get(i);
            if(Scope.exit(label) && b.centerY()<image.getHeight()/4
                    && (b.centerX()<image.getWidth()/4 || b.centerX()>image.getWidth()*3/4))
                row.put("cornerExit",true);
            if(BridgeRules.risk(label) || (payment && !Scope.exit(label)
                    && label.matches(".*(领取|详情|去完成|去看看|去添加|打开|跳转|奖励|立即|最高).*")))
                row.put("risk","payment");
        }
        return page;
    }
    // Sparse text mode sometimes misses isolated digits. Recognize individual connected
    // components too. The boxes come from the image, never from fixed keypad coordinates.
    private static void calculatorDigits(TessBaseAPI api,Bitmap image,Page page) throws Exception {
        int w=image.getWidth(),h=image.getHeight();
        if ((long)w*h>6000000) return;
        int[] row=new int[w];
        boolean[] ink=new boolean[w*h];
        int[] queue=new int[Math.max(1,w*h/24)];
        for(int y=h/3;y<h-h/24;y++){
            image.getPixels(row,0,w,0,y,w,1);
            for(int x=1;x<w-1;x++){
                int color=row[x],r=Color.red(color),g=Color.green(color),b=Color.blue(color);
                ink[y*w+x]=(Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b))<38) &&
                        Math.abs(g-Color.green(row[0]))>120;
            }
        }
        api.setPageSegMode(10);
        api.setVariable("tessedit_char_whitelist","0123456789");
        int attempts=0;
        for(int i=w;i<ink.length-w && attempts<28 && page.words.length()<120;i++) {
            if(!ink[i]) continue;
            int start=0,end=1;
            queue[0]=i;ink[i]=false;
            Rect b=new Rect(i%w,i/w,i%w+1,i/w+1);
            while(start<end) {
                int j=queue[start++];
                b.union(j%w,j/w);
                for(int d=0;d<4;d++) {
                    int k=j+(d==0?1:d==1?-1:d==2?w:-w);
                    if(k>0 && k<ink.length && ink[k] && end<queue.length) {ink[k]=false;queue[end++]=k;}
                }
            }
            if(b.height()<w/32 || b.height()>w/8 || b.width()<w/90 || b.width()>w/9 || b.width()>b.height()*1.1) continue;
            attempts++;
            int pad=Math.max(8,b.height()/4);
            Bitmap glyph=Bitmap.createBitmap(b.width()+2*pad,b.height()+2*pad,Bitmap.Config.ARGB_8888);
            try {
                glyph.eraseColor(Color.WHITE);
                for(int q=0;q<end;q++) glyph.setPixel(queue[q]%w-b.left+pad,queue[q]/w-b.top+pad,Color.BLACK);
                api.setImage(glyph);
                String digit=api.getUTF8Text();
                if(digit!=null && digit.trim().matches("[0-9]")) add(page,digit.trim(),b,api.meanConfidence(),true);
            } finally {glyph.recycle();}
        }
    }
    private static void add(Page p,String label,Rect b,float confidence,boolean calc) throws JSONException {
        if (b==null || b.isEmpty() || confidence<40 || p.words.length()>=120) return;
        for(int i=0;i<p.boxes.size();i++) if(p.boxes.get(i).contains(b.centerX(),b.centerY())) return;
        boolean allow=calc ? confidence>=65 && label.matches("[0-9]")
                : confidence>=70 && label.length()<=24 && BridgeRules.safe(label)
                    && !BridgeRules.checkout(label) && !BridgeRules.privateView(label);
        p.words.put(new JSONObject().put("id",p.boxes.size()).put("label",label.substring(0,Math.min(label.length(),64)))
                .put("box",new JSONArray(Arrays.asList(b.left,b.top,b.right,b.bottom))).put("click",allow).put("confidence",(int)confidence));
        p.boxes.add(b);
    }
    static void detectClose(Page page,Bitmap image,boolean promo) throws JSONException {
        int w=image.getWidth(),h=image.getHeight();
        if (!promo && !page.words.toString().contains("免费选一件")) return;
        if ((long)w*h>6000000 || w>h) return;
        byte[] gray=new byte[w*h];
        int[] line=new int[w];
        for(int y=0;y<h;y++) {
            image.getPixels(line,0,w,0,y,w,1);
            for(int x=0;x<w;x++) gray[y*w+x]=(byte)((Color.red(line[x])+2*Color.green(line[x])+Color.blue(line[x]))/4);
        }
        int[] point=CloseGlyph.find(gray,w,h);
        if(point==null) return;
        int x=point[0],y=point[1],r=point[2];
        for(int i=0;i<page.boxes.size();i++) {
            if(page.boxes.get(i).contains(x,y) && !page.words.getJSONObject(i).optString("label").matches("[xX×✕]")) return;
        }
        Rect box=new Rect(x-r,y-r,x+r+1,y+r+1);
        page.boxes.clear();
        while(page.words.length()>0) page.words.remove(page.words.length()-1);
        add(page,"关闭活动弹窗",box,100,false);
        page.words.getJSONObject(0).put("role","close_icon").put("cornerExit",true);
    }
    static Rect match(Page original,int id,Page now) throws Exception {
        if (id<0 || id>=original.boxes.size() || original.window!=now.window || !original.app.equals(now.app)
                || SystemClock.elapsedRealtime()-original.time>90000) throw new SecurityException();
        JSONObject old=original.words.getJSONObject(id);
        if(!old.getBoolean("click")) throw new SecurityException();
        for(int i=0;i<now.boxes.size();i++) {
            JSONObject candidate=now.words.getJSONObject(i);
            if(candidate.getBoolean("click") && old.getString("label").equals(candidate.getString("label"))
                    && original.boxes.get(id).equals(now.boxes.get(i))) return now.boxes.get(i);
        }
        throw new SecurityException();
    }
}
