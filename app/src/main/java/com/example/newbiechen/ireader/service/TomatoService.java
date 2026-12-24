package com.example.newbiechen.ireader.service;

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

import com.example.newbiechen.ireader.R;
import com.example.newbiechen.ireader.ui.activity.DownloadActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Tomato 下载器前台服务（阶段 4）。
 * - 从 nativeLibraryDir 拿 libtomato.so，ProcessBuilder 启动
 *   `--server --data-dir=<私有目录>`（可选 --password）
 * - Web UI 固定端口 18423（二进制不支持 --port，实测确认）
 * - 退后台靠前台服务保活；onDestroy 杀进程
 */
public class TomatoService extends Service {
    private static final String TAG = "TomatoService";
    public static final int WEB_PORT = 18423;
    public static final String URL = "http://127.0.0.1:" + WEB_PORT + "/";
    public static final String CHANNEL_ID = "tomato_service";
    public static final int NOTIF_ID = 0x5854;

    private Process mProcess;
    private static volatile boolean sRunning = false;
    private static volatile String sLastError = "";

    public static boolean isRunning() {
        return sRunning;
    }

    /** 最近一次启动失败原因（bin 不存在 / 数据目录失败 / 进程起不来），供 UI 显示 */
    public static String getLastError() {
        return sLastError;
    }

    private static void fail(String error) {
        sLastError = error;
        sRunning = false;
    }

    public static void start(Context ctx) {
        Intent intent = new Intent(ctx, TomatoService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent);
        } else {
            ctx.startService(intent);
        }
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, TomatoService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sRunning = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, buildNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, buildNotification());
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopTomato();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (mProcess == null) {
            startTomato();
        }
        return START_STICKY;
    }

    private void stopTomato() {
        if (mProcess != null) {
            mProcess.destroy();
            try {
                mProcess.waitFor();
            } catch (InterruptedException ignored) {
            }
            mProcess = null;
            Log.i(TAG, "Tomato 已停止");
        }
    }

    private void startTomato() {
        File bin = new File(getApplicationInfo().nativeLibraryDir, "libtomato.so");
        if (!bin.exists()) {
            Log.e(TAG, "libtomato.so 不存在: " + bin.getAbsolutePath());
            fail("libtomato.so 未解压到 nativeLibraryDir（extractNativeLibs 问题）");
            stopSelf();
            return;
        }

        File dataDir = new File(getFilesDir(), "tomato");
        if (!dataDir.exists() && !dataDir.mkdirs()) {
            Log.e(TAG, "创建 tomato 数据目录失败");
            fail("创建数据目录失败");
            stopSelf();
            return;
        }

        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("--server");
        cmd.add("--data-dir");
        cmd.add(dataDir.getAbsolutePath());

        String password = com.example.newbiechen.ireader.utils.SharedPreUtils.getInstance()
                .getString("tomato_password");
        if (password != null && !password.isEmpty()) {
            cmd.add("--password");
            cmd.add(password);
        }

        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            mProcess = pb.start();
            Log.i(TAG, "Tomato 已启动，数据目录: " + dataDir.getAbsolutePath());
        } catch (Exception e) {
            Log.e(TAG, "启动 Tomato 失败", e);
            fail("启动子进程失败: " + e.getMessage());
            stopSelf();
        }
    }

    private Notification buildNotification() {
        createChannel();
        Intent openIntent = new Intent(this, DownloadActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_menu_download)
                .setContentTitle("下载器运行中")
                .setContentText("Tomato Web UI 已启动")
                .setContentIntent(pi)
                .setOngoing(true);

        Intent stopIntent = new Intent(this, TomatoService.class);
        stopIntent.setAction("STOP");
        PendingIntent stopPi = PendingIntent.getService(this, 1, stopIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        builder.addAction(R.drawable.ic_delete, "停止", stopPi);

        return builder.build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager)
                    getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                        "Tomato 下载器", NotificationManager.IMPORTANCE_LOW);
                nm.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        sRunning = false;
        stopTomato();
    }
}
