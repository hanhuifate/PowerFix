package com.operit.powerfix;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.*;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.*;
import java.io.*;
import java.net.URI;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import org.json.*;

/** User-initiated stable updates. No account, scheduled checks or silent installs. */
final class GithubUpdate {
    private final Activity a;
    private final PowerFixUi ui;
    private final TextView status;
    private final Button button;
    private final String local;
    private volatile boolean closed;
    private volatile HttpsURLConnection connection;
    private AlertDialog dialog;
    private String ready;

    GithubUpdate(Activity a,PowerFixUi ui,LinearLayout header,LinearLayout page) {
        this.a=a;
        this.ui=ui;
        try { local=a.getPackageManager().getPackageInfo(a.getPackageName(),0).versionName; }
        catch(PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }
        button=ui.link(header,"检查更新",this::check);
        button.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        status=ui.feedback(page);
    }

    static final class Release {
        final String tag, notes;
        long size;
        String digest="";
        Release(String fallbackTag) {
            tag=fallbackTag;
            notes="GitHub 接口暂不可用，已从本仓库稳定版发布页核对版本。请点「发布页」查看变更。";
        }
        Release(JSONObject raw) throws Exception {
            if(raw.getBoolean("draft") || raw.getBoolean("prerelease")) throw new IOException();
            tag=raw.getString("tag_name");
            String url=UpdateRules.url(tag);
            String body=raw.optString("body","");
            notes=body.substring(0,Math.min(body.length(),900));
            JSONArray assets=raw.getJSONArray("assets");
            for(int i=0;i<assets.length();i++) {
                JSONObject asset=assets.getJSONObject(i);
                if(!url.equals(asset.getString("browser_download_url"))) continue;
                long bytes=asset.getLong("size");
                if(bytes<=0 || bytes>UpdateRules.LIMIT) continue;
                if(!asset.isNull("digest")) {
                    String hash=asset.getString("digest");
                    if(!hash.matches("sha256:[a-fA-F0-9]{64}")) continue;
                    digest=hash.substring(7);
                }
                size=bytes;
                break;
            }
        }
    }

    private void check() {
        if(ready!=null && UpdateProvider.file(a,ready).isFile()) { install(); return; }
        busy("正在检查 GitHub 稳定版…");
        new Thread(() -> {
            try {
                Release release=latest();
                int diff=UpdateRules.compare(release.tag,local);
                post(() -> {
                    done("本机 v"+local+" · GitHub "+release.tag+(diff==0?"，已是最新版":diff<0?"，本机版本较新":"，有新版本"),false);
                    if(diff<=0) return;
                    AlertDialog.Builder prompt=new AlertDialog.Builder(a).setTitle("更新至 "+release.tag)
                            .setMessage((release.size==0?"未找到匹配的安装包，请查看发布页。\n":"")+release.notes)
                            .setNegativeButton("稍后",null)
                            .setNeutralButton("发布页",(d,i)->openRelease());
                    if(release.size>0) prompt.setPositiveButton(String.format(Locale.CHINA,"下载 %.1f MB",release.size/1000000d),
                            (d,i)->download(release));
                    dialog=prompt.show();
                });
            } catch(Exception failure) {
                post(() -> error("检查失败，请确认可访问 GitHub 或稍后重试。"));
            }
        },"PowerFixUpdateCheck").start();
    }

    private Release latest() throws Exception {
        try {
            ByteArrayOutputStream buffer=new ByteArrayOutputStream();
            fetch(UpdateRules.API,buffer,1024*1024,false);
            return new Release(new JSONObject(buffer.toString("UTF-8")));
        } catch(IOException offline) {
            if(closed) throw offline;
            // The public API has a shared IP quota. The repository redirect
            // works without an API token. Accept only our own stable tag URL.
            HttpsURLConnection c=(HttpsURLConnection)URI.create(UpdateRules.REPO+"/releases/latest").toURL().openConnection();
            connection=c;
            Release release;
            try {
                c.setRequestMethod("HEAD");
                c.setRequestProperty("User-Agent","PowerFix/"+local);
                c.setConnectTimeout(8000);
                c.setReadTimeout(10000);
                c.setUseCaches(false);
                c.setInstanceFollowRedirects(false);
                int code=c.getResponseCode();
                if(code!=302 && code!=301 && code!=307 && code!=308) throw offline;
                release=new Release(UpdateRules.redirectTag(c.getHeaderField("Location")));
            } finally { c.disconnect(); connection=null; }
            if(UpdateRules.compare(release.tag,local)>0) {
                try { release.size=fetch(UpdateRules.url(release.tag),null,UpdateRules.LIMIT,true); }
                catch(IOException unavailable) { /* Offer the official release page instead. */ }
            }
            return release;
        }
    }

