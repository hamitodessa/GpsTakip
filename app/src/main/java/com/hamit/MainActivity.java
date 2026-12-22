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
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {
    private static final String[] THEME_LABELS = {"Sistem", "Açık", "Koyu"};
    private static final int[] THEME_MODES = {AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private EditText tokenInput;
    private CheckBox localTest, restartReminder, bootResume;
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
        AppCompatDelegate.setDefaultNightMode(THEME_MODES[getThemeChoice()]);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        var controller = androidx.core.view.WindowCompat
                .getInsetsController(getWindow(), getWindow().getDecorView());
        boolean light = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        controller.setAppearanceLightStatusBars(light);
        controller.setAppearanceLightNavigationBars(light);

        Button themeButton = findViewById(R.id.btnTheme);
        themeButton.setText("Tema: " + THEME_LABELS[getThemeChoice()]);
        themeButton.setOnClickListener(view -> showThemeDialog(themeButton));

        tokenInput = findViewById(R.id.tokenInput);
        localTest = findViewById(R.id.localTest);
        restartReminder = findViewById(R.id.restartReminder);
        bootResume = findViewById(R.id.bootResume);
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
            VehicleEventReceiver.disarmBoot(this);
            getPreferences(MODE_PRIVATE).edit().putBoolean("localTest", checked).apply();
            tokenInput.setText("");
            editingToken = false;
            updateTokenStatus();
            render();
        });

        restartReminder.setChecked(VehicleEventReceiver.isEnabled(this));
        restartReminder.setOnCheckedChangeListener((view, checked) ->
                VehicleEventReceiver.setEnabled(this, checked));

        bootResume.setChecked(VehicleEventReceiver.isBootEnabled(this));
        bootResume.setOnCheckedChangeListener((view, checked) -> {
            if (checked) {
                new androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("Yeniden açılışta otomatik devam")
                        .setMessage("Bu seçenek cihaz yeniden açıldığında önceki aktif GPS oturumunu devam ettirir. Konumlar OBS Sistem'e gönderilir ve takip bildirimi görünür. Yalnızca kendi cihazınızda veya açık rıza ile etkinleştirin. Etkinleştirdikten sonra takibi elle başlatmalısınız.")
                        .setPositiveButton("Onaylıyorum", (dialog, which) -> {
                            VehicleEventReceiver.setBootEnabled(this, true);
                            render();
                        })
                        .setNegativeButton("Vazgeç", (dialog, which) -> bootResume.setChecked(false))
                        .setOnCancelListener(dialog -> bootResume.setChecked(false))
                        .show();
            } else VehicleEventReceiver.setBootEnabled(this, false);
            render();
        });

        findViewById(R.id.btnVehicleEvents).setOnClickListener(view -> showVehicleEvents());
        saveButton.setOnClickListener(view -> saveToken());
        changeTokenButton.setOnClickListener(view -> {
            if (GPSService.isRunning() || !tokenStored) return;
            editingToken = !editingToken;
            tokenInput.setText("");
            render();
        });
        startButton.setOnClickListener(view -> startTracking());
        stopButton.setOnClickListener(view -> {
            VehicleEventReceiver.markInactive(this);
            stopService(new Intent(this, GPSService.class));
            render();
        });
        minimizeButton.setOnClickListener(view -> moveTaskToBack(true));

        updateTokenStatus();
        render();
    }

    private int getThemeChoice() {
        int choice = getSharedPreferences("gps_theme", MODE_PRIVATE).getInt("choice", 0);
        return choice >= 0 && choice < THEME_MODES.length ? choice : 0;
    }

    private void showThemeDialog(Button themeButton) {
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Tema seçimi")
                .setSingleChoiceItems(THEME_LABELS, getThemeChoice(), (dialog, choice) -> {
                    dialog.dismiss();
                    if (choice == getThemeChoice()) return;
                    getSharedPreferences("gps_theme", MODE_PRIVATE).edit().putInt("choice", choice).apply();
                    themeButton.setText("Tema: " + THEME_LABELS[choice]);
                    AppCompatDelegate.setDefaultNightMode(THEME_MODES[choice]);
                })
                .setNegativeButton("Kapat", null)
                .show();
    }

    private void showVehicleEvents() {
        String events = VehicleEventReceiver.getEvents(this);
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Araç olayları")
                .setMessage(events.isEmpty() ? "Henüz olay kaydı yok. Hatırlatmayı açıp cihazı test edin." : events)
                .setPositiveButton("Kapat", null)
                .setNeutralButton("Kopyala", (dialog, which) -> {
                    android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
                    if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Araç olayları", events));
                })
                .show();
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
            tokenStatus.setTextColor(ContextCompat.getColor(this,
                    tokenStored ? R.color.gps_success_text : R.color.gps_muted));
        } catch (Exception e) {
            tokenStored = false;
            editingToken = true;
            tokenStatus.setText("Anahtar okunamadı; yeniden kaydedin.");
            tokenStatus.setTextColor(ContextCompat.getColor(this, R.color.gps_error_text));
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
            VehicleEventReceiver.disarmBoot(this);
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

        if (VehicleEventReceiver.isBootEnabled(this) && !isLocalTest()
                && !VehicleEventReceiver.hasBackgroundLocation(this)) {
            new androidx.appcompat.app.AlertDialog.Builder(this)
                    .setTitle("Arka plan konum izni")
                    .setMessage("Otomatik devam için İzinler > Konum > Her zaman izin ver seçeneğini açın. İstemiyorsanız otomatik devam seçeneğini kapatarak normal takibi başlatabilirsiniz.")
                    .setPositiveButton("Ayarları aç", (dialog, which) -> {
                        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:" + getPackageName())));
                    })
                    .setNegativeButton("Vazgeç", null)
                    .show();
            return;
        }

        // Normal takip görünür ekrandaki kullanıcı eylemi ile başlatılır.
        try {
            GPSService.markStarting();
            startForegroundService(new Intent(this, GPSService.class)
                    .setAction(GPSService.ACTION_START)
                    .putExtra(GPSService.EXTRA_LOCAL_TEST, isLocalTest()));
        } catch (RuntimeException e) {
            GPSService.markStartFailed();
            VehicleEventReceiver.disarmBoot(this);
        }
        render();
    }

    private void render() {
        boolean running = GPSService.isRunning();
        statusText.setText(GPSService.getStatus());
        statusText.setTextColor(ContextCompat.getColor(this,
                running ? R.color.gps_success_text : R.color.gps_error_text));
        statusText.setTypeface(statusText.getTypeface(), android.graphics.Typeface.BOLD);
        permissionStatus.setText("Kesin konum: " + (hasLocationPermission() ? "İzinli" : "İzin gerekli")
                + "\nBildirimler: " + (hasNotificationPermission() ? "İzinli" : "İzin gerekli")
                + (VehicleEventReceiver.isBootEnabled(this) ? "\nArka plan konumu: "
                + (VehicleEventReceiver.hasBackgroundLocation(this) ? "İzinli" : "İzin gerekli")
                + "\nOtomatik devam: " + (VehicleEventReceiver.isBootArmed(this) ? "Hazır" : "Elle takip başlatılmalı") : ""));
        boolean showEditor = !running && (editingToken || !tokenStored);
        tokenInput.setVisibility(showEditor ? View.VISIBLE : View.GONE);
        saveButton.setVisibility(showEditor ? View.VISIBLE : View.GONE);
        changeTokenButton.setVisibility(tokenStored && !running ? View.VISIBLE : View.GONE);
        changeTokenButton.setText(editingToken ? "Vazgeç" : "Anahtarı değiştir");
        boolean canStop = running || VehicleEventReceiver.isBootArmed(this);

        startButton.setVisibility(canStop ? View.GONE : View.VISIBLE);
        stopButton.setVisibility(canStop ? View.VISIBLE : View.GONE);

        startButton.setEnabled(!canStop && tokenStored && !editingToken);
        stopButton.setEnabled(canStop);
        saveButton.setEnabled(!running);
        tokenInput.setEnabled(!running);
        localTest.setEnabled(!running);
    }

    @Override protected void onResume() {
        super.onResume();
        VehicleEventReceiver.cancel(this);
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
