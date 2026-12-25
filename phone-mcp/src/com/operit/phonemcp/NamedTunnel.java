package com.operit.phonemcp;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** Only the connector credential is imported. Never import the Cloudflare account certificate. */
final class NamedTunnel {
    private static final String ALIAS = "phonemcp-named-v1";
    private static AtomicFile file(Context c) {
        return new AtomicFile(new File(c.getNoBackupFilesDir(), ALIAS));
    }
    static File incoming(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return null;
        File preferred = new File(dir, "phone-mcp-tunnel.json");
        if (preferred.isFile()) return preferred;
        File legacy = new File(dir, "powerfix-tunnel.json");
        return legacy.isFile() ? legacy : preferred;
    }
    static boolean configured(Context c) { return file(c).getBaseFile().isFile(); }

    private static SecretKey key(boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey k = (SecretKey)store.getKey(ALIAS, null);
        if (k != null) return k;
        if (!create) throw new IOException();
        KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
        return g.generateKey();
    }
    private static void save(Context c, JSONObject v) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(true));
        byte[] bytes = cipher.doFinal(v.toString().getBytes(StandardCharsets.UTF_8));
        if (cipher.getIV().length != 12) throw new IOException();
        AtomicFile f = file(c);
        FileOutputStream out = f.startWrite();
        try {
            out.write(cipher.getIV());
            out.write(bytes);
            f.finishWrite(out);
        } catch (Exception e) { f.failWrite(out); throw e; }
    }
    private static JSONObject load(Context c) throws Exception {
        byte[] bytes = file(c).readFully();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,bytes,0,12));
        return new JSONObject(new String(cipher.doFinal(bytes,12,bytes.length-12),StandardCharsets.UTF_8));
    }
    static synchronized void forget(Context c) { file(c).delete(); }

    static synchronized void provision(Context c) throws Exception {
        File f = incoming(c);
        if (configured(c) || f == null || !f.isFile() || f.length()>4096) throw new IOException();
        byte[] b = new byte[(int)f.length()];
        try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(b); }
        if (!f.delete()) throw new IOException();
        JSONObject input = new JSONObject(new String(b,StandardCharsets.UTF_8));
        String host = input.getString("host"), id = input.getString("TunnelID");
        String tag = input.getString("AccountTag"), secret = input.getString("TunnelSecret");
        if (!BridgeRules.validHost(host) || !UUID.fromString(id).toString().equals(id)
                || !tag.matches("[a-f0-9]{32}") || !secret.matches("[A-Za-z0-9+/]{43}=")) throw new IOException();
        JSONObject credentials = new JSONObject().put("AccountTag",tag).put("TunnelID",id).put("TunnelSecret",secret);
        save(c,new JSONObject().put("host",host).put("credentials",credentials));
    }
    static String newKey() {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        return Base64.encodeToString(raw,Base64.NO_WRAP|Base64.NO_PADDING|Base64.URL_SAFE);
    }
    static synchronized JSONObject forApp(Context c,String target) throws Exception {
        JSONObject obj = load(c);
        if (!target.equals(obj.optString("app"))) {
            obj.put("app",target).put("key",newKey());
            save(c,obj);
        }
        return obj;
    }
}
