package com.hamit;

// package ...;

// package ...

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.app.NotificationCompat;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public class GPSService extends Service {

    private static final String CHANNEL_ID = "gps_service_channel";
    private static volatile boolean isRunning = false;

    private LocationManager locationManager;
    private LocationListener locationListener;

    private String fileName;
    private static final List<String> logBuffer = new CopyOnWriteArrayList<>();
    private final AtomicBoolean isUploading = new AtomicBoolean(false);

    @Override
    public void onCreate() {
        super.onCreate();

        if (isRunning) {
            LogUtils.logToFile(this, "GPSService", "Zaten çalışıyor, stopSelf()");
            stopSelf();
            return;
        }
        isRunning = true;

        createNotificationChannel();
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("GPS Takip Aktif")
                .setContentText("Konum verisi toplanıyor…")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();

        // 3. parametresiz çağrı: compileSdk bağımsız, güvenli
        startForeground(1, notification);

        LogUtils.logToFile(this, "GPSService", "onCreate tamam");
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        LogUtils.logToFile(this, "GPSService", "onStartCommand çağrıldı");

        // Direct Boot için device-protected storage
        Context dpCtx = getApplicationContext().createDeviceProtectedStorageContext();
        try { dpCtx.moveSharedPreferencesFrom(getApplicationContext(), "GPSPrefs"); } catch (Exception ignore) {}
        SharedPreferences prefs = dpCtx.getSharedPreferences("GPSPrefs", MODE_PRIVATE);

        String cachedDeviceName = (intent != null) ? intent.getStringExtra("device_name") : null;
        if (cachedDeviceName == null || cachedDeviceName.trim().isEmpty()) {
            cachedDeviceName = prefs.getString("device_name", "");
        }
        String cachedEmail = (intent != null) ? intent.getStringExtra("email_name") : null;
        if (cachedEmail == null || cachedEmail.trim().isEmpty()) {
            cachedEmail = prefs.getString("email_name", "");
        }

        if (cachedDeviceName == null || cachedDeviceName.trim().isEmpty()
                || cachedEmail == null || cachedEmail.trim().isEmpty()) {
            LogUtils.logToFile(this, "GPSService", "device_name veya email_name boş → stopSelf()");
            stopSelf();
            return START_NOT_STICKY;
        }

        cachedDeviceName = cachedDeviceName.replaceAll("[^a-zA-Z0-9_-]", "_");
        cachedEmail = cachedEmail.replaceAll("[^a-zA-Z0-9@._-]", "_");
        fileName = cachedEmail + "_" + cachedDeviceName + "_log.txt";

        try {
            locationManager = (LocationManager) getSystemService(LOCATION_SERVICE);
            locationListener = new LocationListener() {
                @Override public void onLocationChanged(Location location) { handleNewLocation(location); }
                @Override public void onStatusChanged(String provider, int status, android.os.Bundle extras) {}
                @Override public void onProviderEnabled(String provider) {}
                @Override public void onProviderDisabled(String provider) {}
            };

            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                LogUtils.logToFile(this, "GPSService", "Konum izni yok → stopSelf()");
                stopSelf();
                return START_NOT_STICKY;
            }

            // Son bilinen lokasyon varsa hemen işle
            Location lastKnown = null;
            try { lastKnown = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER); } catch (Exception ignore) {}
            if (lastKnown != null) handleNewLocation(lastKnown);

            // 15 sn / 0 m
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 15_000, 0, locationListener);
            LogUtils.logToFile(this, "GPSService", "requestLocationUpdates(GPS, 15000ms, 0m)");
        } catch (Exception e) {
            LogUtils.logToFile(this, "GPSService", "onStartCommand hata: " + e);
            stopSelf();
            return START_NOT_STICKY;
        }

        return START_STICKY;
    }

    private void handleNewLocation(Location location) {
        String datetime = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"));
        String log = datetime + "," + location.getLatitude() + "," + location.getLongitude();
        logBuffer.add(log);

        LogUtils.logToFile(this, "GPSService", "Yeni lokasyon: " + log);

        // Aynı anda tek upload thread'i
        if (isUploading.compareAndSet(false, true)) {
            new Thread(() -> {
                try {
                    List<String> sortedLogs = new java.util.ArrayList<>(logBuffer);
                    Collections.sort(sortedLogs);
                    logBuffer.removeAll(sortedLogs);

                    int ok = 0, fail = 0;
                    for (String entry : sortedLogs) {
                        boolean success = false;
                        try {
                            success = FtpUploadHelper.uploadToFTP(fileName, entry);
                        } catch (Exception ex) {
                            LogUtils.logToFile(getApplicationContext(), "GPSService", "FTP upload ex: " + ex);
                        }
                        if (!success) {
                            try {
                                CachedLogHelper.cacheLogLocally(getApplicationContext(), entry);
                                fail++;
                            } catch (Exception ce) {
                                LogUtils.logToFile(getApplicationContext(), "GPSService", "Cache hata: " + ce);
                            }
                        } else {
                            ok++;
                        }
                    }
                    try {
                        CachedLogHelper.sendCachedLogs(getApplicationContext(), fileName);
                    } catch (Exception ex) {
                        LogUtils.logToFile(getApplicationContext(), "GPSService", "sendCachedLogs hata: " + ex);
                    }

                    LogUtils.logToFile(getApplicationContext(), "GPSService",
                            "Upload bitti. OK=" + ok + " FAIL=" + fail + " bufferSize=" + logBuffer.size());
                } finally {
                    isUploading.set(false);
                }
            }, "gps-uploader").start();
        }
    }

    private void createNotificationChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "GPS Servis Kanalı", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("Konum servisi bildirimi");
        manager.createNotificationChannel(channel);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        try {
            if (locationManager != null && locationListener != null) {
                locationManager.removeUpdates(locationListener);
            }
        } catch (Exception ignore) {}

        isRunning = false;
        LogUtils.logToFile(this, "GPSService", "Servis durduruldu");
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) { return null; }
}
