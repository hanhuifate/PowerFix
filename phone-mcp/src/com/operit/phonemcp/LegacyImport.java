package com.operit.phonemcp;

import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.Bundle;
import java.util.*;
import org.json.JSONObject;

/** Explicit local transfer between same-signer apps. Never arm startup during import. */
final class LegacyImport {
    private static final String AUTHORITY="com.operit.powerfix.mcp.migration";
    static boolean available(Context c) {
        PackageManager pm=c.getPackageManager();
        ProviderInfo info=pm.resolveContentProvider(AUTHORITY,0);
        return info!=null && "com.operit.powerfix".equals(info.packageName)
                && pm.checkSignatures(c.getPackageName(),info.packageName)==PackageManager.SIGNATURE_MATCH;
    }
    static synchronized boolean copy(Context c, Set<String> available) throws Exception {
        if (!available(c) || NamedTunnel.configured(c)) throw new SecurityException();
        Bundle b=c.getContentResolver().call(Uri.parse("content://"+AUTHORITY),"import-v1",null,null);
        if (b==null || b.isEmpty()) return false;
        SortedSet<String> apps=new TreeSet<>();
        for (String pkg:b.getString("apps","").split(",")) {
            if (BridgeRules.allowed(pkg) && available.contains(pkg)) apps.add(pkg);
        }
        boolean fixed=b.containsKey("tunnel");
        boolean clicks=b.getBoolean("clicks");
        SharedPreferences prefs=c.getSharedPreferences("bridge_panel_profile",Context.MODE_PRIVATE);
        SharedPreferences.Editor edit=prefs.edit().putString("apps",android.text.TextUtils.join(",",apps))
                .putBoolean("direct",fixed || b.getBoolean("direct",true)).putBoolean("named",fixed)
                .putBoolean("clicks",clicks).putBoolean("auto",clicks && b.getBoolean("auto"))
                .putBoolean("keep",b.getBoolean("keep")).putBoolean("restore",fixed && b.getBoolean("restore"));
        if (fixed) NamedTunnel.importConfig(c,new JSONObject(b.getString("tunnel")),true);
        if (!edit.commit()) {
            if (fixed) NamedTunnel.forget(c);
            throw new java.io.IOException();
        }
        return true;
    }
    private LegacyImport() {}
}
