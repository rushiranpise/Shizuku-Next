package rikka.shizuku.server;

import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Appends this server's own account of starting up to the file the manager reads.
 *
 * The manager cannot see this process. A start whose server never got going and one whose
 * server ran and then failed to hand the binder over are the same 60 second timeout from the
 * manager's side, and the logcat this process writes to needs a reader an app does not have.
 * The starter also writes this file. During adb boot its transcript may arrive after
 * the first server lines, so both writers tag every line with the same attempt ID.
 *
 * Best effort throughout: this cannot be allowed to affect a start. The server runs as root,
 * the system uid or the adb shell, depending on how it was started, and which of the two
 * directories it may write is not the same for all three.
 */
public class ServerLog {

    private static final String TAG = "ShizukuServerLog";

    // External storage can be slow or locked at boot. Never block a binder thread on
    // file creation or date formatting. Logcat still receives every event immediately.
    private static final ThreadPoolExecutor WRITER = new ThreadPoolExecutor(0, 1, 10,
            TimeUnit.SECONDS, new ArrayBlockingQueue<>(256),
            task -> new Thread(task, "ShizukuLog"), new ThreadPoolExecutor.DiscardPolicy());
    private static ServerLogFile file;

    /** Whether the last attempt to write the file failed, so that a failure is said once and not at every line. */
    private static boolean writeFailed;

    /** When this class was first used, which is the first line of [main]: the zero of [phase]. */
    private static final long STARTED_AT = SystemClock.uptimeMillis();

    /**
     * A line saying how far into start-up the server is, in milliseconds since it entered main.
     *
     * Where the eleven seconds from the starter's exec to the first binder go is a question about
     * phases, and the manager's log only has wall-clock time for the lines it writes itself. One
     * short line per phase is the measurement.
     */
    public static void phase(String what) {
        mark("+" + (SystemClock.uptimeMillis() - STARTED_AT) + " ms " + what + StartupTrace.stamp());
    }

    /**
     * Says [message] in the logcat, and appends it to the manager's file when the file can be
     * reached.
     *
     * The logcat first and always: a server started before the first unlock cannot write the file
     * (the storage it lives in is not there yet), and this used to return before logging at all,
     * so such a server left no account of itself anywhere. The file is tried again at the next
     * line rather than given up on, since the same server can reach it a minute later.
     */
    public static void mark(String message) {
        Log.i(TAG, message);
        long now = System.currentTimeMillis();
        try {
            WRITER.execute(() -> append(now, message));
        } catch (Throwable ignored) {
            // Diagnostics must not prevent startup.
        }
    }

    static void fatal(String message) {
        Log.e(TAG, message);
        append(System.currentTimeMillis(), message);
    }

    private static synchronized void append(long now, String message) {
        try {
            if (file == null) {
                String pkg = ShizukuService.MANAGER_APPLICATION_ID;
                if (pkg == null || pkg.isEmpty()) return;
                file = new ServerLogFile(new File("/storage/emulated/0/Android"), pkg);
            }
            String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date(now)) + " server(" + Process.myPid() + "): " + message;
            file.append(ServerLogFile.format(System.getProperty("shizuku.log.attempt", ""), line));
            writeFailed = false;
        } catch (Throwable tr) {
            if (!writeFailed) {
                writeFailed = true;
                Log.w(TAG, "Couldn't append to the manager's log; will try again", tr);
            }
        }
    }
}
