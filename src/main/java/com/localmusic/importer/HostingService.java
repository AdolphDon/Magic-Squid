package com.localmusic.importer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

public final class HostingService extends Service {
    private static final String CHANNEL = "temporary_hosting";
    static boolean active;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "临时托管",
                NotificationManager.IMPORTANCE_LOW));
        Intent openApp = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(this, 0, openApp, PendingIntent.FLAG_IMMUTABLE);
        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_note).setContentTitle("Magic Squid · 临时托管")
                .setContentText("扫描下载并补全音频").setContentIntent(open).setOngoing(true).build();
        try {
            startForeground(1608, notification);
            active = true;
        } catch (IllegalStateException | SecurityException unavailable) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onTimeout(int startId, int foregroundServiceType) {
        active = false;
        stopSelf(startId);
    }

    @Override public void onDestroy() {
        active = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
