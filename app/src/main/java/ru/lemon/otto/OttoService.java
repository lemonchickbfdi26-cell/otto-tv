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
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;

/** Держит Отто живым в фоне, чтобы он слышал «Отто, вернись», пока открыт YouTube или KION. */
public class OttoService extends Service {
    static void start(Context c) {
        Intent i = new Intent(c, OttoService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "summon".equals(intent.getAction())) {
            if (MainActivity.inst != null) MainActivity.inst.summon();
            else startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return START_STICKY;
        }
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel("otto", "Отто слушает", NotificationManager.IMPORTANCE_LOW));
            b = new Notification.Builder(this, "otto");
        } else {
            b = new Notification.Builder(this);
            b.setPriority(Notification.PRIORITY_LOW);
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent call = PendingIntent.getService(this, 1, new Intent(this, OttoService.class).setAction("summon"), pf);
        b.addAction(new Notification.Action.Builder(R.drawable.ic_otto, "Позвать / спрятать Отто", call).build());
        b.setContentTitle("otto").setContentText("Нажми «Позвать Отто» — лицо появится поверх видео")
                .setSmallIcon(R.drawable.ic_otto).setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 0, open, pf));
        startForeground(1, b.build());
        lockLandscape(Keys.prefs(this).getBoolean("landscape", true));
        return START_STICKY;
    }

    private View lock;

    /**
     * Невидимое окошко 1×1 поверх всего, которое просит у системы горизонтальный экран.
     * Так KION, YouTube и всё остальное тоже открываются лёжа — ведь это телевизор.
     */
    @SuppressWarnings("deprecation")
    private void lockLandscape(boolean on) {
        WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (!on) {
            if (lock != null) { try { wm.removeView(lock); } catch (Exception ignored) { } lock = null; }
            return;
        }
        if (lock != null) return;
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) return;
        try {
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                    Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            lp.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
            lock = new View(this);
            wm.addView(lock, lp);
        } catch (Exception e) { lock = null; }
    }

    @Override public void onDestroy() {
        lockLandscape(false);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
