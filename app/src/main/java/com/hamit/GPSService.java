package com.hamit;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class GPSService extends Service {
    public static final String ACTION_START = "com.hamit.gps.START";
    public static final String ACTION_STOP = "com.hamit.gps.STOP";
    public static final String EXTRA_LOCAL_TEST = "local_test";
    public static final String CHANNEL_ID = "gps_service_channel";
    private static final int NOTIFICATION_ID = 1;
    private static volatile boolean running;
    private static volatile boolean starting;
    private static volatile String status = "Takip kapalı";

    private volatile boolean active;
    private LocationManager locationManager;
    private LocationListener locationListener;
    private HandlerThread locationThread;
    private ScheduledExecutorService uploader;
    private long startedNanos;

    public static boolean isRunning() { return running || starting; }
    public static String getStatus() { return status; }
    public static void markStarting() { starting = true; status = "Takip başlatılıyor…"; }
    public static void markStartFailed() { starting = false; status = "Takip başlatılamadı"; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopTracking("Takip kapalı");
            return START_NOT_STICKY;
        }
        if (!ACTION_START.equals(action)) {
            if (!active) stopTracking("Takip kapalı");
            return START_NOT_STICKY;
        }
        if (active) return START_NOT_STICKY;

        try {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                    != PackageManager.PERMISSION_GRANTED || !NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                stopTracking("Konum ve bildirim izinleri gerekli");
                return START_NOT_STICKY;
            }

            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    "Aktif GPS takibi", NotificationManager.IMPORTANCE_LOW));
            if (manager.getNotificationChannel(CHANNEL_ID).getImportance() == NotificationManager.IMPORTANCE_NONE) {
                stopTracking("GPS bildirim kanalı kapalı");
                return START_NOT_STICKY;
            }

            PendingIntent stop = PendingIntent.getService(this, 1,
                    new Intent(this, GPSService.class).setAction(ACTION_STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            startForeground(NOTIFICATION_ID, new NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle("OBS GPS: Takip açık")
                    .setContentText("Konumlar yetkili sunucuya gönderiliyor")
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Takibi durdur", stop)
                    .build());

            final boolean localTest = intent.getBooleanExtra(EXTRA_LOCAL_TEST, false);
            final String token = GpsTokenStore.read(this, localTest);
            if (token == null) {
                stopTracking("Cihaz anahtarı gerekli");
                return START_NOT_STICKY;
            }

            locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
            if (locationManager == null || !locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                stopTracking("GPS konumu kapalı");
                return START_NOT_STICKY;
            }
            startedNanos = SystemClock.elapsedRealtimeNanos();
            active = true;
            running = true;
            starting = false;
            status = "Takip açık · GPS bekleniyor";

            locationThread = new HandlerThread("gps-location");
            locationThread.start();
            locationListener = new LocationListener() {
                @Override public void onLocationChanged(Location location) {
                    if (!active || location.getElapsedRealtimeNanos() < startedNanos) return;
                    try {
                        GpsQueue queue = new GpsQueue(getApplicationContext());
                        try {
                            queue.enqueue(token, localTest,
                                    LocalDateTime.ofInstant(Instant.ofEpochMilli(location.getTime()), ZoneId.systemDefault()),
                                    location.getLatitude(), location.getLongitude());
                            status = "Takip açık · Gönderim bekleyen: " + queue.pendingCount(token, localTest);
                        } finally {
                            queue.close();
                        }
                    } catch (RuntimeException e) {
                        status = "Yerel GPS kaydı başarısız";
                        stopTracking(status);
                    }
                }
                @Override public void onStatusChanged(String provider, int status, android.os.Bundle extras) {}
                @Override public void onProviderEnabled(String provider) {}
                @Override public void onProviderDisabled(String provider) {
                    stopTracking("GPS kapatıldı");
                }
            };

            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 15_000, 0,
                    locationListener, locationThread.getLooper());

            uploader = Executors.newSingleThreadScheduledExecutor();
            uploader.scheduleWithFixedDelay(() -> {
                if (!active) return;
                GpsQueue queue = new GpsQueue(getApplicationContext());
                try {
                    for (int i = 0; i < 3 && active; i++) {
                        GpsApiClient.Result result = queue.flushBatch(token, localTest);
                        if (!active) break;
                        if (result == GpsApiClient.Result.UNAUTHORIZED) {
                            stopTracking("Cihaz anahtarı reddedildi");
                            break;
                        }
                        if (result == GpsApiClient.Result.INVALID) {
                            stopTracking("GPS verisi sunucu tarafından reddedildi");
                            break;
                        }
                        if (result == GpsApiClient.Result.RETRY) {
                            status = "Takip açık · Çevrimdışı, kayıtlar saklanıyor";
                            break;
                        }
                        if (result == GpsApiClient.Result.EMPTY) break;
                        status = "Takip açık · Gönderim bekleyen: " + queue.pendingCount(token, localTest);
                    }
                } catch (RuntimeException e) {
                    if (active) stopTracking("GPS kuyruğu okunamadı");
                } finally {
                    queue.close();
                }
            }, 0, 15, TimeUnit.SECONDS);

        } catch (Exception e) {
            stopTracking("Takip başlatılamadı; izinleri ve GPS'i kontrol edin");
        }
        return START_NOT_STICKY;
    }

    private void stopTracking(String message) {
        active = false;
        running = false;
        starting = false;
        status = message;
        stopSelf();
    }

    @Override
    public void onDestroy() {
        active = false;
        running = false;
        starting = false;
        if (status.startsWith("Takip açık") || status.startsWith("Takip başlatılıyor")) status = "Takip kapalı";
        if (locationManager != null && locationListener != null) {
            try { locationManager.removeUpdates(locationListener); } catch (RuntimeException ignored) {}
        }
        if (locationThread != null) locationThread.quitSafely();
        if (uploader != null) uploader.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Nullable
    @Override public IBinder onBind(Intent intent) { return null; }
}
