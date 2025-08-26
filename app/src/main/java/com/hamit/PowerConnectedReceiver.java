package com.hamit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;
import android.util.Log;

// package ...

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.SystemClock;

public class PowerConnectedReceiver extends BroadcastReceiver {
    private static final long DEBOUNCE_MS = 3000;

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = (intent != null) ? intent.getAction() : null;
        if (!Intent.ACTION_POWER_CONNECTED.equals(action)) return;

        // Direct Boot uyumu: DPS'ten prefs
        Context dCtx = context.createDeviceProtectedStorageContext();
        try { dCtx.moveSharedPreferencesFrom(context, "GPSPrefs"); } catch (Exception ignore) {}
        SharedPreferences prefs = dCtx.getSharedPreferences("GPSPrefs", Context.MODE_PRIVATE);

        LogUtils.logToFile(dCtx, "PowerConnectedReceiver", "POWER_CONNECTED yakalandı");

        boolean runOnStartup = prefs.getBoolean("runOnStartup", false);
        if (!runOnStartup) {
            LogUtils.logToFile(dCtx, "PowerConnectedReceiver", "runOnStartup=false, servis başlatılmıyor");
            return;
        }

        long now = SystemClock.elapsedRealtime();
        long last = prefs.getLong("last_power_connected_ms", 0L);
        if (now - last < DEBOUNCE_MS) {
            LogUtils.logToFile(dCtx, "PowerConnectedReceiver", "Debounce: tekrarlı tetikleme atlandı");
            return;
        }

        // Debounce damgası + cool-down reset
        prefs.edit()
                .putLong("last_power_connected_ms", now)
                .remove("last_disconnect_realtime_ms")   // bağlantı geldi: cool-down bitti
                .apply();

        String deviceName = prefs.getString("device_name", "");
        String emailName  = prefs.getString("email_name", "");
        if (deviceName.isEmpty() || emailName.isEmpty()) {
            LogUtils.logToFile(dCtx, "PowerConnectedReceiver", "device_name veya email_name eksik");
            return;
        }

        try {
            Intent svc = new Intent(dCtx, GPSService.class)
                    .putExtra("device_name", deviceName)
                    .putExtra("email_name",  emailName);
            dCtx.startForegroundService(svc);
            LogUtils.logToFile(dCtx, "PowerConnectedReceiver", "Servis POWER_CONNECTED ile başlatıldı");
        } catch (Exception e) {
            LogUtils.logToFile(dCtx, "PowerConnectedReceiver", "startForegroundService hata: " + e);
            // Watchdog, ilk tetikte ayağa kaldırabilsin
            prefs.edit().putBoolean("need_service_start", true).apply();
        }
    }
}
