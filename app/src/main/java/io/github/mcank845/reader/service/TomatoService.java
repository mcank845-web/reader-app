package io.github.mcank845.reader.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import io.github.mcank845.reader.R;
import io.github.mcank845.reader.data.AppPrefs;
import io.github.mcank845.reader.ui.DownloadActivity;
import io.github.mcank845.reader.util.TomatoAutoImporter;

/**
 * Foreground service hosting TomatoNovelDownloader (arm64 Rust binary).
 * - Launches libtomato.so from nativeLibraryDir with --server --data-dir <dir> [--password <pwd>]
 * - Fixed port 18423 (no --port flag in v2.5.2)
 * - Drains stdout/stderr on a daemon thread without logging book titles/contents/passwords
 * - Supports START, RESTART, and STOP actions cleanly
 */
public class TomatoService extends Service {
    private static final String TAG = "TomatoService";
    public static final int WEB_PORT = 18423;
    public static final String WEB_URL = "http://127.0.0.1:" + WEB_PORT + "/";

    public static final String ACTION_START = "io.github.mcank845.reader.action.TOMATO_START";
    public static final String ACTION_RESTART = "io.github.mcank845.reader.action.TOMATO_RESTART";
    public static final String ACTION_STOP = "io.github.mcank845.reader.action.TOMATO_STOP";

    private static final String CHANNEL_ID = "tomato_downloader";
    private static final int NOTIF_ID = 18423;

    private static volatile boolean sRunning = false;
    private static volatile String sLastError = "";
    private static final java.util.concurrent.atomic.AtomicInteger sStartGeneration =
            new java.util.concurrent.atomic.AtomicInteger(0);

    private final Object processLock = new Object();
    private Process process;
    private Thread drainThread;
    private ScheduledExecutorService autoImportScheduler;

    public static boolean isRunning() {
        return sRunning;
    }

    public static int getStartGeneration() {
        return sStartGeneration.get();
    }

    public static String getLastError() {
        return sLastError;
    }

    public static void start(Context ctx) {
        Intent intent = new Intent(ctx, TomatoService.class);
        intent.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
    }

    public static void restart(Context ctx) {
        Intent intent = new Intent(ctx, TomatoService.class);
        intent.setAction(ACTION_RESTART);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
    }

