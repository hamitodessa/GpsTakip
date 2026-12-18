package com.hamit;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

public class TrackingReminderReceiver extends BroadcastReceiver {
    private static final String PREF = "gps_restart_reminder";
    private static final String ENABLED = "enabled";
    private static final String WAS_ACTIVE = "was_active";
    private static final String CHANNEL = "gps_restart_reminder_channel";
    private static final int ID = 20;

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(ENABLED, false);
    }

    static void setEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(ENABLED, enabled).apply();
        if (!enabled) cancel(context);
    }

    static void markActive(Context context) {
        prefs(context).edit().putBoolean(WAS_ACTIVE, true).apply();
        cancel(context);
    }

    static void markInactive(Context context) {
        prefs(context).edit().putBoolean(WAS_ACTIVE, false).apply();
        cancel(context);
    }

    static void cancel(Context context) {
        NotificationManagerCompat.from(context).cancel(ID);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;

        SharedPreferences preferences = prefs(context);
        boolean remind = isEnabled(context) && preferences.getBoolean(WAS_ACTIVE, false);
        // Önceki oturum yalnızca hatırlatma amacıyla kullanılır; yeni oturum değildir.
        preferences.edit().putBoolean(WAS_ACTIVE, false).apply();
        if (!remind) return;

        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return;

        NotificationManagerCompat notifications = NotificationManagerCompat.from(context);
        if (!notifications.areNotificationsEnabled()) return;

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                "GPS takip hatırlatmaları", NotificationManager.IMPORTANCE_DEFAULT));

        PendingIntent open = PendingIntent.getActivity(context, ID,
                new Intent(context, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        // Bildirim sadece ekranı açar. Konum servisini başlatmaz.
        try {
            notifications.notify(ID, new NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("OBS GPS · Takip kapalı")
                    .setContentText("Telefon yeniden başladı. Dilerseniz takibi uygulamadan başlatın.")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .addAction(android.R.drawable.ic_menu_mylocation, "Uygulamayı aç", open)
                    .build());
        } catch (SecurityException ignored) {
            // Bildirim izni geri alınmışsa herhangi bir işlem yapılmaz.
        }
    }
}
