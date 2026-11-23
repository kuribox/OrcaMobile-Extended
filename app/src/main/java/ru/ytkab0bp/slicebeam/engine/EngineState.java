package ru.ytkab0bp.slicebeam.engine;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * State of the server, readable from the app process.
 *
 * <p>The real flag lives in the ":engine" process and a static cannot cross that boundary. A small
 * heartbeat file does: the service rewrites it every minute, and a heartbeat older than three minutes
 * means the process is gone even if it was killed without a chance to clean up. Failures are written
 * here too, with the reason, so the settings screen can say what went wrong instead of just "off".
 */
public final class EngineState {

    private static final String FILE = "engine_state.txt";
    private static final long STALE_MS = 3 * 60 * 1000L;

    private EngineState() {}

    public static void markRunning(Context context) {
        write(context, "running " + System.currentTimeMillis());
    }

    public static void markStopped(Context context) {
        write(context, "stopped " + System.currentTimeMillis());
    }

    public static void markError(Context context, String reason) {
        String clean = reason == null ? "error" : reason.replace('\n', ' ').replace('\r', ' ').trim();
        write(context, "error " + System.currentTimeMillis() + " " + clean);
    }

    private static void write(Context context, String content) {
        try {
            FileOutputStream out = new FileOutputStream(new File(context.getFilesDir(), FILE), false);
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable ignored) {
        }
    }

    private static String[] read(Context context) {
        try {
            File file = new File(context.getFilesDir(), FILE);
            if (!file.isFile()) return null;
            byte[] buffer = new byte[1024];
            FileInputStream in = new FileInputStream(file);
            int read = in.read(buffer);
            in.close();
            if (read <= 0) return null;
            return new String(buffer, 0, read, StandardCharsets.UTF_8).trim().split("\\s+", 3);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean isRunning(Context context) {
        try {
            String[] parts = read(context);
            if (parts == null || parts.length < 2 || !"running".equals(parts[0])) return false;
            long stamp = Long.parseLong(parts[1]);
            return System.currentTimeMillis() - stamp < STALE_MS;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Reason of the last failed start, or empty when the last attempt did not fail. */
    public static String lastError(Context context) {
        String[] parts = read(context);
        if (parts == null || !"error".equals(parts[0])) return "";
        return parts.length > 2 ? parts[2] : "";
    }

    /**
     * True when something is actually listening on the port. The state file can be a leftover from a
     * process that died, so "says running" is not the same as "is running": this is the honest check.
     * Blocking (up to ~400 ms): call it off the UI thread.
     */
    public static boolean probe(int port) {
        java.net.Socket socket = new java.net.Socket();
        try {
            socket.connect(new java.net.InetSocketAddress("127.0.0.1", port), 400);
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    /** "running" / "stopped" / "error" as last written, without the timestamp. */
    public static String lastState(Context context) {
        String[] parts = read(context);
        return parts == null ? "" : parts[0];
    }
}
