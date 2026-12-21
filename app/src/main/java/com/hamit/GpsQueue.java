package com.hamit;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

public final class GpsQueue extends SQLiteOpenHelper {

    private static final String TABLE = "gps_queue";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Object UPLOAD_LOCK = new Object();
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.ROOT);

    private final Context context;

    public GpsQueue(Context context) {
        super(context.getApplicationContext(),
                new File(context.getNoBackupFilesDir(), "gps_queue.db").getAbsolutePath(),
                null, 2);
        this.context = context.getApplicationContext();
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE gps_queue (id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "scope TEXT NOT NULL, timestamp TEXT NOT NULL, "
                + "latitude REAL NOT NULL, longitude REAL NOT NULL, "
                + "accuracy REAL, speed REAL)");
        db.execSQL("CREATE INDEX gps_queue_scope_id ON gps_queue(scope, id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion == 1 && newVersion == 2) {
            db.execSQL("ALTER TABLE gps_queue ADD COLUMN accuracy REAL");
            db.execSQL("ALTER TABLE gps_queue ADD COLUMN speed REAL");
            return;
        }
        throw new IllegalStateException("GPS kuyruk şeması güncellemesi gerekli.");
    }

    // Veri ağ isteğinden önce diske yazılır.
    public void enqueue(String token, boolean localTest, LocalDateTime timestamp,
                        double latitude, double longitude, Double accuracy, Double speed) {
        if (timestamp == null || !Double.isFinite(latitude) || !Double.isFinite(longitude)
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Geçersiz konum.");
        }

        ContentValues values = new ContentValues();
        values.put("scope", scope(token, localTest));
        values.put("timestamp", timestamp.format(TIME_FORMAT));
        values.put("latitude", latitude);
        values.put("longitude", longitude);
        values.put("accuracy", accuracy);
        values.put("speed", speed);
        getWritableDatabase().insertOrThrow(TABLE, null, values);
    }

    public long pendingCount(String token, boolean localTest) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM gps_queue WHERE scope = ?",
                new String[]{scope(token, localTest)})) {
            return cursor.moveToFirst() ? cursor.getLong(0) : 0;
        }
    }

    // Tek seferde 100 kayıt. Sunucu onaylamadan hiçbir kayıt silinmez.
    public GpsApiClient.Result flushBatch(String token, boolean localTest) {
        synchronized (UPLOAD_LOCK) {
            String scope = scope(token, localTest);
            JSONArray points = new JSONArray();
            List<Long> ids = new ArrayList<>();

            try (Cursor cursor = getReadableDatabase().query(TABLE,
                    new String[]{"id", "timestamp", "latitude", "longitude", "accuracy", "speed"},
                    "scope = ?", new String[]{scope}, null, null, "id ASC", "100")) {
                while (cursor.moveToNext()) {
                    ids.add(cursor.getLong(0));

                    JSONObject point = new JSONObject()
                            .put("timestamp", cursor.getString(1))
                            .put("latitude", cursor.getDouble(2))
                            .put("longitude", cursor.getDouble(3));

                    if (!cursor.isNull(4)) point.put("accuracy", cursor.getDouble(4));
                    if (!cursor.isNull(5)) point.put("speed", cursor.getDouble(5));

                    points.put(point);
                }
            } catch (JSONException e) {
                return GpsApiClient.Result.INVALID;
            }

            if (ids.isEmpty()) return GpsApiClient.Result.EMPTY;

            GpsApiClient.Result result = GpsApiClient.upload(context, token, points, localTest);
            if (result != GpsApiClient.Result.SENT) return result;

            SQLiteDatabase db = getWritableDatabase();
            db.beginTransaction();
            try {
                for (Long id : ids) {
                    db.delete(TABLE, "scope = ? AND id = ?", new String[]{scope, id.toString()});
                }
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
            return GpsApiClient.Result.SENT;
        }
    }

    // Anahtarı veya ortamı değiştirince eski konumlar yeni cihaza gönderilmez.
    private static String scope(String token, boolean localTest) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("Geçersiz cihaz anahtarı.");
        }
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte value : bytes) {
                hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            }
            return (localTest ? "test:" : "prod:") + hex;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 bulunamadı.", e);
        }
    }
}
