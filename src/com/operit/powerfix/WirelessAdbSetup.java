package com.operit.powerfix;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import io.github.muntashirakon.adb.AdbConnection;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.PairingConnectionCtx;
import io.github.muntashirakon.adb.android.AdbMdns;

final class WirelessAdbSetup {
    private static final String GRANT = "pm grant com.operit.powerfix android.permission.WRITE_SECURE_SETTINGS";
    private static final String READ_ROLE = "cmd role get-role-holders --user 0 android.app.role.ASSISTANT";
    private static final String SET_GOOGLE_ROLE = "cmd role add-role-holder --user 0 android.app.role.ASSISTANT "
            + PowerFixSettings.GOOGLE_PACKAGE;

    enum Selection { CURRENT, GOOGLE, GOOGLE_NOT_INSTALLED, ROLE_NOT_CHANGED, ROLE_CONFLICT,
        RELAY, WAITING_DETECTOR, DETECTOR_OFF }
    enum Stage { IDENTITY, DISCOVER_PAIR, PAIR, SAVE, DISCOVER_CONNECT, CONNECT, GRANT, ASSISTANT, APPLY, RELAY }

    private final boolean relay;
    private final boolean restoring;

    WirelessAdbSetup(boolean relay) {
        this(relay, false);
    }

    WirelessAdbSetup(boolean relay, boolean restoring) {
        this.relay = relay;
        this.restoring = restoring;
    }

    private boolean cancelled;
    private Closeable transport;

