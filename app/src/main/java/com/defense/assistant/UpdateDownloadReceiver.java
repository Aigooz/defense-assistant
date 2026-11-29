package com.defense.assistant;

import android.app.DownloadManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;

/** Handles a GitHub APK download and exposes an explicit install action. */
public final class UpdateDownloadReceiver extends BroadcastReceiver {
    public static final String PENDING_INSTALL = "pendingInstall";
    public static final String ACTION_INSTALL = "com.defense.assistant.update.INSTALL";
    private static final String CHANNEL = "github_updates";
    private static final int INSTALL_NOTIFICATION_ID = 6021;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (ACTION_INSTALL.equals(intent.getAction())) {
            long id = context.getSharedPreferences(UpdateWorker.PREFS, Context.MODE_PRIVATE)
                    .getLong(UpdateWorker.DOWNLOAD_ID, -1L);
            if (id >= 0) openInstallerOrSettings(context, id);
            return;
        }
        if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
        long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
        long expected = context.getSharedPreferences(UpdateWorker.PREFS, Context.MODE_PRIVATE)
                .getLong(UpdateWorker.DOWNLOAD_ID, -2L);
        if (id < 0 || id != expected) return;
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return;
        DownloadManager.Query query = new DownloadManager.Query().setFilterById(id);
        try (android.database.Cursor cursor = manager.query(query)) {
            if (cursor == null || !cursor.moveToFirst()) return;
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if (status != DownloadManager.STATUS_SUCCESSFUL) return;
            notifyInstall(context, id);
        }
    }

    private void notifyInstall(Context context, long id) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "GitHub 更新", NotificationManager.IMPORTANCE_DEFAULT));
        }
        Intent install = new Intent(ACTION_INSTALL).setPackage(context.getPackageName())
                .putExtra(UpdateWorker.DOWNLOAD_ID, id);
        PendingIntent pending = PendingIntent.getBroadcast(context, 6021, install,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        manager.notify(INSTALL_NOTIFICATION_ID, new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("答辩伴答更新已下载")
                .setContentText("点击这里进入 Android 安装确认")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build());
    }

    private static void openInstallerOrSettings(Context context, long id) {
        DownloadManager manager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return;
        Uri apk = manager.getUriForDownloadedFile(id);
        if (apk == null) return;
        if (Build.VERSION.SDK_INT >= 26 && !context.getPackageManager().canRequestPackageInstalls()) {
            context.getSharedPreferences(UpdateWorker.PREFS, Context.MODE_PRIVATE).edit().putBoolean(PENDING_INSTALL, true).apply();
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + context.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(settings);
            return;
        }
        context.getSharedPreferences(UpdateWorker.PREFS, Context.MODE_PRIVATE).edit().putBoolean(PENDING_INSTALL, false).apply();
        Intent install = new Intent(Intent.ACTION_VIEW).setDataAndType(apk, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(install);
    }
}
