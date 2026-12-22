package com.operit.powerfix;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Date;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One local ADB identity for both operations. Only accessible after user unlock.
 * Conscrypt needs a regular RSA key, so Android Keystore holds the wrapping key. */
final class AdbIdentity {
    private static final String STORE = "AndroidKeyStore";
    private static final String ALIAS = "powerfix.local-adb.v1";
    private static final String AES = "AES/GCM/NoPadding";
    final PrivateKey key;
    final X509Certificate certificate;

    private AdbIdentity(PrivateKey key, X509Certificate certificate) {
        this.key = key;
        this.certificate = certificate;
    }

    private static AtomicFile file(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "local-adb-v1"));
    }

    static boolean saved(Context context) {
        return file(context).getBaseFile().isFile();
    }

    static AdbIdentity create() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        X500Name name = new X500Name("CN=PowerFix");
        long now = System.currentTimeMillis();
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(name,
                new BigInteger(128, new SecureRandom()).setBit(127),
                new Date(now - 60_000), new Date(now + 3650L * 86_400_000), name, pair.getPublic());
        return new AdbIdentity(pair.getPrivate(), new JcaX509CertificateConverter().getCertificate(
                builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate()))));
    }

    private static SecretKey wrappingKey(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance(STORE);
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key != null) return key;
        if (!create) throw new IOException("No device key");
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    static AdbIdentity load(Context context) throws Exception {
        return decode(file(context).readFully(), wrappingKey(false));
    }

    void save(Context context) throws Exception {
        byte[] bytes = encode(wrappingKey(true));
        AtomicFile dest = file(context);
        FileOutputStream out = dest.startWrite();
        try {
            out.write(bytes);
            dest.finishWrite(out);
        } catch (Exception error) {
            dest.failWrite(out);
            throw error;
        }
    }

    // 12-byte IV followed by authenticated ciphertext of length + DER certificate + PKCS#8 key.
    byte[] encode(SecretKey secret) throws Exception {
        Cipher cipher = Cipher.getInstance(AES);
        cipher.init(Cipher.ENCRYPT_MODE, secret);
        byte[] iv = cipher.getIV();
        if (iv.length != 12) throw new IOException("Unexpected IV length");
        byte[] cert = certificate.getEncoded();
        byte[] pk = key.getEncoded();
        byte[] plain = new byte[4 + cert.length + pk.length];
        try {
            ByteBuffer.wrap(plain).putInt(cert.length).put(cert).put(pk);
            byte[] result = Arrays.copyOf(iv, iv.length + cipher.getOutputSize(plain.length));
            cipher.doFinal(plain, 0, plain.length, result, iv.length);
            return result;
        } finally {
            Arrays.fill(pk, (byte) 0);
            Arrays.fill(plain, (byte) 0);
        }
    }

    static AdbIdentity decode(byte[] bytes, SecretKey secret) throws Exception {
        if (bytes.length <= 28 || bytes.length > 16384) throw new IOException("Invalid identity");
        Cipher cipher = Cipher.getInstance(AES);
        cipher.init(Cipher.DECRYPT_MODE, secret, new GCMParameterSpec(128, bytes, 0, 12));
        byte[] plain = cipher.doFinal(bytes, 12, bytes.length - 12);
        try {
            int n = ByteBuffer.wrap(plain).getInt();
            if (n < 1 || n >= plain.length - 4) throw new IOException("Invalid identity");
            ByteArrayInputStream input = new ByteArrayInputStream(plain, 4, n);
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(input);
            cert.checkValidity();
            byte[] pk = Arrays.copyOfRange(plain, 4 + n, plain.length);
            try {
                return new AdbIdentity(KeyFactory.getInstance("RSA")
                        .generatePrivate(new PKCS8EncodedKeySpec(pk)), cert);
            } finally {
                Arrays.fill(pk, (byte) 0);
            }
        } finally {
            Arrays.fill(plain, (byte) 0);
        }
    }
}
