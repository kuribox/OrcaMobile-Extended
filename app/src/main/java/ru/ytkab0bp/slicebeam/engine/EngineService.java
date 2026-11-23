package ru.ytkab0bp.slicebeam.engine;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import ru.ytkab0bp.slicebeam.R;
import ru.ytkab0bp.slicebeam.SliceBeam;

/**
 * Hosts the local server, in the ":engine" process declared in the manifest.
 *
 * <p>Foreground service for two practical reasons: Android stops sockets of frozen background
 * processes, and the Wi-Fi radio sleeps unless a lock is held. All the actual work happens in
 * {@link RemotePlate} on its own thread; this class only owns the lifecycle.
 */
public class EngineService extends Service {

    public static final String ACTION_START = "ru.ytkab0bp.slicebeam.ENGINE_START";
    public static final String ACTION_STOP = "ru.ytkab0bp.slicebeam.ENGINE_STOP";
    public static final String EXTRA_TOKEN = "token";
    public static final String EXTRA_PORT = "port";

    private static final String CHANNEL = "orcam_engine";
    private static final int NOTIFICATION_ID = 0x0CA2;
    private static final String PREFS = "orcam_engine";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_PORT = "port";
    private static final long IDLE_LIMIT_MS = 30L * 60L * 1000L;

    private static volatile boolean running;

    private EngineQueue queue;
    private SliceJob job;
    private RemotePlate plate;
    private HttpApi api;
    private WifiManager.WifiLock wifiLock;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable idleCheck = new Runnable() {
        @Override
        public void run() {
            if (api != null && api.getIdleMillis() > IDLE_LIMIT_MS) {
                EngineLog.write(EngineService.this, "stopping: 30 minutes without requests");
                stopSelf();
                return;
            }
            EngineState.markRunning(EngineService.this);
            handler.postDelayed(this, 60_000L);
        }
    };