    Selection authorize(Context context, String code, int pairingPort, int connectPort,
                        Consumer<Stage> progress) throws Exception {
        if (Build.VERSION.SDK_INT < 30 || !"com.operit.powerfix".equals(context.getPackageName())
                || (code != null && !code.matches("[0-9]{6}")) || pairingPort < 0 || pairingPort > 65535
                || connectPort < 0 || connectPort > 65535
                || (restoring && (!relay || code != null || pairingPort != 0 || connectPort != 0))) {
            throw new IOException("Invalid local pairing request");
        }
        progress.accept(Stage.IDENTITY);
        AdbIdentity identity = null;
        if (AdbIdentity.saved(context)) {
            try {
                identity = AdbIdentity.load(context);
            } catch (Exception unavailable) {
                // Never replace a saved identity on failure to discover or reconnect.
                if (code == null) throw unavailable;
            }
        }
        if (code != null) {
            if (identity == null) identity = AdbIdentity.create();
            progress.accept(Stage.DISCOVER_PAIR);
            Endpoint pairing = localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING, pairingPort);
            progress.accept(Stage.PAIR);
            pair(identity, code, pairing);
            // Pairing itself succeeded. A missed mDNS announcement must not lose that pairing.
            progress.accept(Stage.SAVE);
            identity.save(context);
            log("identity", "SAVED");
        } else if (identity == null) {
            throw new IOException("Pairing required");
        } else {
            log("identity", "REUSED");
        }
        progress.accept(Stage.DISCOVER_CONNECT);
        Endpoint connection = localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, connectPort);
        progress.accept(Stage.CONNECT);
        log("connect", "BEGIN");
        try (AdbConnection shell = new AdbConnection.Builder()
                .setHost(connection.address.getHostAddress()).setPort(connection.port)
                .setPrivateKey(identity.key).setCertificate(identity.certificate)
                .setDeviceName("PowerFix").setApi(Build.VERSION.SDK_INT).build()) {
            attach(shell::abort);
            if (!shell.connect(6, TimeUnit.SECONDS, true)) {
                throw new IOException("ADB connection failed");
            }
            log("connect", "OK");
            if (restoring) {
                // A background reconnect never grants permissions or changes assistant roles.
                if (!RelayRestore.enabled(context)) throw new InterruptedException();
                if (Maintenance.isEnabled(context)) resolvePowerConflict(context, shell);
                return startRelay(context, shell, progress);
            }
            progress.accept(Stage.GRANT);
            if (!PowerFixSettings.hasPermission(context)) {
                checkActive();
                runSetupCommand(shell, GRANT);
            }
            long deadline = SystemClock.elapsedRealtime() + 2_000;
            while (!PowerFixSettings.hasPermission(context) && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(50);
            }
            if (!PowerFixSettings.hasPermission(context)) {
                throw new IOException("System did not grant WRITE_SECURE_SETTINGS");
            }
            log("grant", "OK");
            checkActive();
            progress.accept(Stage.ASSISTANT);
            Selection selected = chooseGoogleWhenNeeded(context, shell);
            if (!canApply(selected)) return selected;
            progress.accept(Stage.APPLY);
            checkActive();
            PowerFixSettings.apply(context);
            resolvePowerConflict(context, shell);
            log("apply", selected.name());
            Maintenance.updateAlarm(context);
            return relay ? startRelay(context, shell, progress) : selected;
        } finally {
            detach();
            log("transport_cleanup", "DONE");
        }
    }

    private void resolvePowerConflict(Context context, AdbConnection shell) throws InterruptedException {
        if (!PowerFixSettings.hasXiaoAiConflict(context) || !PowerFixSettings.canChooseDefault(context)
                || !PowerFixSettings.googleIsAvailable(context) || !PowerFixSettings.hasPermission(context)) return;
        checkActive();
        try {
            // Some HyperOS builds reject writes to vendor System keys from an application UID.
            // Only use a connection already requested by the user. Check both values again.
            String result = runSetupCommand(shell,
                    "if [ \"$(cmd settings --user 0 get secure assistant)\" = "
                    + "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService ]"
                    + " && [ \"$(cmd settings --user 0 get system long_press_power_key)\" = launch_voice_assistant ]; then "
                    + "cmd settings --user 0 put system long_press_power_key none && "
                    + "cmd settings --user 0 get system long_press_power_key; fi").trim();
            log("xiaoai_key", "none".equals(result) ? "FIXED" : "UNCHANGED");
            if ("none".equals(result) && !"5".equals(android.provider.Settings.Global.getString(
                    context.getContentResolver(), PowerFixSettings.POWER_BUTTON))) {
                PowerFixSettings.checkObservedSettings(context, "trigger=shortcut action=null");
            }
        } catch (InterruptedException error) {
            throw error;
        } catch (Exception denied) {
            log("xiaoai_key", "MANUAL");
        }
    }

    static boolean canApply(Selection selected) {
        return selected == Selection.CURRENT || selected == Selection.GOOGLE
                || selected == Selection.GOOGLE_NOT_INSTALLED;
    }

    static final class RelayFailure extends IOException {
        RelayFailure(String result) {
            super(reason(result));
        }
        // Only display known outcomes. Do not include shell output or account/device details.
        static String reason(String result) {
            switch (result) {
                case "USER": return "请在 Android 11 及以上的主用户下应用设置。";
                case "ASSISTANT": return "系统的助理组件未指向 Google，请在默认数字助理中重新选择 Google。";
                case "SERVICE": return "Google 语音交互服务与默认助理不一致或服务不可用。";
                case "ROLE": return "系统助理角色未返回 Google，请重新选择默认数字助理。";
                case "ROLE_READ": return "无法读取系统的默认助理角色。";
                case "COMPONENT": return "未找到启用的小爱系统组件，请检查语音唤醒和小爱助手。";
                case "LOCK": return "系统不支持息屏补救，请关闭该选项后重试。";
                case "EXIT_2": return "辅助进程的运行身份或系统版本不符合要求。";
                case "EXIT_3": return "无法确认唤醒组件的应用身份。请单独启用小爱转接或圈搜排查。";
                case "EXIT_4": return "系统未允许辅助进程读取 PowerFix 安装包。";
                case "EXIT_5": return "唤醒脚本的运行锁被占用或无法访问，请稍后重试。";
                case "EXIT_6": return "脚本未能核对 Google 助理与语音服务，请检查默认助理。";
                case "EXIT_7": case "CIRCLE": return "未检测到圈搜进程。请先关闭圈搜，再单独应用小爱转接。";
                case "EXIT_10": return "系统没有保留长按电源键唤起数字助理的设置。";
                case "EXIT_11": return "系统未确认电源键长按已交给数字助理。请关闭「长按电源键唤醒小爱」，或改为启动数字助理。";
                case "EXIT_12": return "无法读取电源键长按时长，已暂停模拟按键，避免误锁屏。";
                case "EXIT_13": return "电源键长按时长超过 550 毫秒，已暂停模拟按键，避免误锁屏。";
                case "EXIT_14": return "系统未确认小爱语音唤醒已开启。";
                case "TIMEOUT": return "唤醒脚本在启动期限内未就绪，请稍后回首页检查状态。";
                default: return "未收到脚本的有效启动结果。请分别开启小爱转接和圈搜排查。";
            }
        }
    }

    private Selection startRelay(Context context, AdbConnection shell, Consumer<Stage> progress) throws Exception {
        progress.accept(Stage.RELAY);
        checkActive();
        String block = XiaoAiRelay.startupBlock(context);
        if (block != null) throw new RelayFailure(block);
        String role;
        try { role = runSetupCommand(shell, READ_ROLE).trim(); }
        catch (IOException unavailable) { throw new RelayFailure("ROLE_READ"); }
        if (!PowerFixSettings.GOOGLE_PACKAGE.equals(role)) throw new RelayFailure("ROLE");
        checkActive();
        String state = runSetupCommand(shell, XiaoAiRelay.command(context)).trim();
        Selection outcome;
        switch (state) {
            case "RUNNING": outcome = Selection.RELAY; break;
            case "WAITING":
                outcome = warmDetector(context, shell) ? Selection.RELAY : Selection.WAITING_DETECTOR;
                break;
            case "OFF": outcome = Selection.DETECTOR_OFF; break;
            default: throw new RelayFailure(state);
        }
        log("relay", outcome.name());
        return outcome;
    }

    private boolean warmDetector(Context context, AdbConnection shell) throws InterruptedException {
        checkActive();
        // The exported wake-word service initializes Xiaomi's own application. Do not call
        // private binder methods, change enrollment or start the protected microphone service.
        try (DetectorBinding binding = new DetectorBinding(context)) {
            if (!binding.connect()) {
                log("detector", "UNAVAILABLE");
                return false;
            }
            log("detector", "BOUND");
        } catch (RuntimeException denied) {
            log("detector", "RESTRICTED");
            return false;
        }
        checkActive();
        try {
            String state = runSetupCommand(shell, "for i in 1 2 3 4; do sleep 0.5; "
                    + "if dumpsys activity services com.miui.voicetrigger | grep -q -F "
                    + "'com.miui.voicetrigger/.VoiceTriggerService'; then echo READY; break; fi; done");
            log("detector", "READY".equals(state.trim()) ? "READY" : "WAITING");
            return "READY".equals(state.trim());
        } catch (InterruptedException cancelled) {
            throw cancelled;
        } catch (Exception unavailable) {
            log("detector", "CHECK_FAILED");
            return false;
        }
    }

    private void pair(AdbIdentity identity, String code, Endpoint endpoint) throws Exception {
        checkActive();
        log("pair", "BEGIN");
        // A dismissed dialog or a rejected code needs fresh user input, not a replay.
        try (PairingConnectionCtx pairing = new PairingConnectionCtx(endpoint.address.getHostAddress(),
                endpoint.port, code.getBytes(StandardCharsets.US_ASCII), identity.key,
                identity.certificate, "PowerFix")) {
            attach(pairing::abort);
            pairing.start();
            log("pair", "OK");
        } finally {
            detach();
            log("pairing_cleanup", "DONE");
        }
    }

    private Selection chooseGoogleWhenNeeded(Context context, AdbConnection shell) throws Exception {
        if (!PowerFixSettings.canChooseDefault(context) || !PowerFixSettings.allowsSelectingGoogle(context)) {
            return Selection.CURRENT;
        }
        if (!PowerFixSettings.googleIsAvailable(context)) {
            return Selection.GOOGLE_NOT_INSTALLED;
        }
        String step = "read role";
        try {
            checkActive();
            String holder = runSetupCommand(shell, READ_ROLE).trim();
            if (!PowerFixSettings.GOOGLE_PACKAGE.equals(holder)) {
                checkActive();
                if (!PowerFixSettings.allowsSelectingGoogle(context)) {
                    return Selection.CURRENT;
                }
                if (!PowerFixSettings.isUnsetOrXiaomiAssistant(holder)) {
                    return Selection.ROLE_CONFLICT;
                }
                step = "assign role";
                runSetupCommand(shell, SET_GOOGLE_ROLE);
                step = "verify role";
                checkActive();
                holder = runSetupCommand(shell, READ_ROLE).trim();
                if (!PowerFixSettings.GOOGLE_PACKAGE.equals(holder)) {
                    return Selection.ROLE_NOT_CHANGED;
                }
            }
            step = "sync assistant component";
            checkActive();
            return PowerFixSettings.syncAfterGoogleRoleSet(context) ? Selection.GOOGLE : Selection.CURRENT;
        } catch (IOException | IllegalStateException error) {
            Log.e(PowerFixSettings.TAG, "[adb-setup] step=" + step + " result=FAILED", error);
            return Selection.ROLE_NOT_CHANGED;
        }
    }

    private Endpoint localEndpoint(Context context, String serviceType, int manualPort) throws Exception {
        checkActive();
        if (manualPort != 0) {
            return new Endpoint(InetAddress.getLoopbackAddress(), manualPort);
        }
        // The local TLS service can appear after discovery started, especially at boot.
        // Restart discovery once within the existing timeout. Never repeat pairing or authorization.
        boolean connect = AdbMdns.SERVICE_TYPE_TLS_CONNECT.equals(serviceType);
        boolean waiting = connect && !restoring && PairingPanel.wirelessOff(context);
        boolean retry = connect && relay;
        if (retry && waiting) {
            long deadline = SystemClock.elapsedRealtime() + 46_000;
            while (PairingPanel.wirelessOff(context) && SystemClock.elapsedRealtime() < deadline) {
                checkActive();
                Thread.sleep(500);
            }
        }
        Endpoint endpoint = discover(context, serviceType, retry ? 4 : (waiting ? 55 : 9));
        if (endpoint == null && retry) {
            checkActive();
            log("discover " + serviceType, "RETRY");
            endpoint = discover(context, serviceType, 5);
        }
        checkActive();
        if (endpoint == null || !isLocal(endpoint.address)) {
            throw new IOException("Local Android wireless debugging service was not found");
        }
        log("discover " + serviceType, "OK");
        return endpoint;
    }

    private Endpoint discover(Context context, String serviceType, int seconds) throws InterruptedException {
        log("discover " + serviceType, "BEGIN");
        ArrayBlockingQueue<Endpoint> endpoints = new ArrayBlockingQueue<>(1);
        AdbMdns discovery = new AdbMdns(context, serviceType, (address, port) -> {
            if (port > 0 && port <= 65535 && isLocal(address)) {
                endpoints.offer(new Endpoint(address, port));
            }
        });
        try {
            discovery.start();
            return endpoints.poll(seconds, TimeUnit.SECONDS);
        } finally {
            discovery.stop();
            log("discovery_cleanup", "DONE");
        }
    }

    // No command or endpoint is accepted from the conversation.
    String bridgeDisplay(Context context) throws Exception {
        return localRead(context,false);
    }

    // Invoked only from the phone's own permission check. Not an MCP action.
    String wakePermissions(Context context) throws Exception {
        if (!XiaoAiRelay.supported() || !PowerFixSettings.canChooseDefault(context))
            throw new IOException("Unsupported permission mapping");
        return localRead(context,true);
    }

    private String localRead(Context context,boolean permissions) throws Exception {
        if (Build.VERSION.SDK_INT < 30 || PairingPanel.wirelessOff(context)
                || !AdbIdentity.saved(context)) throw new IOException("ADB unavailable");
        AdbIdentity id = AdbIdentity.load(context);
        Endpoint ep = localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 0);
        try (AdbConnection shell = new AdbConnection.Builder().setHost(ep.address.getHostAddress())
                .setPort(ep.port).setPrivateKey(id.key).setCertificate(id.certificate)
                .setDeviceName("PowerFix").setApi(Build.VERSION.SDK_INT).build()) {
            attach(shell::abort);
            if (!shell.connect(6, TimeUnit.SECONDS, true)) throw new IOException("ADB unavailable");
            checkActive();
            if(!permissions) return runSetupCommand(shell,"wm size && wm density").trim();
            return runSetupCommand(shell,WakePermissionRules.COMMAND).trim();
        } finally { detach(); }
    }

    private static boolean isLocal(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        try {
            return address.isLoopbackAddress() || NetworkInterface.getByInetAddress(address) != null;
        } catch (SocketException ignored) {
            return false;
        }
    }

    private static String runSetupCommand(AdbConnection connection, String command) throws Exception {
        ScheduledExecutorService timeout = Executors.newSingleThreadScheduledExecutor();
        timeout.schedule(() -> {
            try {
                connection.abort();
            } catch (IOException ignored) { }
        }, 8, TimeUnit.SECONDS);
        try (AdbStream stream = connection.open("shell,v2,raw:" + command);
             DataInputStream input = new DataInputStream(new BufferedInputStream(stream.openInputStream()))) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] response = new byte[16_384];
            int read = 0;
            while (read < response.length) {
                int kind = input.readUnsignedByte();
                int count = Integer.reverseBytes(input.readInt());
                if (count < 0 || count > response.length - read) {
                    throw new IOException("Unexpected ADB shell response");
                }
                if (kind == 3) {
                    if (count != 1) {
                        throw new IOException("Unexpected ADB shell exit record");
                    }
                    int exit = input.readUnsignedByte();
                    if (exit != 0) {
                        throw new IOException("Android setup command exit status: " + exit);
                    }
                    return new String(output.toByteArray(), StandardCharsets.UTF_8);
                }
                if (kind != 1 && kind != 2) {
                    throw new IOException("Unexpected ADB shell response type");
                }
                input.readFully(response, 0, count);
                if (kind == 1) {
                    output.write(response, 0, count);
                }
                read += count + 5;
            }
            throw new IOException("ADB shell response exceeded the expected size");
        } finally {
            timeout.shutdownNow();
        }
    }

    synchronized void checkActive() throws InterruptedException {
        if (cancelled || Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("Wireless setup cancelled");
        }
    }

    synchronized void cancel() {
        cancelled = true;
        if (transport != null) {
            try {
                transport.close();
            } catch (IOException error) {
                Log.e(PowerFixSettings.TAG, "[adb-setup] step=abort_socket result=FAILED", error);
            }
        }
    }

    private synchronized void attach(Closeable closer) throws InterruptedException {
        checkActive();
        transport = closer;
    }

    private synchronized void detach() {
        transport = null;
    }

    static void log(String step, String result) {
        Log.i(PowerFixSettings.TAG, "[adb-setup] step=" + step + " result=" + result);
    }

    private static final class Endpoint {
        final InetAddress address;
        final int port;

        Endpoint(InetAddress address, int port) {
            this.address = address;
            this.port = port;
        }
    }

}
