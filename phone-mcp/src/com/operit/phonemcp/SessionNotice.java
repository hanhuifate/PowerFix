package com.operit.phonemcp;

import android.app.*;
import android.content.*;
import android.os.*;
import java.util.UUID;
import java.util.concurrent.*;

/** Only the app display name and a closed set of verbs may reach the system UI. */
public final class SessionNotice {
    static final String CHANNEL="mcp_active_session";
    static final int ID=7193;
    final PhoneBridgeService service;
    final Progress progress;
    final NotificationManager manager;
    final String token=UUID.randomUUID().toString();
    volatile String request="";
    volatile ArrayBlockingQueue<Boolean> decision;
    volatile boolean foreground;
    private long start;
    SessionNotice(PhoneBridgeService c,Progress p){
        service=c; progress=p; manager=c.getSystemService(NotificationManager.class);
        if(Build.VERSION.SDK_INT>=26){
            NotificationChannel channel=new NotificationChannel(CHANNEL,"MCP 操作中",NotificationManager.IMPORTANCE_HIGH);
            channel.setSound(null,null); channel.enableVibration(false); channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
    }
    boolean enabled(){
        return manager.areNotificationsEnabled() && (Build.VERSION.SDK_INT<26 ||
                manager.getNotificationChannel(CHANNEL).getImportance()!=NotificationManager.IMPORTANCE_NONE);
    }
    static SessionNotice current(){
        PhoneBridgeService c=PhoneBridgeService.instance;
        BridgeSession s=c==null?null:c.session;
        return s==null?null:s.progress.notice;
    }
    PendingIntent control(String action){
        Intent i=new Intent(service,Control.class).setAction(action).putExtra("token",token).putExtra("request",request);
        return PendingIntent.getBroadcast(service,action.hashCode(),i,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_CANCEL_CURRENT);
    }
    static String verb(String tool){
        switch(tool){
            case "phone_launch":case "phone_open":return "打开应用";
            case "phone_wait":return "等待";
            case "phone_swipe":case "phone_scroll":return "滑动";
            case "phone_input":case "phone_query":case "phone_search":return "输入";
            case "phone_back":case "phone_global":return "导航";
            case "phone_screen":case "phone_find":case "phone_ocr":return "读屏";
            case "phone_batch":return "批处理";
            default:return "点击";
        }
    }
    Notification build(){
        String title="MCP 正在操作手机";
        String pkg=progress.bridge.target;
        try{
            android.content.pm.PackageManager pm=service.getPackageManager();
            if(pkg!=null)title+=" · "+pm.getApplicationLabel(pm.getApplicationInfo(pkg,0));
        }catch(Exception ignored){}
        Notification.Builder b=Build.VERSION.SDK_INT>=26?new Notification.Builder(service,CHANNEL):new Notification.Builder(service);
        b.setSmallIcon(R.drawable.ic).setContentTitle(title).setContentText("最近动作："+verb(progress.action))
            .setOngoing(true).setOnlyAlertOnce(true).setSortKey("0000").setPriority(Notification.PRIORITY_MAX)
            .setCategory(Notification.CATEGORY_STATUS).setWhen(start).setUsesChronometer(true)
            .setVisibility(Notification.VISIBILITY_SECRET).setSound(null).setVibrate(null)
            .addAction(0,"停止操作",control("stop"));
        if(decision!=null)b.addAction(0,"允许一次",control("allow")).addAction(0,"拒绝",control("deny"));
        return b.build();
    }
    void show(long when){
        start=when;
        progress.main.post(()->{
            if(current()!=this || !"active".equals(progress.state) || !enabled())return;
            try{
                manager.notify(ID,build());
                if(!foreground){
                    Intent intent=new Intent(service,Host.class);
                    if(Build.VERSION.SDK_INT>=26)service.startForegroundService(intent);
                    else service.startService(intent);
                }
            }catch(RuntimeException denied){android.util.Log.w("PhoneMCP","notification_host_unavailable");}
        });
    }
    boolean ask()throws InterruptedException{
        if(!enabled())return false;
        ArrayBlockingQueue<Boolean> q=new ArrayBlockingQueue<>(1);
        request=UUID.randomUUID().toString(); decision=q; show(start);
        try{return Boolean.TRUE.equals(q.poll(progress.approval,TimeUnit.MILLISECONDS));}
        finally{decision=null;request="";show(start);}
    }
    void remove(){
        ArrayBlockingQueue<Boolean> q=decision;
        if(q!=null)q.offer(false);
        progress.main.post(()->{
            SessionNotice n=current();
            if(n!=null && "active".equals(n.progress.state))return;
            service.stopService(new Intent(service,Host.class));
            manager.cancel(ID); foreground=false;
        });
    }
    public static final class Control extends BroadcastReceiver {
        @Override public void onReceive(Context c,Intent i){
            SessionNotice n=current();
            if(n==null || !n.token.equals(i.getStringExtra("token")))return;
            if("stop".equals(i.getAction())){n.progress.end("stopped");return;}
            ArrayBlockingQueue<Boolean> q=n.decision;
            if(q!=null && n.request.equals(i.getStringExtra("request")))q.offer("allow".equals(i.getAction()) && n.service.unlocked());
        }
    }
    public static final class Host extends Service {
        SessionNotice owner;
        @Override public IBinder onBind(Intent intent){return null;}
        @Override public int onStartCommand(Intent intent,int flags,int id){
            owner=current();
            if(owner==null || !"active".equals(owner.progress.state)){stopSelf();return START_NOT_STICKY;}
            try{startForeground(ID,owner.build()); owner.foreground=true;}
            catch(RuntimeException denied){stopSelf();}
            return START_NOT_STICKY;
        }
        @Override public void onDestroy(){
            stopForeground(STOP_FOREGROUND_REMOVE);
            if(owner!=null)owner.foreground=false;
            super.onDestroy();
        }
    }
}
