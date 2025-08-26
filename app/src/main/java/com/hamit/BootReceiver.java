package com.hamit;

// package ...

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.LOCKED_BOOT_COMPLETED".equals(action)
                && !"android.intent.action.MY_PACKAGE_REPLACED".equals(action)) {
            return;
        }

        // Direct Boot: device-protected storage kullan
        Context dCtx = context.createDeviceProtectedStorageContext();
        try { dCtx.moveSharedPreferencesFrom(context, "GPSPrefs"); } catch (Exception ignore) {}
        SharedPreferences prefs = dCtx.getSharedPreferences("GPSPrefs", Context.MODE_PRIVATE);

        boolean runOnStartup = prefs.getBoolean("runOnStartup", false);
        String deviceName    = prefs.getString("device_name", "");
        String emailName     = prefs.getString("email_name", "");

        LogUtils.logToFile(dCtx, "BootReceiver",
                "Boot action=" + action + " runOnStartup=" + runOnStartup +
                        " device=" + deviceName + " email=" + emailName);

        if (!runOnStartup || deviceName.isEmpty() || emailName.isEmpty()) return;

        // Debounce (bazı ROM'lar iki kez yayın gönderebilir)
        long now  = SystemClock.elapsedRealtime();
        long last = prefs.getLong("last_boot_receiver_ms", 0L);
        if (now - last < 2000L) {
            LogUtils.logToFile(dCtx, "BootReceiver", "Debounce: hızlı tekrar, atlandı");
            return;
        }
        prefs.edit().putLong("last_boot_receiver_ms", now).apply();

        // Bazı head-unit’lerde boot anında servis start reddedilebiliyor → 15sn sonra planla
        AlarmManager am = (AlarmManager) dCtx.getSystemService(Context.ALARM_SERVICE);
        Intent svc = new Intent(dCtx, GPSService.class)
                .putExtra("device_name", deviceName)
                .putExtra("email_name",  emailName);
        PendingIntent pi = PendingIntent.getService(
                dCtx, 2001, svc, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        long when = SystemClock.elapsedRealtime() + 15_000L; // 15 sn
        if (am != null) {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, when, pi);
            LogUtils.logToFile(dCtx, "BootReceiver", "GPSService 15sn gecikmeyle planlandı");
        } else {
            // fallback: doğrudan başlatmayı dene
            try {
                dCtx.startForegroundService(svc);
                LogUtils.logToFile(dCtx, "BootReceiver", "GPSService doğrudan başlatıldı (fallback)");
            } catch (Exception e) {
                LogUtils.logToFile(dCtx, "BootReceiver", "startForegroundService hata: " + e);
            }
        }

        // (İsteğe bağlı) burada Watchdog’u bir kez kurabilirsin:
        // Watchdog.arm(dCtx);
    }
}
