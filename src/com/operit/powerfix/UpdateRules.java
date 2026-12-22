package com.operit.powerfix;

import java.net.URI;
import java.util.Locale;

final class UpdateRules {
    static final String REPO = "https://github.com/hanhuifate/PowerFix";
    static final String API = "https://api.github.com/repos/hanhuifate/PowerFix/releases/latest";
    static final long LIMIT = 128L * 1024 * 1024;
    private static int[] numbers(String tag) {
        if(tag==null || !tag.matches("v?[0-9]{1,6}(\\.[0-9]{1,6}){1,3}"))
            throw new IllegalArgumentException("version");
        String[] parts=tag.replaceFirst("^v","").split("\\.");
        int[] result=new int[4];
        for(int i=0;i<parts.length;i++) result[i]=Integer.parseInt(parts[i]);
        return result;
    }
    static int compare(String version,String local) {
        int[] a=numbers(version), b=numbers(local);
        for(int i=0;i<a.length;i++) if(a[i]!=b[i]) return Integer.compare(a[i],b[i]);
        return 0;
    }
    static String url(String tag) {
        numbers(tag);
        return REPO+"/releases/download/"+tag+"/PowerFix-v"+tag.replaceFirst("^v","")+".apk";
    }
    static String redirectTag(String location) {
        String prefix=REPO+"/releases/tag/";
        if(location==null || !location.startsWith(prefix)) throw new IllegalArgumentException();
        String tag=location.substring(prefix.length());
        numbers(tag);
        return tag;
    }
    static boolean assetHost(URI uri) {
        String host=uri.getHost();
        return "https".equalsIgnoreCase(uri.getScheme()) && host!=null && uri.getUserInfo()==null
                && (uri.getPort()==-1 || uri.getPort()==443)
                && ("release-assets.githubusercontent.com".equalsIgnoreCase(host)
                || "objects.githubusercontent.com".equalsIgnoreCase(host)
                || "github-releases.githubusercontent.com".equalsIgnoreCase(host));
    }
    static String hex(byte[] bytes) {
        StringBuilder out=new StringBuilder();
        for(byte b:bytes) out.append(String.format(Locale.ROOT,"%02x",b & 255));
        return out.toString();
    }
    private UpdateRules() {}
}
