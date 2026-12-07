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
import java.io.DataInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.util.Date;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbConnection;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.android.AdbMdns;

final class WirelessAdbSetup {
    private static final String GRANT = "pm grant com.operit.powerfix android.permission.WRITE_SECURE_SETTINGS";
    private static final String READ_ROLE = "cmd role get-role-holders --user 0 android.app.role.ASSISTANT";
    private static final String SET_GOOGLE_ROLE = "cmd role add-role-holder --user 0 android.app.role.ASSISTANT "
            + PowerFixSettings.GOOGLE_PACKAGE;

    enum Selection { CURRENT, GOOGLE, GOOGLE_NOT_INSTALLED, ROLE_NOT_CHANGED, ROLE_CONFLICT }

    static Selection authorize(Context context, String code, int pairingPort) throws Exception {
        if (Build.VERSION.SDK_INT < 30 || !"com.operit.powerfix".equals(context.getPackageName())
                || code == null || !code.matches("[0-9]{6}") || pairingPort < 0 || pairingPort > 65535) {
            throw new IOException("Invalid local pairing request");
        }
        Endpoint pairing = pairingPort == 0
                ? localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_PAIRING)
                : new Endpoint(InetAddress.getByAddress(new byte[]{127, 0, 0, 1}), pairingPort);

        PairIdentity identity = new PairIdentity();
        try {
            if (!identity.pair(pairing.address.getHostAddress(), pairing.port, code)) {
                throw new IOException("ADB pairing failed");
            }
            Endpoint connection = localEndpoint(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT);
            if (!identity.connect(connection.address.getHostAddress(), connection.port)) {
                throw new IOException("ADB connection failed");
            }
            AdbConnection shell = identity.getAdbConnection();
            if (!PowerFixSettings.hasPermission(context)) {
                runSetupCommand(shell, GRANT);
            }
            long deadline = SystemClock.elapsedRealtime() + 2_000;
            while (!PowerFixSettings.hasPermission(context) && SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(50);
            }
            if (!PowerFixSettings.hasPermission(context)) {
                throw new IOException("System did not grant WRITE_SECURE_SETTINGS");
            }
            return chooseGoogleWhenNeeded(context, shell);
        } finally {
            try {
                identity.disconnect();
            } catch (IOException ignored) { }
        }
    }

    private static Selection chooseGoogleWhenNeeded(Context context, AdbConnection shell) throws Exception {
        if (!PowerFixSettings.canChooseDefault(context) || !PowerFixSettings.allowsSelectingGoogle(context)) {
            return Selection.CURRENT;
        }
        if (!PowerFixSettings.googleIsAvailable(context)) {
            return Selection.GOOGLE_NOT_INSTALLED;
        }
        String step = "read role";
        try {
            String holder = runSetupCommand(shell, READ_ROLE).trim();
            if (!PowerFixSettings.GOOGLE_PACKAGE.equals(holder)) {
                if (!PowerFixSettings.allowsSelectingGoogle(context)) {
                    return Selection.CURRENT;
                }
                if (!PowerFixSettings.isUnsetOrXiaomiAssistant(holder)) {
                    return Selection.ROLE_CONFLICT;
                }
                step = "assign role";
                runSetupCommand(shell, SET_GOOGLE_ROLE);
                step = "verify role";
                holder = runSetupCommand(shell, READ_ROLE).trim();
                if (!PowerFixSettings.GOOGLE_PACKAGE.equals(holder)) {
                    return Selection.ROLE_NOT_CHANGED;
                }
            }
            step = "sync assistant component";
            return PowerFixSettings.syncAfterGoogleRoleSet(context) ? Selection.GOOGLE : Selection.CURRENT;
        } catch (IOException | IllegalStateException error) {
            Log.w("PowerFix", "Assistant setup failed at: " + step, error);
            return Selection.ROLE_NOT_CHANGED;
        }
    }

    private static Endpoint localEndpoint(Context context, String serviceType) throws Exception {
        ArrayBlockingQueue<Endpoint> endpoints = new ArrayBlockingQueue<>(1);
        AdbMdns discovery = new AdbMdns(context, serviceType, (address, port) -> {
            if (port > 0 && port <= 65535 && isLocal(address)) {
                endpoints.offer(new Endpoint(address, port));
            }
        });
        discovery.start();
        try {
            Endpoint endpoint = endpoints.poll(9, TimeUnit.SECONDS);
            if (endpoint == null || !isLocal(endpoint.address)) {
                throw new IOException("Local Android wireless debugging service was not found");
            }
            return endpoint;
        } finally {
            discovery.stop();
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
                connection.close();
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

    private static final class Endpoint {
        final InetAddress address;
        final int port;

        Endpoint(InetAddress address, int port) {
            this.address = address;
            this.port = port;
        }
    }

    private static final class PairIdentity extends AbsAdbConnectionManager {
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
            setApi(Build.VERSION.SDK_INT);
            setTimeout(6, TimeUnit.SECONDS);
            setThrowOnUnauthorised(true);
        }

        @Override protected PrivateKey getPrivateKey() { return key.getPrivate(); }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return "PowerFix"; }
    }

    private WirelessAdbSetup() { }
}
