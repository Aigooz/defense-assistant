package com.defense.assistant;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Constraints;
import androidx.work.NetworkType;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Polls the GitHub Releases API and schedules a resumable Android APK download. */
public final class UpdateWorker extends Worker {
    public static final String PREFS = "github_updates";
    public static final String DOWNLOAD_ID = "downloadId";
    public static final String LATEST_TAG = "latestTag";
    public static final String EXTRA_CHECK_UPDATES = "checkGithubUpdates";
    private static final String REPO = "Aigooz/defense-assistant";
    private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String CHANNEL = "github_updates";
    private static final int NOTIFICATION_ID = 6020;

    public UpdateWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull @Override public Result doWork() {
        try {
            Release release = fetchRelease();
            if (release.tag.isEmpty() || !isNewer(release.tag, BuildConfig.VERSION_NAME)) return Result.success();
            Context context = getApplicationContext();
            android.content.SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (release.tag.equals(prefs.getString(LATEST_TAG, ""))) return Result.success();
            if (!notifyUpdate(context, release)) return Result.success();
            prefs.edit().putString(LATEST_TAG, release.tag).apply();
            return Result.success();
        } catch (Exception error) {
            return Result.retry();
        }
    }

    private Release fetchRelease() throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(API).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(0);
        connection.setReadTimeout(0);
        connection.setRequestProperty("Accept", "application/vnd.github+json");
        connection.setRequestProperty("User-Agent", "DefenseAssistant/" + BuildConfig.VERSION_NAME);
        int code = connection.getResponseCode();
        InputStream input = code >= 200 && code < 300 ? connection.getInputStream() : connection.getErrorStream();
        if (input == null) throw new IllegalStateException("GitHub 没有返回内容");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096]; int read;
        while ((read = input.read(buffer)) != -1) bytes.write(buffer, 0, read);
        String body = new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        if (code < 200 || code >= 300) throw new IllegalStateException("GitHub HTTP " + code);
        JSONObject json = new JSONObject(body);
        String tag = json.optString("tag_name", "");
        String name = json.optString("name", tag);
        String notes = json.optString("body", "");
        String apk = "";
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String assetName = asset.optString("name", "").toLowerCase(Locale.ROOT);
            String candidate = asset.optString("browser_download_url", "");
            if (assetName.endsWith(".apk") && assetName.startsWith("defense-assistant-")
                    && candidate.startsWith("https://github.com/")) {
                apk = candidate;
                break;
            }
        }
        return new Release(tag, name, notes, apk);
    }

    private boolean notifyUpdate(Context context, Release release) {
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null || !androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(new NotificationChannel(CHANNEL, "GitHub 更新", NotificationManager.IMPORTANCE_DEFAULT));
        Intent launch = new Intent(context, MainActivity.class)
                .putExtra(EXTRA_CHECK_UPDATES, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(context, 6020, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String text = release.notes.replaceAll("\\s+", " ");
        if (text.length() > 120) text = text.substring(0, 120) + "…";
        manager.notify(NOTIFICATION_ID, new NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("发现 GitHub 更新 " + release.tag)
                .setContentText(text.isEmpty() ? "点击查看并安装更新" : text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text.isEmpty() ? "点击查看并安装更新" : text))
                .setContentIntent(pending).setAutoCancel(true).build());
        return true;
    }

    private static boolean isNewer(String remoteTag, String localVersion) {
        String[] remote = stripV(remoteTag).split("\\.");
        String[] local = stripV(localVersion).split("\\.");
        int count = Math.max(remote.length, local.length);
        for (int i = 0; i < count; i++) {
            int r = i < remote.length ? number(remote[i]) : 0;
            int l = i < local.length ? number(local[i]) : 0;
            if (r != l) return r > l;
        }
        return false;
    }

    private static String stripV(String value) { return value.startsWith("v") || value.startsWith("V") ? value.substring(1) : value; }
    private static int number(String value) {
        String digits = value.replaceAll("[^0-9].*", "");
        if (digits.isEmpty()) return 0;
        try { return Integer.parseInt(digits); } catch (NumberFormatException ignored) { return 0; }
    }

    private static final class Release {
        final String tag, name, notes, apkUrl;
        Release(String tag, String name, String notes, String apkUrl) { this.tag = tag; this.name = name; this.notes = notes; this.apkUrl = apkUrl; }
    }
}
