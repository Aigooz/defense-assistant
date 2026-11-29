package com.defense.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import androidx.annotation.RequiresApi;

/**
 * Captures playback audio from other apps on Android 10+ after explicit user
 * MediaProjection approval. It emits short WAV files to the owning activity;
 * the activity may send them to a transcription provider. No raw microphone
 * or playback audio is uploaded by this service itself.
 */
public final class SystemAudioCaptureService extends Service {
    public static final String ACTION_START = "com.defense.assistant.audio.START";
    public static final String ACTION_STOP = "com.defense.assistant.audio.STOP";
    public static final String ACTION_STATUS = "com.defense.assistant.audio.STATUS";
    public static final String ACTION_CHUNK = "com.defense.assistant.audio.CHUNK";
    public static final String EXTRA_RESULT_CODE = "resultCode";
    public static final String EXTRA_RESULT_DATA = "resultData";
    public static final String EXTRA_STATUS = "status";
    public static final String EXTRA_FILE = "file";
    private static final String CHANNEL_ID = "system_audio_capture";
    private static final int NOTIFICATION_ID = 7104;
    private static final int SAMPLE_RATE = 16000;
    private static final int CHANNEL_MASK = AudioFormat.CHANNEL_IN_MONO;
    private static final int CHUNK_MS = 4000;
    private static final int MAX_PENDING_CHUNKS = 60;

