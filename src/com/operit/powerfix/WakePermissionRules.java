package com.operit.powerfix;

/** Only used on the K80 build family where these HyperOS operations were checked. */
final class WakePermissionRules {
    static final String COMMAND =
            "cmd appops get --user 0 com.google.android.googlequicksearchbox 10020; "
            + "cmd appops get --user 0 com.google.android.googlequicksearchbox 10021; "
            + "echo POWERFIX_SELF; cmd appops get --user 0 com.operit.powerfix 10021";
    static Boolean value(String raw, boolean self, int op) {
        if (raw==null) return null;
        String[] groups=raw.split("(?m)^POWERFIX_SELF\\r?$",-1);
        if(groups.length!=2) return null;
        String prefix="MIUIOP("+op+"): ";
        for(String line:groups[self?1:0].split("\\r?\\n")) {
            line=line.trim();
            if(!line.startsWith(prefix)) continue;
            String mode=line.substring(prefix.length()).split(";",2)[0].trim();
            if("allow".equals(mode)) return true;
            if("ignore".equals(mode) || "deny".equals(mode) || "errored".equals(mode)) return false;
        }
        return null;
    }
    static Boolean xiaoOff(String mode) {
        if("none".equals(mode)) return true;
        if("launch_voice_assistant".equals(mode)) return false;
        return null;
    }
    private WakePermissionRules() {}
}