    public static void stop(Context ctx) {
        Intent intent = new Intent(ctx, TomatoService.class);
        intent.setAction(ACTION_STOP);
        ctx.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        Notification notif = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable t) {
            io.github.mcank845.reader.util.SafeLog.e(TAG, "startForeground failed", t);
            stopSelf();
            return;
        }
        autoImportScheduler = Executors.newSingleThreadScheduledExecutor();
        autoImportScheduler.scheduleWithFixedDelay(() -> {
            try {
                TomatoAutoImporter.scanAndImport(getApplicationContext());
            } catch (Throwable ignored) {
            }
        }, 10, 15, TimeUnit.SECONDS);
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        io.github.mcank845.reader.util.SafeLog.w(TAG, "FGS timeout reached, stopping cleanly");
        stopTomatoProcess();
        stopSelf(startId);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopTomatoProcess();
            sRunning = false;
            sLastError = "";
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_RESTART.equals(action)) {
            stopTomatoProcess();
            startTomatoProcess();
            return START_STICKY;
        }
        synchronized (processLock) {
            if (process == null || !process.isAlive()) {
                startTomatoProcess();
            }
        }
        return START_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (autoImportScheduler != null) {
            autoImportScheduler.shutdownNow();
            autoImportScheduler = null;
        }
        stopTomatoProcess();
        sRunning = false;
        super.onDestroy();
    }

    private void startTomatoProcess() {
        synchronized (processLock) {
            sLastError = "";
            cleanupOrphanTomatoProcesses();
            if (isLocalPortInUse(WEB_PORT)) {
                io.github.mcank845.reader.util.SafeLog.w(TAG, "port " + WEB_PORT + " still in use before start");
            }
            String nativeDir = getApplicationInfo().nativeLibraryDir;
            File bin = new File(nativeDir, "libtomato.so");
            if (!bin.exists()) {
                sRunning = false;
                sLastError = "未找到 libtomato.so（请确认设备为 arm64-v8a 且已开启 extractNativeLibs）";
                Log.e(TAG, "libtomato.so missing in nativeLibraryDir");
                return;
            }
            if (!bin.canExecute()) {
                //noinspection ResultOfMethodCallIgnored
                bin.setExecutable(true, false);
            }

            String dataDirPath = AppPrefs.getTomatoDataDir(this);
            File dataDir = new File(dataDirPath);
            if (!dataDir.exists() && !dataDir.mkdirs()) {
                File fallback = new File(getFilesDir(), "tomato");
                if (!fallback.exists() && !fallback.mkdirs()) {
                    sRunning = false;
                    sLastError = "无法创建 Tomato 数据目录";
                    Log.e(TAG, "failed to create tomato data directory");
                    return;
                }
                dataDir = fallback;
            }

            List<String> cmd = new ArrayList<>();
            cmd.add(bin.getAbsolutePath());
            cmd.add("--server");
            cmd.add("--data-dir");
            cmd.add(dataDir.getAbsolutePath());

            String password = AppPrefs.getTomatoPassword(this);
            if (password != null && !password.isEmpty()) {
                cmd.add("--password");
                cmd.add(password);
            }

            try {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(dataDir);
                pb.redirectErrorStream(true);
                final Process p = pb.start();
                process = p;
                sRunning = true;

                // Drain combined stdout/stderr so pipe buffer never blocks the server.
                // Intentionally discard content to avoid logging book titles or secrets.
                drainThread = new Thread(() -> {
                    try (InputStream is = p.getInputStream()) {
                        byte[] buf = new byte[4096];
                        while (is.read(buf) != -1) {
                            // discard
                        }
                    } catch (Throwable ignored) {
                    }
                    int exitCode = -1;
                    try {
                        exitCode = p.waitFor();
                    } catch (InterruptedException ignored) {
                    }
                    synchronized (processLock) {
                        if (process == p) {
                            process = null;
                            sRunning = false;
                            if (exitCode != 0 && sLastError.isEmpty()) {
                                sLastError = "下载器进程已退出（code=" + exitCode + "）";
                            }
                            Log.i(TAG, "tomato exited code=" + exitCode);
                        }
                    }
                }, "tomato-drain");
                drainThread.setDaemon(true);
                drainThread.start();

                sStartGeneration.incrementAndGet();
                Log.i(TAG, "tomato started on port " + WEB_PORT);
            } catch (Throwable t) {
                process = null;
                sRunning = false;
                sLastError = "启动下载器失败：" + t.getMessage();
                Log.e(TAG, "failed to start tomato: " + t.getClass().getSimpleName());
            }
        }
    }

    private void stopTomatoProcess() {
        Process p;
        synchronized (processLock) {
            p = process;
            process = null;
            sRunning = false;
        }
        if (p != null) {
            try {
                p.destroy();
                if (!p.waitFor(2, TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                    p.waitFor(1, TimeUnit.SECONDS);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Throwable ignored) {
            }
            Log.i(TAG, "tomato stopped");
        }
        if (drainThread != null) {
            drainThread.interrupt();
            drainThread = null;
        }
    }

    /** Clean up stale libtomato.so processes owned by our own app UID (sandbox-safe, no shell/root). */
    private void cleanupOrphanTomatoProcesses() {
        int myPid = android.os.Process.myPid();
        File proc = new File("/proc");
        File[] children = proc.listFiles();
        if (children == null) return;
        for (File entry : children) {
            String name = entry.getName();
            if (name.isEmpty() || !Character.isDigit(name.charAt(0))) continue;
            int pid;
            try {
                pid = Integer.parseInt(name);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (pid == myPid || pid <= 0) continue;
            File cmdline = new File(entry, "cmdline");
            try (InputStream is = new java.io.FileInputStream(cmdline)) {
                byte[] buf = new byte[512];
                int n = is.read(buf);
                if (n <= 0) continue;
                String cmd = new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8);
                if (cmd.contains("libtomato.so") && cmd.contains(getPackageName())) {
                    android.os.Process.killProcess(pid);
                    io.github.mcank845.reader.util.SafeLog.i(TAG, "cleaned orphan tomato pid=" + pid);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isLocalPortInUse(int port) {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", port), 150);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.tomato_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                );
                ch.setDescription("保持 Tomato 本地下载服务运行");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, DownloadActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Intent stopIntent = new Intent(this, TomatoService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(
                this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(getString(R.string.tomato_notif_title))
                .setContentText(getString(R.string.tomato_notif_text))
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(0, getString(R.string.action_stop), stopPi)
                .build();
    }
}
