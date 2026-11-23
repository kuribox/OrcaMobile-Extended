package ru.ytkab0bp.slicebeam.engine;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.os.Process;

import java.io.File;
import java.io.FileOutputStream;
import java.io.RandomAccessFile;
import java.io.StringWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Diagnostics for the ":engine" process.
 *
 * <p>Native crashes cannot be caught by any handler: a SIGSEGV inside libslic3r kills the process with
 * no Java trace at all, which is why the previous attempt "just crashed" with nothing to read. This
 * class keeps an own log and, on API 30+, reads the reason Android recorded for the last exit.
 */
public final class EngineLog {

    private static final String LOG_FILE = "engine.log";
    private static final String PANIC_FILE = "engine_panic.txt";
    private static final long MAX_LOG_BYTES = 128 * 1024;

    private EngineLog() {}

    public static File file(Context context) {
        return new File(context.getFilesDir(), LOG_FILE);
    }

    public static synchronized void write(Context context, String line) {
        try {
            File file = file(context);
            if (file.length() > MAX_LOG_BYTES) {
                // Keep the tail: the last crash is what matters, not the first one.
                String tail = readTail(file, MAX_LOG_BYTES / 2);
                FileOutputStream out = new FileOutputStream(file, false);
                out.write(tail.getBytes("UTF-8"));
                out.close();
            }
            FileOutputStream out = new FileOutputStream(file, true);
            String stamp = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date());
            out.write((stamp + " " + line + "\n").getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    private static String readTail(File file, long bytes) {
        try {
            RandomAccessFile raf = new RandomAccessFile(file, "r");
            long start = Math.max(0, raf.length() - bytes);
            raf.seek(start);
            byte[] buffer = new byte[(int) (raf.length() - start)];
            raf.readFully(buffer);
            raf.close();
            return new String(buffer, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    /** Writes the uncaught exception and takes the process down without touching the app screen. */
    public static void crash(Context context, Thread thread, Throwable throwable) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("FATAL in thread " + (thread == null ? "?" : thread.getName()));
            throwable.printStackTrace(pw);
            pw.flush();
            write(context, sw.toString());
            markPanic(context, "java_crash: " + throwable.getClass().getSimpleName()
                    + ": " + throwable.getMessage());
        } catch (Throwable ignored) {
        }
        try {
            Process.killProcess(Process.myPid());
        } catch (Throwable ignored) {
            Runtime.getRuntime().exit(1);
        }
    }

    /** Records why this process is about to die, so the next start can say it in the web page. */
    public static void markPanic(Context context, String reason) {
        try {
            FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), PANIC_FILE), false);
            out.write((reason + "\n").getBytes("UTF-8"));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    /** Reads and clears the panic marker. */
    public static String takePanic(Context context) {
        File file = new File(context.getFilesDir(), PANIC_FILE);
        if (!file.isFile()) return "";
        String text = readTail(file, 4096).trim();
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        return text;
    }

    /**
     * What Android recorded about the last death of this process, native crashes included. Empty when
     * the API does not expose it or there is nothing recorded.
     */
    public static String lastExitReason(Context context) {
        if (Build.VERSION.SDK_INT < 30) return "";
        try {
            ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return "";
            List<ApplicationExitInfo> list =
                    manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 8);
            if (list == null) return "";
            String processName = context.getPackageName() + ":engine";
            for (ApplicationExitInfo info : list) {
                if (!processName.equals(info.getProcessName())) continue;
                StringBuilder sb = new StringBuilder();
                sb.append("reason=").append(reasonName(info.getReason()));
                sb.append(" at=").append(info.getTimestamp());
                if (info.getDescription() != null) sb.append(" desc=").append(info.getDescription());
                if (info.getStatus() != 0) sb.append(" status=").append(info.getStatus());
                return sb.toString();
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static String reasonName(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "crash_native";
            case ApplicationExitInfo.REASON_CRASH: return "crash_java";
            case ApplicationExitInfo.REASON_SIGNALED: return "signaled";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "low_memory";
            case ApplicationExitInfo.REASON_ANR: return "anr";
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exit_self";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "user_requested";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "init_failure";
            case ApplicationExitInfo.REASON_OTHER: return "other";
            default: return "code_" + reason;
        }
    }
}
