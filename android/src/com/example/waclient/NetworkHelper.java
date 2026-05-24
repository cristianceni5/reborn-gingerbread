package com.example.waclient;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URL;

public class NetworkHelper {
    public static final String DEFAULT_BASE = "http://192.168.1.156:3000/api";

    private static final String PREFS = "wa_reborn";
    private static final String KEY_BASE_URL = "base_url";

    private static String baseUrl = DEFAULT_BASE;

    public static class ApiException extends Exception {
        public int statusCode;
        public String serverStatus;
        public String detail;

        public ApiException(int statusCode, String body) {
            super(body);
            this.statusCode = statusCode;
            parseBody(body);
        }

        private void parseBody(String body) {
            try {
                JSONObject obj = new JSONObject(body == null ? "" : body);
                serverStatus = obj.optString("status", "");
                detail = obj.optString("detail", obj.optString("error", body));
            } catch (Exception ignored) {
                detail = body;
            }
        }
    }

    public static void init(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        baseUrl = prefs.getString(KEY_BASE_URL, DEFAULT_BASE);
    }

    public static String getBaseUrl() {
        return baseUrl;
    }

    public static String url(String path) {
        if (path == null || path.length() == 0) return "";
        if (path.indexOf("http") == 0) return path;
        String clean = path;
        if (clean.indexOf("/api/") == 0) clean = clean.substring(4);
        if (clean.charAt(0) != '/') clean = "/" + clean;
        return baseUrl + clean;
    }

    public static void setBaseUrl(Context context, String value) {
        String clean = sanitizeBaseUrl(value);
        baseUrl = clean;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_BASE_URL, clean)
                .commit();
    }

    private static String sanitizeBaseUrl(String value) {
        String clean = value == null ? "" : value.trim();
        if (clean.length() == 0) return DEFAULT_BASE;
        while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
        if (clean.endsWith("/api")) return clean;
        return clean + "/api";
    }

    public static String get(String path) throws Exception {
        HttpURLConnection conn = open(path, "GET");
        return readResponse(conn);
    }

    public static String post(String path, JSONObject body) throws Exception {
        HttpURLConnection conn = open(path, "POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

        byte[] data = body.toString().getBytes("UTF-8");
        OutputStream os = conn.getOutputStream();
        try {
            os.write(data);
        } finally {
            os.close();
        }

        return readResponse(conn);
    }

    private static HttpURLConnection open(String path, String method) throws Exception {
        URL url = new URL(baseUrl + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(10000);
        conn.setUseCaches(false);
        return conn;
    }

    private static String readResponse(HttpURLConnection conn) throws Exception {
        try {
            int code = conn.getResponseCode();
            InputStream stream = code >= 200 && code < 300
                    ? conn.getInputStream()
                    : conn.getErrorStream();
            String text = readAll(stream);
            if (code < 200 || code >= 300) {
                throw new ApiException(code, text);
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream stream) throws Exception {
        if (stream == null) return "";
        BufferedReader br = new BufferedReader(new InputStreamReader(stream, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return sb.toString();
    }

    public static String describe(Exception e) {
        if (e == null) return "Errore sconosciuto";
        if (e instanceof SocketTimeoutException) return "Timeout rete";
        if (e instanceof ConnectException) return "Server non raggiungibile";
        if (e instanceof UnknownHostException) return "IP server non valido";
        if (e instanceof ApiException) {
            ApiException api = (ApiException) e;
            if (api.statusCode == 503) {
                if ("qr".equals(api.serverStatus)) return "Attendo login QR";
                if ("authenticated".equals(api.serverStatus)) return "WhatsApp si sta preparando";
                if ("starting".equals(api.serverStatus)) return "Server in avvio";
                if ("disconnected".equals(api.serverStatus)) return "WhatsApp disconnesso";
                return "WhatsApp non pronto";
            }
            if (api.statusCode == 404) return "Dato non disponibile";
            return "HTTP " + api.statusCode;
        }
        String message = e.getMessage();
        return message == null || message.length() == 0 ? "Errore rete" : message;
    }
}
