package ru.lemon.otto;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

/** Держит Отто живым в фоне, чтобы он слышал «Отто, вернись», пока открыт YouTube или KION. */
public class OttoService extends Service {
    static void start(Context c) {
        Intent i = new Intent(c, OttoService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel("otto", "Отто слушает", NotificationManager.IMPORTANCE_MIN));
            b = new Notification.Builder(this, "otto");
        } else {
            b = new Notification.Builder(this);
            b.setPriority(Notification.PRIORITY_MIN);
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        b.setContentTitle("otto").setContentText("Слушаю. Скажи «Отто, вернись».")
                .setSmallIcon(R.drawable.ic_otto).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, pf));
        startForeground(1, b.build());
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
