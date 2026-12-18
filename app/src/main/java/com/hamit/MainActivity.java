package com.hamit;

import android.Manifest;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private EditText tokenInput;
    private CheckBox localTest, restartReminder;
    private TextView statusText, permissionStatus, tokenStatus;
    private Button saveButton, changeTokenButton, startButton, stopButton, minimizeButton;
    private boolean tokenStored;
    private boolean editingToken;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        var controller = androidx.core.view.WindowCompat
                .getInsetsController(getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(true);
        controller.setAppearanceLightNavigationBars(true);

        tokenInput = findViewById(R.id.tokenInput);
        localTest = findViewById(R.id.localTest);
        restartReminder = findViewById(R.id.restartReminder);
        statusText = findViewById(R.id.statusText);
        permissionStatus = findViewById(R.id.permissionStatus);
        tokenStatus = findViewById(R.id.tokenStatus);
        saveButton = findViewById(R.id.btnSaveDeviceName);
        changeTokenButton = findViewById(R.id.btnChangeToken);
        startButton = findViewById(R.id.btnStart);
        stopButton = findViewById(R.id.btnExit);
        minimizeButton = findViewById(R.id.btnMinimize);

        boolean debug = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        localTest.setVisibility(debug ? View.VISIBLE : View.GONE);
        if (!debug) localTest.setChecked(false);
        else localTest.setChecked(getPreferences(MODE_PRIVATE).getBoolean("localTest", false));

        localTest.setOnCheckedChangeListener((view, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("localTest", checked).apply();
            tokenInput.setText("");
            editingToken = false;
            updateTokenStatus();
            render();
        });

        restartReminder.setChecked(TrackingReminderReceiver.isEnabled(this));
        restartReminder.setOnCheckedChangeListener((view, checked) ->
                TrackingReminderReceiver.setEnabled(this, checked));

        saveButton.setOnClickListener(view -> saveToken());
        changeTokenButton.setOnClickListener(view -> {
            if (GPSService.isRunning() || !tokenStored) return;
            editingToken = !editingToken;
            tokenInput.setText("");
            render();
        });
        startButton.setOnClickListener(view -> startTracking());
        stopButton.setOnClickListener(view -> {
            TrackingReminderReceiver.markInactive(this);
            stopService(new Intent(this, GPSService.class));
            render();
        });
        minimizeButton.setOnClickListener(view -> moveTaskToBack(true));

        updateTokenStatus();
        render();
    }

    private boolean isLocalTest() {
        return localTest.getVisibility() == View.VISIBLE && localTest.isChecked();
    }

    private boolean hasLocationPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasNotificationPermission() {
        return (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this,
                Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
                && NotificationManagerCompat.from(this).areNotificationsEnabled();
    }

    private void updateTokenStatus() {
        try {
            tokenStored = GpsTokenStore.read(this, isLocalTest()) != null;
            if (!tokenStored) editingToken = true;
            tokenStatus.setText((isLocalTest() ? "Yerel test" : "OBS Sistem")
                    + (tokenStored ? " · Anahtar kayıtlı" : " · Anahtar gerekli"));
            tokenStatus.setTextColor(android.graphics.Color.parseColor(
                    tokenStored ? "#15803D" : "#64748B"));
        } catch (Exception e) {
            tokenStored = false;
            editingToken = true;
            tokenStatus.setText("Anahtar okunamadı; yeniden kaydedin.");
            tokenStatus.setTextColor(android.graphics.Color.parseColor("#B91C1C"));
        }
    }

    private void saveToken() {
        if (GPSService.isRunning()) return;
        String token = tokenInput.getText().toString().trim();
        if (!GpsTokenStore.valid(token)) {
            tokenInput.setError("Geçerli cihaz anahtarı girin.");
            return;
        }
        try {
            GpsTokenStore.save(this, isLocalTest(), token);
            tokenInput.setText("");
            editingToken = false;
            updateTokenStatus();
            render();
            Toast.makeText(this, "Cihaz anahtarı güvenli şekilde kaydedildi.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Anahtar kaydedilemedi.", Toast.LENGTH_SHORT).show();
        }
    }

    private void startTracking() {
        if (GPSService.isRunning()) return;

        try {
            if (GpsTokenStore.read(this, isLocalTest()) == null) {
                Toast.makeText(this, "Önce cihaz anahtarını kaydedin.", Toast.LENGTH_SHORT).show();
                return;
            }
        } catch (Exception e) {
            Toast.makeText(this, "Cihaz anahtarı okunamadı.", Toast.LENGTH_SHORT).show();
            return;
        }

        if (!hasLocationPermission()) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, 1001);
            return;
        }
        if (!hasNotificationPermission()) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1002);
            } else {
                Toast.makeText(this, "Uygulama bildirimlerini açın.", Toast.LENGTH_LONG).show();
            }
            return;
        }

        // Yalnızca görünür ekrandaki kullanıcı eylemi ile başlatılır.
        try {
            GPSService.markStarting();
            startForegroundService(new Intent(this, GPSService.class)
                    .setAction(GPSService.ACTION_START)
                    .putExtra(GPSService.EXTRA_LOCAL_TEST, isLocalTest()));
        } catch (RuntimeException e) {
            GPSService.markStartFailed();
        }
        render();
    }

    private void render() {
        boolean running = GPSService.isRunning();
        statusText.setText(GPSService.getStatus());
        permissionStatus.setText("Kesin konum: " + (hasLocationPermission() ? "İzinli" : "İzin gerekli")
                + "\nBildirimler: " + (hasNotificationPermission() ? "İzinli" : "İzin gerekli"));
        boolean showEditor = !running && (editingToken || !tokenStored);
        tokenInput.setVisibility(showEditor ? View.VISIBLE : View.GONE);
        saveButton.setVisibility(showEditor ? View.VISIBLE : View.GONE);
        changeTokenButton.setVisibility(tokenStored && !running ? View.VISIBLE : View.GONE);
        changeTokenButton.setText(editingToken ? "Vazgeç" : "Anahtarı değiştir");
        startButton.setEnabled(!running && tokenStored && !editingToken);
        stopButton.setEnabled(running);
        saveButton.setEnabled(!running);
        tokenInput.setEnabled(!running);
        localTest.setEnabled(!running);
    }

    @Override protected void onResume() {
        super.onResume();
        TrackingReminderReceiver.cancel(this);
        updateTokenStatus();
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        render();
        Toast.makeText(this, "İzin durumunu kontrol edip Takibi Başlat'a dokunun.", Toast.LENGTH_SHORT).show();
    }
}
