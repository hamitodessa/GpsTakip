package com.hamit;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public class VehicleEventReceiver extends BroadcastReceiver {
    // Eski hatırlatma ayarı ve bildirim kanalı korunuyor.
    private static final String PREF = "gps_restart_reminder";
    private static final String ENABLED = "enabled";
    private static final String WAS_ACTIVE = "was_active";
    private static final String BOOT_ENABLED = "boot_resume_enabled";
    private static final String BOOT_ARMED = "boot_resume_armed";
    private static final String EVENTS = "vehicle_events";
    private static final String CHANNEL = "gps_restart_reminder_channel";
    private static final int ID = 20, MAX_EVENTS = 100;
    private static final long REMINDER_INTERVAL_MS = 60_000L;
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd.MM HH:mm:ss");
    private static long lastReminder = -REMINDER_INTERVAL_MS;

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    // Application süreci yaşadığı sürece çalışır. Boot ve APK güncellemesi
    // ise manifest üzerinden alınır.
    static void register(Context context) {
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(new VehicleEventReceiver(), filter, Context.RECEIVER_NOT_EXPORTED);
        else context.registerReceiver(new VehicleEventReceiver(), filter);
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(ENABLED, false);
    }

    static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENABLED, enabled).putBoolean(WAS_ACTIVE, enabled || GPSService.isRunning()).apply();
        if (enabled) {
            lastReminder = -REMINDER_INTERVAL_MS;
            log(context, "Hatırlatma ve olay kaydı açıldı");
        } else cancel(context);
    }

    static boolean isBootEnabled(Context context) {
        return prefs(context).getBoolean(BOOT_ENABLED, false);
    }

    static boolean isBootArmed(Context context) {
        return isBootEnabled(context) && prefs(context).getBoolean(BOOT_ARMED, false);
    }

    static void setBootEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(BOOT_ENABLED, enabled).putBoolean(BOOT_ARMED, false).commit();
    }

    static boolean hasBackgroundLocation(Context context) {
        return Build.VERSION.SDK_INT < 29 || ContextCompat.checkSelfPermission(context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static boolean canResume(Context context) {
        if (!isBootArmed(context) || !hasBackgroundLocation(context)
                || ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED
                || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return false;
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return false;
        NotificationChannel channel = manager.getNotificationChannel(GPSService.CHANNEL_ID);
        return channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void disarmBoot(Context context) {
        prefs(context).edit().putBoolean(BOOT_ARMED, false).commit();
    }

    static void armAfterManualStart(Context context, boolean localTest) {
        prefs(context).edit().putBoolean(BOOT_ARMED, isBootEnabled(context)
                && !localTest && hasBackgroundLocation(context)).commit();
    }

    static void markBootResumed(Context context) {
        log(context, "BOOT_RESUME · takip başladı");
    }

    static void markActive(Context context) {
        prefs(context).edit().putBoolean(WAS_ACTIVE, true).apply();
        cancel(context);
    }

    static void markInactive(Context context) {
        // Durdurma sonrası yeni bildirim için kullanıcı yeniden takip
        // başlatmalı veya hatırlatma seçeneğini tekrar açmalı.
        prefs(context).edit().putBoolean(WAS_ACTIVE, false).putBoolean(BOOT_ARMED, false).commit();
        cancel(context);
    }

    static void cancel(Context context) {
        NotificationManagerCompat.from(context).cancel(ID);
    }

    static String getEvents(Context context) {
        return prefs(context).getString(EVENTS, "");
    }

    private static void log(Context context, String event) {
        String previous = getEvents(context);
        String line = LocalDateTime.now().format(FORMAT) + "  " + event;
        String[] lines = (line + (previous.isEmpty() ? "" : "\n" + previous)).split("\n");
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < Math.min(lines.length, MAX_EVENTS); i++) {
            if (i > 0) result.append('\n');
            result.append(lines[i]);
        }
        prefs(context).edit().putString(EVENTS, result.toString()).apply();
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null
                || (!isEnabled(context) && !isBootEnabled(context))) return;
        String action = intent.getAction();
        String event;
        boolean remind;
        switch (action) {
            case Intent.ACTION_BOOT_COMPLETED: event = "BOOT_COMPLETED"; remind = true; break;
            case Intent.ACTION_POWER_CONNECTED: event = "POWER_CONNECTED"; remind = true; break;
            case Intent.ACTION_POWER_DISCONNECTED: event = "POWER_DISCONNECTED"; remind = false; break;
            case Intent.ACTION_SCREEN_ON: event = "SCREEN_ON"; remind = true; break;
            case Intent.ACTION_SCREEN_OFF: event = "SCREEN_OFF"; remind = false; break;
            case Intent.ACTION_USER_PRESENT: event = "USER_PRESENT"; remind = true; break;
            case Intent.ACTION_MY_PACKAGE_REPLACED: event = "MY_PACKAGE_REPLACED"; remind = true; break;
            default: return;
        }
        log(context, event + (GPSService.isRunning() ? " · takip açık" : " · takip kapalı"));
        // Yalnızca gerçek cihaz açılışı, açık onay ve önceki aktif oturumla devam eder.
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) && !GPSService.isRunning() && isBootArmed(context)) {
            if (canResume(context)) {
                try {
                    GPSService.markStarting();
                    context.startForegroundService(new Intent(context, GPSService.class)
                            .setAction(GPSService.ACTION_BOOT_RESUME));
                    return;
                } catch (RuntimeException e) {
                    GPSService.markStartFailed();
                    log(context, "BOOT_RESUME · sistem başlatmaya izin vermedi");
                }
            } else log(context, "BOOT_RESUME · izin eksik");
            disarmBoot(context);
        }
        if (isEnabled(context) && remind && !GPSService.isRunning()
                && prefs(context).getBoolean(WAS_ACTIVE, false)) remind(context);
    }

    private static void remind(Context context) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastReminder < REMINDER_INTERVAL_MS) return;
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;
        NotificationManagerCompat notifications = NotificationManagerCompat.from(context);
        if (!notifications.areNotificationsEnabled()) return;

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                "GPS takip hatırlatmaları", NotificationManager.IMPORTANCE_DEFAULT));
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) return;

        PendingIntent open = PendingIntent.getActivity(context, ID,
                new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            notifications.notify(ID, new NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("OBS GPS · Takip kapalı")
                    .setContentText("Araç/cihaz olayı algılandı. Takibi uygulamadan başlatabilirsiniz.")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setOnlyAlertOnce(true)
                    .addAction(android.R.drawable.ic_menu_mylocation, "Uygulamayı aç", open)
                    .build());
            lastReminder = now;
        } catch (SecurityException ignored) {}
    }
}
