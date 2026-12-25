package com.operit.powerfix;
import com.operit.phonemcp.*;
import android.app.Instrumentation;
import android.os.*;
import java.io.*;
import java.net.*;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.util.concurrent.*;
public final class CheckTunnel extends Instrumentation {
    @Override public void onCreate(Bundle b) { start(); }
    private final Bundle report=new Bundle();
    @Override public void onStart() {
        try (PhoneMcp m = new PhoneMcp(getTargetContext(),(tool,args)->{ throw new SecurityException(); })) {
            java.lang.Process p = new ProcessBuilder(getTargetContext().getApplicationInfo().nativeLibraryDir+"/libpf_tunnel.so","--version").redirectErrorStream(true).start();
            String version = new BufferedReader(new InputStreamReader(p.getInputStream())).readLine();
            report.putString("binary",version==null ? "empty" : version.substring(0,Math.min(version.length(),90)));
            long deadline = SystemClock.elapsedRealtime()+90000;
            try { m.run(()->SystemClock.elapsedRealtime()<deadline,url -> new Thread(()->{
                try{
                    for(int i=0;i<4;i++) {
                        try{
                            SystemClock.sleep(1400);
                            JSONObject init=post(url,"initialize");
                            if(!init.getJSONObject("serverInfo").getString("name").equals("PowerFix Phone Bridge")) throw new Exception();
                            if(post(url,"tools/list").getJSONArray("tools").length()!=18)throw new Exception();
                            report.putString("result","OK: HTTPS initialize and list 18 tools");
                            break;
                        }catch(Exception e){report.putString("latestAttempt",e.getClass().getSimpleName());}
                    }
                } finally {m.close();}
            }).start()); } finally {report.putString("stage",m.stage);}
        } catch(Throwable err){report.putString("error",err.getClass().getSimpleName());}
        finish(report.containsKey("result")?-1:0,report);
    }
    JSONObject post(String url,String method)throws Exception {
        HttpsURLConnection c=(HttpsURLConnection)new URL(url).openConnection();
        c.setConnectTimeout(4000);c.setReadTimeout(6000);c.setInstanceFollowRedirects(false);
        c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/json");c.setDoOutput(true);
        try{
            try(OutputStream o=c.getOutputStream()){o.write(new JSONObject().put("jsonrpc","2.0").put("id",1).put("method",method).toString().getBytes("UTF-8"));}
            report.putInt("https",c.getResponseCode());
            try(BufferedReader r=new BufferedReader(new InputStreamReader(c.getInputStream()))){return new JSONObject(r.readLine()).getJSONObject("result");}
        }finally{c.disconnect();}
    }
}
