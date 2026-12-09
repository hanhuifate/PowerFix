package com.operit.powerfix;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.util.Date;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AdbConnection;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.PairingConnectionCtx;
import io.github.muntashirakon.adb.android.AdbMdns;

final class WirelessAdbSetup {
    private static final int PAIRING_ATTEMPTS = 3;
    private static final String GRANT = "pm grant com.operit.powerfix android.permission.WRITE_SECURE_SETTINGS";
    private static final String READ_ROLE = "cmd role get-role-holders --user 0 android.app.role.ASSISTANT";
    private static final String SET_GOOGLE_ROLE = "cmd role add-role-holder --user 0 android.app.role.ASSISTANT "
            + PowerFixSettings.GOOGLE_PACKAGE;

    enum Selection { CURRENT, GOOGLE, GOOGLE_NOT_INSTALLED, ROLE_NOT_CHANGED, ROLE_CONFLICT }

    private boolean cancelled;
    private Closeable transport;

    Selection authorize(Context context, String code, int pairingPort) throws Exception {
        if (Build.VERSION.SDK_INT < 30 || !"com.operit.powerfix".equals(context.getPackageName())
                || code == null || !code.matches("[0-9]{6}") || pairingPort < 0 || pairingPort > 65535) {
            throw new IOException("Invalid local pairing request");
        }
        PairIdentity identity = new PairIdentity();
        pair(context, identity, code, pairingPort);
        Endpoint connection = localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT);
        log("connect", "BEGIN");
        try (AdbConnection shell = new AdbConnection.Builder()
                .setHost(connection.address.getHostAddress()).setPort(connection.port)
                .setPrivateKey(identity.key.getPrivate()).setCertificate(identity.certificate)
                .setDeviceName("PowerFix").setApi(Build.VERSION.SDK_INT).build()) {
            attach(shell::abort);
            if (!shell.connect(6, TimeUnit.SECONDS, true)) {
                throw new IOException("ADB connection failed");
            }
            log("connect", "OK");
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
            return chooseGoogleWhenNeeded(context, shell);
        } finally {
            detach();
            log("transport_cleanup", "DONE");
        }
    }

    private void pair(Context context, PairIdentity identity, String code, int pairingPort) throws Exception {
        Endpoint endpoint = pairingPort == 0
                ? localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING)
                : new Endpoint(InetAddress.getLoopbackAddress(), pairingPort);
        for (int attempt = 1; attempt <= PAIRING_ATTEMPTS; attempt++) {
            checkActive();
            String step = "pair_" + attempt;
            log(step, "BEGIN");
            try (PairingConnectionCtx pairing = new PairingConnectionCtx(endpoint.address.getHostAddress(),
                    endpoint.port, code.getBytes(StandardCharsets.US_ASCII), identity.key.getPrivate(),
                    identity.certificate, "PowerFix")) {
                attach(pairing::abort);
                pairing.start();
                log(step, "OK");
                return;
            } catch (IOException error) {
                if (attempt == PAIRING_ATTEMPTS) {
                    log(step, "FAILED");
                    throw error;
                }
                log(step, "RETRY");
            } finally {
                detach();
                log("pairing_cleanup", "DONE");
            }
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

    private Endpoint localEndpoint(Context context, String serviceType) throws Exception {
        checkActive();
        log("discover " + serviceType, "BEGIN");
        ArrayBlockingQueue<Endpoint> endpoints = new ArrayBlockingQueue<>(1);
        AdbMdns discovery = new AdbMdns(context, serviceType, (address, port) -> {
            if (port > 0 && port <= 65535 && isLocal(address)) {
                endpoints.offer(new Endpoint(address, port));
            }
        });
        try {
            discovery.start();
            Endpoint endpoint = endpoints.poll(9, TimeUnit.SECONDS);
            if (endpoint == null || !isLocal(endpoint.address)) {
                throw new IOException("Local Android wireless debugging service was not found");
            }
            log("discover " + serviceType, "OK");
            return endpoint;
        } finally {
            discovery.stop();
            log("discovery_cleanup", "DONE");
        }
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

    private static final class PairIdentity {
        private final KeyPair key;
        private final Certificate certificate;

        PairIdentity() throws Exception {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            key = generator.generateKeyPair();
            X500Name name = new X500Name("CN=PowerFix");
            long now = System.currentTimeMillis();
            JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(name,
                    new BigInteger(128, new SecureRandom()).setBit(127),
                    new Date(now - 60_000), new Date(now + 86_400_000), name, key.getPublic());
            certificate = new JcaX509CertificateConverter().getCertificate(builder.build(
                    new JcaContentSignerBuilder("SHA256withRSA").build(key.getPrivate())));
        }
    }
}
