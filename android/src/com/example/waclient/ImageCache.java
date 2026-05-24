package com.example.waclient;

import android.graphics.Bitmap;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

public class ImageCache {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static int currentBytes = 0;
    private static HashSet<String> loading = new HashSet<String>();
    private static LinkedHashMap<String, Bitmap> cache = new LinkedHashMap<String, Bitmap>(32, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return false;
        }
    };

    public static synchronized Bitmap get(String key) {
        return cache.get(key);
    }

    public static synchronized boolean beginLoad(String key) {
        if (key == null || key.length() == 0) return false;
        if (cache.containsKey(key) || loading.contains(key)) return false;
        loading.add(key);
        return true;
    }

    public static synchronized void endLoad(String key) {
        if (key != null) loading.remove(key);
    }

    public static synchronized void put(String key, Bitmap bitmap) {
        if (key == null || key.length() == 0 || bitmap == null) return;
        Bitmap previous = cache.put(key, bitmap);
        if (previous != null) currentBytes -= bytesOf(previous);
        currentBytes += bytesOf(bitmap);
        trim();
    }

    private static void trim() {
        while (currentBytes > MAX_BYTES && cache.size() > 1) {
            String eldestKey = cache.keySet().iterator().next();
            Bitmap removed = cache.remove(eldestKey);
            if (removed != null) currentBytes -= bytesOf(removed);
        }
    }

    private static int bytesOf(Bitmap bitmap) {
        return bitmap == null ? 0 : bitmap.getRowBytes() * bitmap.getHeight();
    }
}
