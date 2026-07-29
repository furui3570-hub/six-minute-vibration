package com.codex.sixminutevibration;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.media.ToneGenerator;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.IOException;

public class VibrationService extends Service {
    public static final String ACTION_START = "com.codex.sixminutevibration.START";
    public static final String ACTION_STOP = "com.codex.sixminutevibration.STOP";
    public static final String ACTION_ALARM = "com.codex.sixminutevibration.ALARM";

    private static final String CHANNEL_ID = "vibration_timer";
    private static final String PREFS = "timer_state";
    private static final String KEY_RUNNING = "running";
    private static final int NOTIFICATION_ID = 60;
    private static final long INTERVAL_MS = 10L * 60L * 1000L;
    private static final long RING_MS = 10L * 1000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private MediaPlayer mediaPlayer;
    private ToneGenerator toneGenerator;
    private boolean stopping;

    private final Runnable stopSoundTask = new Runnable() {
        @Override
        public void run() {
            stopSound();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            stopReminder();
            return START_NOT_STICKY;
        }

        if (ACTION_ALARM.equals(action) && !isRunning(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification());

        if (ACTION_ALARM.equals(action)) {
            ringTenSeconds();
        } else {
            setRunning(this, true);
        }

        scheduleNextAlarm(this);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        stopSound();
        releaseWakeLock();
        if (!stopping && isRunning(this)) {
            scheduleNextAlarm(this);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static void scheduleNextAlarm(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(ALARM_SERVICE);
        if (alarmManager == null) {
            return;
        }

        long triggerAt = SystemClock.elapsedRealtime() + INTERVAL_MS;
        PendingIntent pendingIntent = alarmPendingIntent(
                context,
                PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag());

        boolean canUseExactAlarm = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            canUseExactAlarm = alarmManager.canScheduleExactAlarms();
        }

        if (canUseExactAlarm) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pendingIntent);
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    alarmManager.setExact(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pendingIntent);
                } else {
                    alarmManager.set(
                            AlarmManager.ELAPSED_REALTIME_WAKEUP,
                            triggerAt,
                            pendingIntent);
                }
                return;
            } catch (SecurityException ignored) {
                // Fall back to an idle-friendly inexact alarm if exact alarms are blocked.
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent);
        } else {
            alarmManager.set(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAt,
                    pendingIntent);
        }
    }

    public static void cancelNextAlarm(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(ALARM_SERVICE);
        PendingIntent pendingIntent = alarmPendingIntent(
                context,
                PendingIntent.FLAG_NO_CREATE | immutableFlag());
        if (alarmManager != null && pendingIntent != null) {
            alarmManager.cancel(pendingIntent);
            pendingIntent.cancel();
        }
    }

    private static PendingIntent alarmPendingIntent(Context context, int flags) {
        Intent intent = new Intent(context, AlarmReceiver.class);
        intent.setAction(ACTION_ALARM);
        return PendingIntent.getBroadcast(context, 0, intent, flags);
    }

    private static int immutableFlag() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return PendingIntent.FLAG_IMMUTABLE;
        }
        return 0;
    }

    private void stopReminder() {
        stopping = true;
        setRunning(this, false);
        cancelNextAlarm(this);
        stopSound();
        releaseWakeLock();
        if (Build.VERSION.SDK_INT >= 24) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
        stopSelf();
    }

    private void ringTenSeconds() {
        stopSound();
        acquireWakeLockBriefly();
        if (!playSystemSound()) {
            playFallbackTone();
        }
        handler.postDelayed(stopSoundTask, RING_MS);
    }

    private boolean playSystemSound() {
        Uri soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (soundUri == null) {
            soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        }
        if (soundUri == null) {
            return false;
        }

        MediaPlayer player = new MediaPlayer();
        try {
            player.setDataSource(this, soundUri);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                player.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
            } else {
                player.setAudioStreamType(AudioManager.STREAM_ALARM);
            }
            player.setLooping(true);
            player.prepare();
            player.start();
            mediaPlayer = player;
            return true;
        } catch (IOException | RuntimeException e) {
            player.release();
            return false;
        }
    }

    private void playFallbackTone() {
        try {
            toneGenerator = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            toneGenerator.startTone(ToneGenerator.TONE_SUP_RINGTONE, (int) RING_MS);
        } catch (RuntimeException ignored) {
        }
    }

    private void stopSound() {
        handler.removeCallbacks(stopSoundTask);
        if (mediaPlayer != null) {
            try {
                mediaPlayer.stop();
            } catch (RuntimeException ignored) {
            }
            mediaPlayer.release();
            mediaPlayer = null;
        }
        if (toneGenerator != null) {
            try {
                toneGenerator.stopTone();
            } catch (RuntimeException ignored) {
            }
            toneGenerator.release();
            toneGenerator = null;
        }
    }

    private void acquireWakeLockBriefly() {
        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager == null) {
            return;
        }
        if (wakeLock == null) {
            wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "TenMinuteRingtone:ring");
        }
        if (!wakeLock.isHeld()) {
            wakeLock.acquire(RING_MS + 15000L);
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try {
                wakeLock.release();
            } catch (RuntimeException ignored) {
            }
        }
        wakeLock = null;
    }

    private Notification buildNotification() {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPendingIntent = PendingIntent.getActivity(
                this,
                0,
                openIntent,
                pendingIntentFlags());

        Intent stopIntent = new Intent(this, VibrationService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPendingIntent = PendingIntent.getService(
                this,
                1,
                stopIntent,
                pendingIntentFlags());

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }

        builder.setSmallIcon(R.drawable.ic_stat_vibration)
                .setContentTitle("\u5341\u5206\u949f\u94c3\u58f0\u8fd0\u884c\u4e2d")
                .setContentText("\u6bcf 10 \u5206\u949f\u54cd\u94c3 10 \u79d2")
                .setContentIntent(openPendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setPriority(Notification.PRIORITY_LOW)
                .addAction(R.drawable.ic_stat_vibration, "\u7ed3\u675f", stopPendingIntent);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            builder.setCategory(Notification.CATEGORY_SERVICE);
        }

        return builder.build();
    }

    private int pendingIntentFlags() {
        return PendingIntent.FLAG_UPDATE_CURRENT | immutableFlag();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "\u5341\u5206\u949f\u94c3\u58f0",
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("\u540e\u53f0\u94c3\u58f0\u63d0\u9192");
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.createNotificationChannel(channel);
        }
    }

    static boolean isRunning(Context context) {
        return state(context).getBoolean(KEY_RUNNING, false);
    }

    private static void setRunning(Context context, boolean isRunning) {
        state(context).edit().putBoolean(KEY_RUNNING, isRunning).apply();
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences(PREFS, MODE_PRIVATE);
    }
}
