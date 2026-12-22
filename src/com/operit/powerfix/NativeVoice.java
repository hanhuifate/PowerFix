package com.operit.powerfix;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

/** Observe the Google app, never request its privileges or infer Voice Match enrollment. */
final class NativeVoice {
    enum Access { GRANTED, DENIED, UNKNOWN }

    enum State {
        MISSING, DISABLED, SERVICE_MISSING, SYSTEM_REQUIRED, SYSTEM_RESTRICTED,
        SELECT_GOOGLE, SYNC_SERVICE, MICROPHONE, CHECK_GOOGLE, UNREADABLE
    }

    private static final String GOOGLE = PowerFixSettings.GOOGLE_PACKAGE;
    private static final String MANAGE = "android.permission.MANAGE_HOTWORD_DETECTION";
    private static final String CAPTURE = "android.permission.CAPTURE_AUDIO_HOTWORD";
    private static final String TRIGGER = "android.permission.MANAGE_SOUND_TRIGGER";
    private static final String MIC = "android.permission.RECORD_AUDIO";

    boolean preinstalled;
    boolean selected;
    boolean linked;
    Access manager = Access.UNKNOWN;
    Access capture = Access.UNKNOWN;
    Access trigger = Access.UNKNOWN;
    Access mic = Access.UNKNOWN;
    State state = State.UNREADABLE;

    static NativeVoice read(Context context) {
        NativeVoice info = new NativeVoice();
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo google = pm.getPackageInfo(GOOGLE, PackageManager.GET_PERMISSIONS
                    | PackageManager.MATCH_DISABLED_COMPONENTS);
            ApplicationInfo app = google.applicationInfo;
            if (app == null) {
                return info;
            }
            if (!app.enabled) {
                info.state = State.DISABLED;
                return info;
            }
            info.preinstalled = (app.flags
                    & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            info.manager = Build.VERSION.SDK_INT >= 31 ? permission(google, MANAGE) : Access.UNKNOWN;
            info.capture = permission(google, CAPTURE);
            info.trigger = permission(google, TRIGGER);
            info.mic = permission(google, MIC);
            info.selected = PowerFixSettings.googleIsSelected(context);
            info.linked = info.selected && PowerFixSettings.serviceMatchesAssistant(context);
            info.state = info.decide(PowerFixSettings.googleIsAvailable(context));
        } catch (PackageManager.NameNotFoundException missing) {
            info.state = State.MISSING;
        } catch (SecurityException inaccessible) {
            info.state = State.UNREADABLE;
        }
        return info;
    }

    private static Access permission(PackageInfo info, String permission) {
        return access(info.requestedPermissions, info.requestedPermissionsFlags, permission);
    }

    static Access access(String[] names, int[] flags, String permission) {
        if (names != null && flags != null) {
            for (int i = 0; i < Math.min(names.length, flags.length); i++) {
                if (permission.equals(names[i])) {
                    return (flags[i] & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                            ? Access.GRANTED : Access.DENIED;
                }
            }
        }
        // Missing from this Google build or hidden by the ROM. Do not infer a denial.
        return Access.UNKNOWN;
    }

    boolean canShowPanel() {
        return state != State.SYSTEM_REQUIRED && state != State.SYSTEM_RESTRICTED;
    }

    State decide(boolean serviceAvailable) {
        if (manager == Access.DENIED && !preinstalled) {
            return State.SYSTEM_REQUIRED;
        }
        if (manager == Access.DENIED || capture == Access.DENIED) {
            return State.SYSTEM_RESTRICTED;
        }
        if (!serviceAvailable) {
            return State.SERVICE_MISSING;
        }
        if (!selected) {
            return State.SELECT_GOOGLE;
        }
        if (!linked) {
            return State.SYNC_SERVICE;
        }
        if (mic == Access.DENIED) {
            return State.MICROPHONE;
        }
        // No public API reports Google account eligibility, enrollment or an active detector.
        return State.CHECK_GOOGLE;
    }
}