    // ------------------------------------------------------------------ public API (main process)

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context context) {
        Intent intent = new Intent(context, EngineService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_TOKEN, token(context))
                .putExtra(EXTRA_PORT, port(context));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, EngineService.class));
        // Say it right away: a dead process leaves its heartbeat behind, and "stop" has to look like it
        // did something even when there was nothing left to stop.
        EngineState.markStopped(context);
    }

    public static String token(Context context) {
        android.content.SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String stored = prefs.getString(KEY_TOKEN, null);
        if (stored != null && stored.length() >= 8) return stored;
        return rotateToken(context);
    }

    public static String rotateToken(Context context) {
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_TOKEN, token).apply();
        return token;
    }

    /** Port the server listens on. Editable from Settings; 8080 unless changed. */
    public static int port(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_PORT, HttpApi.DEFAULT_PORT);
    }

    public static void setPort(Context context, int port) {
        int safe = port < 1024 || port > 65535 ? HttpApi.DEFAULT_PORT : port;
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putInt(KEY_PORT, safe).apply();
    }

    /**
     * Every IPv4 address of the phone, Wi-Fi first, as "interface · address". A phone with Wi-Fi and
     * mobile data up has several, and the one that works from the PC is not always the first.
     */
    public static List<String> addresses() {
        List<String> wifi = new ArrayList<>();
        List<String> other = new ArrayList<>();
        try {
            List<NetworkInterface> interfaces = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface network : interfaces) {
                if (!network.isUp() || network.isLoopback()) continue;
                String name = network.getName();
                if (name == null || name.startsWith("rmnet") || name.startsWith("dummy")) continue;
                for (InetAddress address : Collections.list(network.getInetAddresses())) {
                    if (!(address instanceof Inet4Address) || address.isLoopbackAddress()) continue;
                    String entry = name + " · " + address.getHostAddress();
                    if (name.startsWith("wlan") || name.startsWith("ap") || name.startsWith("eth")) {
                        wifi.add(entry);
                    } else {
                        other.add(entry);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        wifi.addAll(other);
        return wifi;
    }

    /** The address the page is reachable at from another machine (null when there is no Wi-Fi/LAN). */
    public static String localAddress() {
        List<String> all = addresses();
        if (all.isEmpty()) return null;
        String first = all.get(0);
        int dot = first.indexOf('·');
        return dot < 0 ? first : first.substring(dot + 1).trim();
    }

    public static String url(Context context) {
        return url(context, localAddress());
    }

    public static String url(Context context, String host) {
        String address = host == null || host.isEmpty() ? "127.0.0.1" : host;
        return String.format(Locale.ROOT, "http://%s:%d/?t=%s",
                address, port(context), token(context));
    }

    // ------------------------------------------------------------------ lifecycle

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (api != null) {
            notifyForeground();
            return START_STICKY;
        }
        startForegroundSafely();
        try {
            String token = intent != null && intent.getStringExtra(EXTRA_TOKEN) != null
                    ? intent.getStringExtra(EXTRA_TOKEN) : token(this);
            ensureWebAssets();

            String previous = EngineLog.takePanic(this);
            String exit = EngineLog.lastExitReason(this);
            EngineLog.write(this, "starting (pid " + android.os.Process.myPid()
                    + ", previous panic: " + (previous.isEmpty() ? "none" : previous)
                    + ", last exit: " + (exit.isEmpty() ? "unknown" : exit) + ")");

            queue = new EngineQueue();
            job = new SliceJob();
            plate = new RemotePlate(this, queue, job);
            int port = intent != null && intent.getIntExtra(EXTRA_PORT, 0) > 0
                    ? intent.getIntExtra(EXTRA_PORT, 0) : port(this);
            api = new HttpApi(port, plate, queue, job,
                    new File(getFilesDir(), "web"), new File(getCacheDir(), "uploads"), token);
            running = true;
            keepAwake(true);
            EngineState.markRunning(this);
            handler.postDelayed(idleCheck, 60_000L);
            notifyForeground();
        } catch (Throwable t) {
            EngineLog.write(this, "start failed: " + t);
            String reason = t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage());
            EngineState.markError(this, reason);
            notifyMessage(getString(R.string.EngineFailed, reason));
            android.widget.Toast.makeText(getApplicationContext(),
                    getString(R.string.EngineFailed, reason), android.widget.Toast.LENGTH_LONG).show();
            stopSelf();
        }
        // Sticky: if Android kills the process (low memory, native crash) it comes back by itself.
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Swiping the app away should not keep the phone listening on port 8080.
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        EngineLog.write(this, "stopping");
        EngineState.markStopped(this);
        if (api != null) {
            api.shutdown();
            api = null;
        }
        if (queue != null) {
            queue.shutdown();
            queue = null;
        }
        if (plate != null) {
            plate = null;
        }
        keepAwake(false);
        super.onDestroy();
    }

    // ------------------------------------------------------------------ helpers

    private void keepAwake(boolean enable) {
        try {
            if (enable && wifiLock == null) {
                WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wifi != null) {
                    wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "orcam:engine");
                    wifiLock.acquire();
                }
            }
            if (enable && wakeLock == null) {
                PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (power != null) {
                    wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "orcam:engine");
                    wakeLock.acquire(2L * 60L * 60L * 1000L);
                }
            }
        } catch (Throwable ignored) {
        }
        if (!enable) {
            try {
                if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
            } catch (Throwable ignored) {
            }
            try {
                if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            } catch (Throwable ignored) {
            }
            wifiLock = null;
            wakeLock = null;
        }
    }

    private void startForegroundSafely() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null && manager.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL,
                        getString(R.string.EngineChannel), NotificationManager.IMPORTANCE_LOW);
                channel.setShowBadge(false);
                manager.createNotificationChannel(channel);
            }
        }
        Notification notification = buildNotification(getString(R.string.EngineStarting));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Required since Android 14 when the manifest declares a foreground service type:
            // the two-argument call is treated as "no type" and throws, which used to kill the
            // service right here and leave the row saying "off".
            startForeground(NOTIFICATION_ID, notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    private Notification buildNotification(String text) {
        Intent stop = new Intent(this, EngineService.class).setAction(ACTION_STOP);
        PendingIntent stopIntent = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.printer_outline_28)
                .setContentTitle(getString(R.string.EngineTitle))
                .setContentText(text)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, getString(R.string.EngineStop), stopIntent)
                .build();
    }

    private void notifyForeground() {
        String host = localAddress();
        String text = host == null
                ? getString(R.string.EngineNoWifi)
                : String.format(Locale.ROOT, "http://%s:%d", host, port(this));
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(text));
    }

    private void notifyMessage(String text) {
        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID + 1, new NotificationCompat.Builder(this, CHANNEL)
                    .setSmallIcon(R.drawable.printer_outline_28)
                    .setContentTitle(getString(R.string.EngineTitle))
                    .setContentText(text)
                    .setAutoCancel(true)
                    .build());
        }
    }

    /** NanoHTTPD serves plain files, not APK assets: assets/web is copied to filesDir/web. */
    private void ensureWebAssets() throws Exception {
        copyAssetTree("web", new File(getFilesDir(), "web"));
    }

    private void copyAssetTree(String asset, File target) throws Exception {
        String[] children = getAssets().list(asset);
        if (children != null && children.length > 0) {
            if (!target.exists() && !target.mkdirs()) throw new IllegalStateException("no dir " + target);
            for (String child : children) {
                copyAssetTree(asset + "/" + child, new File(target, child));
            }
            return;
        }
        File parent = target.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IllegalStateException("no dir " + parent);
        }
        try (InputStream in = getAssets().open(asset);
             OutputStream out = new FileOutputStream(target, false)) {
            byte[] buffer = new byte[32 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }
    }
}
