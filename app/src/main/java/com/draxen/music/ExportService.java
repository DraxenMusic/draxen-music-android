package com.draxen.music;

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
import android.os.PowerManager;

/**
 * Servicio en primer plano: mantiene viva la app (con WakeLock) mientras se exporta,
 * para que no se corte al apagar la pantalla o salir de la app.
 * El progreso lo manda index.html a traves de DraxenAndroid.exportProgress().
 */
public class ExportService extends Service {
    public static final String CH = "draxen_export";
    public static final int ID = 77;
    private PowerManager.WakeLock wl;

    static void channel(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CH, "Exportación", NotificationManager.IMPORTANCE_LOW));
        }
    }

    static Notification build(Context c, int pct, String title, String text, boolean ongoing) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        Intent i = new Intent(c, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        b.setContentTitle(title).setContentText(text).setContentIntent(pi).setOnlyAlertOnce(true).setOngoing(ongoing);
        if (ongoing) {
            b.setSmallIcon(android.R.drawable.stat_sys_download).setProgress(100, pct, false);
        } else {
            b.setSmallIcon(android.R.drawable.stat_sys_download_done).setAutoCancel(true);
        }
        return b.build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        channel(this);
        Notification n = build(this, 0, "Exportando en Draxen Music - 0%", "Preparando…", true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(ID, n);
        }
        if (wl == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "draxen:export");
            wl.acquire(6 * 60 * 60 * 1000L);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (wl != null && wl.isHeld()) wl.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
