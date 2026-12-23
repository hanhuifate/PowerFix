package com.operit.powerfix;

import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;
import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Opt-in, local shell companion. No exported IPC, file output or network access. */
public final class CircleSearch {
    private static final String TAG = "PowerFixCircle";
    private static final String GOOGLE = "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService";
    private static String read(String... command) throws Exception {
        Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder result = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String line; (line = r.readLine()) != null;) result.append(line.trim()).append('\n');
        }
        if (p.waitFor()!=0) throw new IllegalStateException();
        return result.toString().trim();
    }

    private static String panelStates() {
        // Filter EventHub output locally. Never retain input history or other window data.
        try {
            return read("/system/bin/sh","-c","dumpsys input | sed -n '/Path: .*dev\\/input\\/event[0-9]/ {p;n;/Enabled:/p;}'");
        } catch (Exception unavailable) {
            return "";
        }
    }

    private static boolean allowed() throws Exception {
        if (!GOOGLE.equals(read("/system/bin/settings","--user","0","get","secure","voice_interaction_service"))) return false;
        String policy = read("/system/bin/dumpsys","window","policy");
        if (policy.contains("inputRestricted=true")) return false;
        if (!policy.contains("mCurrentUserId=0\n")
                && !"0".equals(read("/system/bin/am","get-current-user"))) return false;
        if (policy.contains("interactiveState=")) {
            return policy.contains("interactiveState=INTERACTIVE_STATE_AWAKE");
        }
        return read("/system/bin/dumpsys","power").contains("mWakefulness=Awake");
    }

    private static final class Display {
        private final Object wm;
        private final Method rotation, locked;

        Display() throws Exception {
            IBinder window = (IBinder)Class.forName("android.os.ServiceManager")
                    .getMethod("getService",String.class).invoke(null,"window");
            wm = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface",IBinder.class).invoke(null,window);
            Class<?> api = Class.forName("android.view.IWindowManager");
            rotation = api.getMethod("getDefaultDisplayRotation");
            locked = api.getMethod("isKeyguardLocked");
        }

        boolean atBottom(EdgeHold hold) throws Exception {
            return hold.matchesRotation((Integer)rotation.invoke(wm));
        }

        boolean unlocked() throws Exception {
            return Boolean.FALSE.equals(locked.invoke(wm));
        }
    }

    private static final class Voice {
        private final Object service;
        private final Method show;

        Voice() throws Exception {
            IBinder binder=(IBinder)Class.forName("android.os.ServiceManager")
                    .getMethod("getService",String.class).invoke(null,"voiceinteraction");
            if (binder == null) throw new IllegalStateException("voiceinteraction unavailable");
            Class<?> api=Class.forName("com.android.internal.app.IVoiceInteractionManagerService");
            service=Class.forName(api.getName()+"$Stub").getMethod("asInterface",IBinder.class).invoke(null,binder);
            Method method;
            try {
                method=api.getMethod("showSessionFromSession",IBinder.class,Bundle.class,int.class,String.class);
            } catch (NoSuchMethodException olderPlatform) {
                method=api.getMethod("showSessionFromSession",IBinder.class,Bundle.class,int.class);
            }
            show=method;
        }

        boolean invoke() throws Exception {
            Bundle b=new Bundle();
            b.putLong("invocation_time_ms",SystemClock.elapsedRealtime());
            b.putInt("omni.entry_point",1);
            Object result=show.getParameterTypes().length==4
                    ? show.invoke(service,null,b,7,"PowerFix") : show.invoke(service,null,b,7);
            return Boolean.TRUE.equals(result);
        }
    }

    public static void main(String[] args) throws Exception {
        if (android.os.Process.myUid()!=2000 || Build.VERSION.SDK_INT<30) return;
        TouchPanel panel=TouchPanel.find(read("/system/bin/getevent","-lp"), CircleSearch::panelStates);
        if (panel==null) { Log.w(TAG,"no compatible touchscreen"); return; }
        try (FileInputStream in=new FileInputStream(panel.path)) {
            StructPollfd p=new StructPollfd();
            p.fd=in.getFD();
            p.events=(short)OsConstants.POLLIN;
            StructPollfd[] fds={p};
            Display display=new Display();
            Voice voice=new Voice();
            EdgeHold hold=new EdgeHold(EdgeHold.duration(args),panel);
            int eventSize=android.os.Process.is64Bit() ? 24 : 16;
            byte[] data=new byte[eventSize*32];
            ByteBuffer b=ByteBuffer.wrap(data).order(ByteOrder.nativeOrder());
            Log.i(TAG,"ready hold_ms="+hold.holdMs);
            final int parent=Os.getppid();
            final java.io.File source=new java.io.File(System.getenv("CLASSPATH"));
            boolean checked=false;
            for (;;) {
                int wait=hold.deadline()==0 ? -1 : (int)Math.max(0,hold.deadline()-(checked ? 0 : 155)-SystemClock.uptimeMillis());
                if (Os.poll(fds,wait)==0) {
                    long deadline=hold.deadline();
                    if (deadline==0) continue;
                    try {
                        if (!checked) {
                            if (parent!=Os.getppid() || !source.isFile()) return;
                            if (!display.atBottom(hold) || !display.unlocked() || !allowed()) { hold.cancel(); Log.i(TAG,"inactive"); continue; }
                            // Drain queued motion and lifts before deciding whether to fire.
                            checked=true;
                            continue;
                        }
                        if (SystemClock.uptimeMillis()<deadline) continue;
                        boolean ready=display.atBottom(hold) && display.unlocked();
                        hold.cancel();
                        checked=false;
                        if (!ready || SystemClock.uptimeMillis()-deadline>350) continue;
                        Log.i(TAG,voice.invoke() ? "requested" : "unavailable");
                    } catch (Exception e) { hold.cancel(); checked=false; Log.w(TAG,"unavailable "+e.getClass().getSimpleName()); }
                    continue;
                }
                if ((p.revents & OsConstants.POLLIN)==0) break;
                int count=in.read(data);
                if (count<=0 || count%eventSize!=0) break;
                long now=SystemClock.uptimeMillis();
                for (int i=0; i<count; i+=eventSize) {
                    boolean pending=hold.deadline()!=0;
                    hold.event(b.getShort(i+eventSize-8),b.getShort(i+eventSize-6),b.getInt(i+eventSize-4),now);
                    // Only query WindowManager on a new edge candidate, never on every move.
                    if (!pending && hold.deadline()!=0) {
                        try {
                            if (!display.atBottom(hold)) hold.cancel();
                        } catch (Exception e) { hold.cancel(); }
                    }
                    if (hold.deadline()==0) checked=false;
                }
                java.util.Arrays.fill(data,0,count,(byte)0);
            }
        }
    }
}