    private long fetch(String start,OutputStream output,long limit,boolean apk) throws Exception {
        URI url=URI.create(start);
        for(int hops=0;hops<5 && !closed;hops++) {
            HttpsURLConnection c=(HttpsURLConnection)url.toURL().openConnection();
            connection=c;
            try {
                if(output==null) c.setRequestMethod("HEAD");
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setUseCaches(false);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent","PowerFix/"+local);
                c.setRequestProperty("Accept",apk?"application/octet-stream":"application/vnd.github+json");
                int code=c.getResponseCode();
                if(apk && (code==301 || code==302 || code==303 || code==307 || code==308)) {
                    url=url.resolve(c.getHeaderField("Location"));
                    if(!UpdateRules.assetHost(url)) throw new SecurityException();
                    continue;
                }
                if(code!=200 || c.getContentLengthLong()>limit) throw new IOException();
                if(output==null) return Math.max(0L,c.getContentLengthLong());
                try(InputStream in=c.getInputStream()) {
                    byte[] bytes=new byte[65536];
                    long count=0;
                    for(int n;(n=in.read(bytes))!=-1;) {
                        count+=n;
                        if(closed || count>limit) throw new IOException();
                        output.write(bytes,0,n);
                    }
                    if(apk && count!=limit) throw new IOException();
                    return count;
                }
            } finally { c.disconnect(); connection=null; }
        }
        throw new IOException();
    }

    private void download(Release release) {
        busy("正在下载 "+release.tag+"，完成后将核验安装包…");
        new Thread(() -> {
            File tmp=null;
            try {
                tmp=File.createTempFile("update-",".apk",a.getCacheDir());
                MessageDigest sha=MessageDigest.getInstance("SHA-256");
                try(OutputStream out=new java.security.DigestOutputStream(new FileOutputStream(tmp),sha)) {
                    fetch(UpdateRules.url(release.tag),out,release.size,true);
                }
                String digest=UpdateRules.hex(sha.digest());
                if(!release.digest.isEmpty() && !digest.equalsIgnoreCase(release.digest)) throw new SecurityException();
                verify(a.getPackageManager(),a.getPackageName(),tmp,release.tag);
                if(!tmp.renameTo(UpdateProvider.file(a,digest))) throw new IOException();
                post(() -> {
                    ready=digest;
                    done("安装包已验证。请确认系统安装提示。",false);
                    // Only open the installer while the owner is still here.
                    if(a.hasWindowFocus()) install();
                });
            } catch(SecurityException failure) {
                post(() -> error("安装包校验不通过，已停止安装。请检查发布版本及签名。"));
            } catch(Exception failure) {
                post(() -> error("下载未完成，请检查网络和可用空间后重试。"));
            } finally { if(tmp!=null) tmp.delete(); }
        },"PowerFixUpdateDownload").start();
    }

    @SuppressWarnings("deprecation")
    static void verify(PackageManager pm,String pkg,File apk,String tag) throws Exception {
        int flags=Build.VERSION.SDK_INT>=28?PackageManager.GET_SIGNING_CERTIFICATES:PackageManager.GET_SIGNATURES;
        PackageInfo current=pm.getPackageInfo(pkg,flags);
        PackageInfo next=pm.getPackageArchiveInfo(apk.getPath(),flags);
        if(next==null || !pkg.equals(next.packageName) || !tag.replaceFirst("^v","").equals(next.versionName)
                || UpdateRules.compare(tag,current.versionName)<=0) throw new SecurityException();
        Signature[] from,to;
        if(Build.VERSION.SDK_INT>=28) {
            if(next.getLongVersionCode()<=current.getLongVersionCode() || next.signingInfo==null || current.signingInfo==null)
                throw new SecurityException();
            from=current.signingInfo.getApkContentsSigners();
            to=next.signingInfo.getApkContentsSigners();
        } else {
            if(next.versionCode<=current.versionCode) throw new SecurityException();
            from=current.signatures;
            to=next.signatures;
        }
        if(from==null || from.length==0 || !Arrays.equals(from,to)) throw new SecurityException();
    }

    private void install() {
        try {
            if(Build.VERSION.SDK_INT>=26 && !a.getPackageManager().canRequestPackageInstalls()) {
                done("在系统里允许 PowerFix 安装应用，返回后点「继续安装」。可在更新后关闭此权限。",false);
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+a.getPackageName())));
                return;
            }
            a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateProvider.uri(ready),UpdateProvider.MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch(RuntimeException e) { error("无法打开系统安装器，可前往 GitHub 发布页。"); }
    }
    private void busy(String message) {
        ready=null;
        button.setEnabled(false);
        button.setText("请稍候…");
        ui.show(status,message,ui.secondary);
    }
    private void done(String message,boolean failed) {
        button.setEnabled(true);
        button.setText(ready==null?"检查更新":"继续安装");
        ui.show(status,message,failed?ui.danger:ui.secondary);
    }
    private void openRelease() {
        try { a.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(UpdateRules.REPO+"/releases/latest"))); }
        catch(RuntimeException missing) { done("请用浏览器访问 "+UpdateRules.REPO+"/releases/latest",true); }
    }
    private void error(String message) {
        done(message,true);
        dialog=new AlertDialog.Builder(a).setTitle("PowerFix v"+local).setMessage(message)
                .setPositiveButton("查看发布页",(d,i)->openRelease()).setNegativeButton("关闭",null).show();
    }
    private void post(Runnable r) {
        a.runOnUiThread(() -> { if(!closed && !a.isFinishing() && !a.isDestroyed()) r.run(); });
    }
    void close() {
        closed=true;
        if(dialog!=null) dialog.dismiss();
        HttpsURLConnection c=connection;
        if(c!=null) new Thread(c::disconnect,"PowerFixUpdateCancel").start();
    }
}
