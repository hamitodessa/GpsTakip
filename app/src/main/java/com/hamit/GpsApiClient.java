package com.hamit;

import android.content.Context;
import android.content.pm.ApplicationInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

public final class GpsApiClient {

    private static final String PRODUCTION_URL = "https://obs-sistem.com/api/gps/points";
    private static final String DEBUG_URL = "http://127.0.0.1:8080/api/gps/points";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    public enum Result { SENT, EMPTY, RETRY, UNAUTHORIZED, INVALID }

    private GpsApiClient() {}

    public static Result upload(Context context, String token, JSONArray points, boolean localTest) {
        if (token == null || !TOKEN.matcher(token).matches()) return Result.UNAUTHORIZED;
        if (points == null || points.length() == 0 || points.length() > 100) return Result.INVALID;

        boolean debug = (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (localTest && !debug) return Result.INVALID;

        HttpURLConnection connection = null;
        try {
            URL url = new URL(localTest ? DEBUG_URL : PRODUCTION_URL);
            connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(30_000);
            connection.setDoOutput(true);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setRequestProperty("Accept", "application/json");

            byte[] body = new JSONObject().put("points", points).toString()
                    .getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(body.length);

            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }

            int status = connection.getResponseCode();
            if (status == 401 || status == 403) return Result.UNAUTHORIZED;
            if (status == 400 || status == 413 || status == 415) return Result.INVALID;
            if (status != 200) return Result.RETRY;

            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[1024];
                int length;
                while ((length = input.read(buffer)) != -1) {
                    if (output.size() + length > 16_384) return Result.RETRY;
                    output.write(buffer, 0, length);
                }
                JSONObject response = new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
                return response.optBoolean("success", false)
                        && response.optInt("saved", -1) == points.length()
                        ? Result.SENT : Result.RETRY;
            }
        } catch (IOException | org.json.JSONException e) {
            // Anahtar veya konum bilgisi Logcat'e yazılmaz.
            return Result.RETRY;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
