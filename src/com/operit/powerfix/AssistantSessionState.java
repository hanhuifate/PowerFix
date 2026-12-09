package com.operit.powerfix;

import android.Manifest;
import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AssistantSessionState {
    private static final String PACKAGE = PowerFixSettings.GOOGLE_PACKAGE;
    private static final String SEARCH = PACKAGE + ":search";
    private static final String INTERACTOR = PACKAGE + ":interactor";
    private static final long EXIT_MAX_AGE_MS = 30_000;
    private static final int DUMP_MAX_BYTES = 128 * 1024;
    private static final long DUMP_TIMEOUT_MS = 750;
    private static final Pattern COMPONENT = Pattern.compile("(?m)^  mComponent=(\\S+)");
    private static final Pattern ACTIVE = Pattern.compile("(?m)^  Active session: *(.*)");
    private static final Pattern BOUND = Pattern.compile("(?m)^    mBound=true(?:\\s|$)");
    private static final Pattern TOKEN = Pattern.compile("\\bmToken=(\\S+)");
    private static final Pattern RUNNING = Pattern.compile(
            "(?m)^\\s*\\*APP\\* UID (\\d+) ProcessRecord\\{[^}\\r\\n]*?\\s([1-9]\\d*):([^/\\s}]+)[/ }]");

    // A missing process in an unprivileged process list is not evidence of an exit.
    static ApplicationExitInfo findStaleSession(Context context, String expectedComponent, String source) {
        if (Build.VERSION.SDK_INT < 30
                || context.checkSelfPermission(Manifest.permission.DUMP) != PackageManager.PERMISSION_GRANTED) {
            return null;
        }

        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            int uid = context.getPackageManager().getApplicationInfo(PACKAGE, 0).uid;
            ApplicationExitInfo searchExit = null;
            ApplicationExitInfo interactorExit = null;
            long now = System.currentTimeMillis();
            for (ApplicationExitInfo exit : manager.getHistoricalProcessExitReasons(PACKAGE, 0, 16)) {
                long age = now - exit.getTimestamp();
                if (exit.getRealUid() != uid || exit.getPid() <= 0 || age < 0 || age > EXIT_MAX_AGE_MS) {
                    continue;
                }
                if (SEARCH.equals(exit.getProcessName()) && searchExit == null) {
                    searchExit = exit;
                }
                if (INTERACTOR.equals(exit.getProcessName()) && interactorExit == null) {
                    interactorExit = exit;
                }
            }
            if (searchExit == null && interactorExit == null) {
                return null;
            }

            String token = boundSessionToken(dump("voiceinteraction"), expectedComponent);
            if (token == null) {
                log(source, "SKIP_NO_CONFIRMED_BOUND_SESSION");
                return null;
            }
            String processes = dump("activity", "processes", PACKAGE);
            if (!processes.startsWith("ACTIVITY MANAGER RUNNING PROCESSES")
                    || !processes.contains("All known processes:") || processes.contains("Permission Denial")) {
                log(source, "SKIP_PROCESS_STATE_UNKNOWN");
                return null;
            }
            if (searchExit != null && isRunning(processes, uid, SEARCH)) {
                searchExit = null;
            }
            if (interactorExit != null && isRunning(processes, uid, INTERACTOR)) {
                interactorExit = null;
            }
            ApplicationExitInfo exited = interactorExit != null ? interactorExit : searchExit;
            if (exited == null || !token.equals(boundSessionToken(dump("voiceinteraction"), expectedComponent))) {
                log(source, "SKIP_SESSION_OR_PROCESS_CHANGED");
                return null;
            }
            log(source, "CONFIRMED_EXIT_WITH_BOUND_SESSION");
            return exited;
        } catch (Exception error) {
            if (error instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log(source, "SKIP_DIAGNOSTICS_UNAVAILABLE");
            return null;
        }
    }

    static String boundSessionToken(String dump, String expectedComponent) {
        Matcher component = COMPONENT.matcher(dump);
        if (!component.find() || !expectedComponent.equals(component.group(1))) {
            return null;
        }
        Matcher active = ACTIVE.matcher(dump);
        if (!active.find()) {
            return null;
        }
        // The Google service has its own mBound field. Only inspect the active session block.
        int end = active.end();
        while (end < dump.length() && dump.startsWith("\n    ", end)) {
            int next = dump.indexOf('\n', end + 1);
            end = next >= 0 ? next : dump.length();
        }
        String block = dump.substring(active.start(), end);
        Matcher token = TOKEN.matcher(block);
        return BOUND.matcher(block).find() && token.find() ? token.group(1) : null;
    }

    static boolean isRunning(String dump, int uid, String name) {
        Matcher processes = RUNNING.matcher(dump);
        while (processes.find()) {
            if (Integer.toString(uid).equals(processes.group(1)) && name.equals(processes.group(3))) {
                return true;
            }
        }
        return false;
    }

    private static String dump(String... service) throws Exception {
        String[] command = new String[3 + service.length];
        command[0] = "/system/bin/dumpsys";
        command[1] = "-t";
        command[2] = "1";
        System.arraycopy(service, 0, command, 3, service.length);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        FutureTask<String> output = new FutureTask<>(() -> {
            try (InputStream input = process.getInputStream()) {
                ByteArrayOutputStream result = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (result.size() + count > DUMP_MAX_BYTES) {
                        throw new IOException("Diagnostic output exceeded limit");
                    }
                    result.write(buffer, 0, count);
                }
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            }
        });
        try {
            new Thread(output, "PowerFix-Diagnostics").start();
            String result = output.get(DUMP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            if (!process.waitFor(100, TimeUnit.MILLISECONDS) || process.exitValue() != 0) {
                throw new IOException("Diagnostic command failed");
            }
            return result;
        } finally {
            process.destroyForcibly();
            output.cancel(true);
        }
    }

    private static void log(String source, String result) {
        android.util.Log.i(PowerFixSettings.TAG, "[reset] " + source + " step=session_check result=" + result);
    }

    private AssistantSessionState() { }
}