    private volatile boolean running;
    private Thread captureThread;
    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private AudioRecord recorder;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        if (ACTION_STOP.equals(intent.getAction())) {
            stopCapture();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START.equals(intent.getAction()) && !running) {
            startForeground(NOTIFICATION_ID, buildNotification("正在捕获其他应用的播放音频"));
            startCapture(intent);
        }
        return START_NOT_STICKY;
    }

    private void startCapture(Intent intent) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            broadcastStatus("系统音频捕获需要 Android 10（API 29）或更高版本");
            stopSelf();
            return;
        }
        try {
            int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0);
            Intent data;
            if (Build.VERSION.SDK_INT >= 33) {
                data = intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent.class);
            } else {
                data = intent.getParcelableExtra(EXTRA_RESULT_DATA);
            }
            MediaProjectionManager manager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            if (manager == null || data == null) throw new IllegalArgumentException("没有收到系统音频授权结果");
            projection = manager.getMediaProjection(resultCode, data);
            if (projection == null) throw new IllegalArgumentException("系统音频授权已失效，请重新授权");

            projectionCallback = new MediaProjection.Callback() {
                @Override public void onStop() {
                    broadcastStatus("系统撤销了音频捕获授权");
                    stopCapture();
                    stopSelf();
                }
            };
            projection.registerCallback(projectionCallback, new android.os.Handler(getMainLooper()));
            recorder = AudioPlaybackCaptureApi29.createRecorder(projection, SAMPLE_RATE, CHANNEL_MASK);
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) throw new IllegalStateException("系统播放音频录音器初始化失败");
            running = true;
            broadcastStatus("系统音频已开启 · 正在等待可捕获的播放流");
            captureThread = new Thread(this::captureLoop, "system-audio-capture");
            captureThread.start();
        } catch (SecurityException e) {
            broadcastStatus("系统音频授权被拒绝或已失效 · 请重新点击授权");
            stopForeground(true);
            stopSelf();
        } catch (Exception e) {
            broadcastStatus("系统音频无法开启 · " + safeMessage(e));
            stopForeground(true);
            stopSelf();
        }
    }

    private void captureLoop() {
        try {
            recorder.startRecording();
            byte[] buffer = new byte[4096];
            ByteArrayOutputStream pcm = new ByteArrayOutputStream(SAMPLE_RATE * 2 * CHUNK_MS / 1000);
            long startedAt = System.currentTimeMillis();
            long lastSignalAt = startedAt;
            boolean reportedNoSignal = false;
            while (running) {
                int read = recorder.read(buffer, 0, buffer.length, AudioRecord.READ_BLOCKING);
                if (read == AudioRecord.ERROR_DEAD_OBJECT || read == AudioRecord.ERROR_INVALID_OPERATION) {
                    throw new IllegalStateException("系统播放流已断开或不允许捕获");
                }
                if (read > 0) pcm.write(buffer, 0, read);
                if (pcm.size() >= SAMPLE_RATE * 2 * CHUNK_MS / 1000
                        || System.currentTimeMillis() - startedAt >= CHUNK_MS) {
                    byte[] chunk = pcm.toByteArray();
                    if (hasSignal(chunk)) {
                        emitChunk(chunk);
                        lastSignalAt = System.currentTimeMillis();
                        reportedNoSignal = false;
                    } else if (!reportedNoSignal && System.currentTimeMillis() - lastSignalAt > 15000) {
                        broadcastStatus("系统音频服务运行中，但暂未捕获到可用播放声音；请确认目标应用未禁止捕获");
                        reportedNoSignal = true;
                    }
                    pcm.reset();
                    startedAt = System.currentTimeMillis();
                }
            }
            if (pcm.size() > 0) emitChunk(pcm.toByteArray());
        } catch (Exception e) {
            if (running) broadcastStatus("系统音频已停止 · 读取中断：" + safeMessage(e));
        } finally {
            stopCapture();
            stopForeground(true);
            stopSelf();
        }
    }

    private boolean hasSignal(byte[] pcm) {
        if (pcm == null || pcm.length < 2) return false;
        long sumSquares = 0;
        int samples = pcm.length / 2;
        for (int i = 0; i + 1 < pcm.length; i += 2) {
            int sample = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            sumSquares += (long) sample * sample;
        }
        double rms = Math.sqrt((double) sumSquares / samples);
        return rms >= 90.0;
    }

    private void emitChunk(byte[] pcm) {
        try {
            prunePendingChunks();
            File file = File.createTempFile("system-audio-", ".wav", getCacheDir());
            try (FileOutputStream output = new FileOutputStream(file)) {
                output.write(wavHeader(pcm.length));
                output.write(pcm);
            }
            Intent intent = new Intent(ACTION_CHUNK).setPackage(getPackageName());
            intent.putExtra(EXTRA_FILE, file.getAbsolutePath());
            sendBroadcast(intent);
        } catch (Exception e) {
            broadcastStatus("系统音频片段保存失败 · " + safeMessage(e));
        }
    }

    private void prunePendingChunks() {
        File[] files = getCacheDir().listFiles((dir, name) -> name.startsWith("system-audio-") && name.endsWith(".wav"));
        if (files == null || files.length < MAX_PENDING_CHUNKS) return;
        java.util.Arrays.sort(files, java.util.Comparator.comparingLong(File::lastModified));
        int removeCount = files.length - MAX_PENDING_CHUNKS + 1;
        for (int i = 0; i < removeCount; i++) files[i].delete();
        broadcastStatus("系统音频转写队列较慢 · 已保留最近 " + MAX_PENDING_CHUNKS + " 个片段");
    }

    private byte[] wavHeader(int dataLength) {
        ByteBuffer header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(0x46464952).putInt(36 + dataLength).putInt(0x45564157);
        header.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1);
        header.putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort((short) 2).putShort((short) 16);
        header.putInt(0x61746164).putInt(dataLength);
        return header.array();
    }

    private void broadcastStatus(String message) {
        Intent intent = new Intent(ACTION_STATUS).setPackage(getPackageName());
        intent.putExtra(EXTRA_STATUS, message);
        sendBroadcast(intent);
    }

    private Notification buildNotification(String text) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID, "系统音频捕获", NotificationManager.IMPORTANCE_LOW));
        }
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("答辩伴答")
                .setContentText(text)
                .setOngoing(true)
                .build();
    }

    private void stopCapture() {
        running = false;
        if (recorder != null) {
            try { recorder.stop(); } catch (Exception ignored) { }
            recorder.release();
            recorder = null;
        }
        if (projection != null) {
            if (projectionCallback != null) projection.unregisterCallback(projectionCallback);
            projection.stop();
            projection = null;
            projectionCallback = null;
        }
        if (captureThread != null && captureThread != Thread.currentThread()) {
            captureThread.interrupt();
            captureThread = null;
        }
    }

    private String safeMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.trim().isEmpty() ? "未知错误" : message;
    }

    @Override public void onDestroy() {
        stopCapture();
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** Keep API-29-only playback capture types out of the service verifier on older Android versions. */
    @RequiresApi(29)
    @SuppressLint("MissingPermission")
    private static final class AudioPlaybackCaptureApi29 {
        static AudioRecord createRecorder(MediaProjection projection, int sampleRate, int channelMask) {
            AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat format = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build();
            int minimum = AudioRecord.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT);
            if (minimum <= 0) throw new IllegalStateException("设备不支持系统播放音频格式");
            return new AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(Math.max(minimum * 2, sampleRate))
                    .setAudioPlaybackCaptureConfig(config)
                    .build();
        }
    }
}
