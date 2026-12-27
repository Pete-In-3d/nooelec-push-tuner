package com.nooelec.pushtuner.audio;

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

import com.nooelec.pushtuner.MainActivity;
import com.nooelec.pushtuner.R;

/**
 * Keeps SDR audio alive when the Samsung S25 Ultra screen turns off.
 * Uses a monochrome vector small icon and cleanly stops itself if Android 15
 * disallows foreground promotion, preventing ForegroundServiceDidNotStartInTimeException.
 */
public final class RadioForegroundService extends Service {
    private static final String CHANNEL_ID = "nooelec_sdr_playback";
    private static final int NOTIF_ID = 1042;
    public static final String EXTRA_STATUS = "status_text";

    public static void startOrUpdate(Context context, String statusText) {
        Intent intent = new Intent(context, RadioForegroundService.class);
        intent.putExtra(EXTRA_STATUS, statusText);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable ignored) {
            // Android 14/15 may disallow FGS start while a system USB dialog is above the Activity.
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, RadioForegroundService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String text = intent != null ? intent.getStringExtra(EXTRA_STATUS) : null;
        if (text == null || text.isEmpty()) {
            text = "Listening on Nooelec NESDR SMArt v5";
        }
        ensureChannel();
        Notification notif = buildNotification(text);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable t) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_NOT_STICKY;
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID,
                        "Nooelec SDR Radio Playback",
                        NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Active RTL-SDR radio playback");
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder builder = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        return builder
                .setContentTitle("Nooelec Push Tuner")
                .setContentText(text)
                .setSmallIcon(R.drawable.ic_notif_radio)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
