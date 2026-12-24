package io.github.mcank845.reader.devdebug;

import android.app.Activity;
import android.app.Application;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.security.SecureRandom;

/**
 * Self-contained initializer for the removable DevDebug local HTTP server.
 * Compiled and merged ONLY when building with -PdevDebug=true.
 * Deleting app/src/devDebug/ removes the entire debug mode with zero changes to main source.
 */
public final class DevDebugInitProvider extends ContentProvider {
    private static final String TAG = "DevDebug";
    private static volatile WeakReference<Activity> sTopActivity = new WeakReference<>(null);
    private static volatile DevDebugServer sServer;

    @Nullable
    static Activity getTopActivity() {
        return sTopActivity.get();
    }

    @Override
    public boolean onCreate() {
        Context ctx = getContext();
        if (ctx == null) {
            return false;
        }
        Context appCtx = ctx.getApplicationContext();
        DevLogBuffer logBuffer = new DevLogBuffer();

        if (appCtx instanceof Application) {
            ((Application) appCtx).registerActivityLifecycleCallbacks(
                    new Application.ActivityLifecycleCallbacks() {
                        @Override
                        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
                            logBuffer.append("I", "Lifecycle", "created:" + activity.getClass().getSimpleName());
                        }

                        @Override
                        public void onActivityStarted(@NonNull Activity activity) {
                        }

                        @Override
                        public void onActivityResumed(@NonNull Activity activity) {
                            sTopActivity = new WeakReference<>(activity);
                            logBuffer.append("I", "Lifecycle", "resumed:" + activity.getClass().getSimpleName());
                        }

                        @Override
                        public void onActivityPaused(@NonNull Activity activity) {
                            logBuffer.append("I", "Lifecycle", "paused:" + activity.getClass().getSimpleName());
                        }

                        @Override
                        public void onActivityStopped(@NonNull Activity activity) {
                        }

                        @Override
                        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
                        }

                        @Override
                        public void onActivityDestroyed(@NonNull Activity activity) {
                            Activity cur = sTopActivity.get();
                            if (cur == activity) {
                                sTopActivity = new WeakReference<>(null);
                            }
                            logBuffer.append("I", "Lifecycle", "destroyed:" + activity.getClass().getSimpleName());
                        }
                    });
        }

        if (sServer == null) {
            String token = generateToken();
            Log.i(TAG, "token=" + token);
            logBuffer.append("I", TAG, "initialized port=" + DevDebugServer.PORT);
            DevDebugServer server = new DevDebugServer(appCtx, token, logBuffer);
            sServer = server;
            server.start();
        }
        return true;
    }

    private static String generateToken() {
        byte[] buf = new byte[16];
        new SecureRandom().nextBytes(buf);
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[buf.length * 2];
        for (int i = 0; i < buf.length; i++) {
            int v = buf[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    @Nullable
    @Override
    public Cursor query(@NonNull Uri uri, @Nullable String[] projection, @Nullable String selection,
                        @Nullable String[] selectionArgs, @Nullable String sortOrder) {
        return null;
    }

    @Nullable
    @Override
    public String getType(@NonNull Uri uri) {
        return null;
    }

    @Nullable
    @Override
    public Uri insert(@NonNull Uri uri, @Nullable ContentValues values) {
        return null;
    }

    @Override
    public int delete(@NonNull Uri uri, @Nullable String selection, @Nullable String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(@NonNull Uri uri, @Nullable ContentValues values, @Nullable String selection,
                      @Nullable String[] selectionArgs) {
        return 0;
    }
}
