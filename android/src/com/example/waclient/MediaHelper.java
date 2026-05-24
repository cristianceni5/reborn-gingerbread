package com.example.waclient;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.os.Environment;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MediaHelper {
    public static Bitmap loadPreview(String url) throws Exception {
        Bitmap cached = ImageCache.get(url);
        if (cached != null) return cached;

        byte[] data = downloadBytes(url, 1024 * 1024);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, 220, 160);
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        ImageCache.put(url, bitmap);
        return bitmap;
    }

    public static Bitmap loadViewerBitmap(String url) throws Exception {
        Bitmap cached = ImageCache.get("viewer:" + url);
        if (cached != null) return cached;

        byte[] data = downloadBytes(url, 8 * 1024 * 1024);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, 900, 900);
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        ImageCache.put("viewer:" + url, bitmap);
        return bitmap;
    }

    public static Bitmap loadPreview(MessageItem item) throws Exception {
        String key = previewUrl(item);
        Bitmap cached = ImageCache.get(key);
        if (cached != null) return cached;

        byte[] data;
        if (item.localPath != null && item.localPath.length() > 0 && new File(item.localPath).exists() && !"sticker".equals(mediaType(item))) {
            Bitmap bitmap = loadPreviewFile(item.localPath, 220, 160);
            ImageCache.put(key, bitmap);
            return bitmap;
        } else {
            data = downloadBytes(key, 1024 * 1024);
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, 220, 160);
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        ImageCache.put(key, bitmap);
        return bitmap;
    }

    public static String previewUrl(MessageItem item) {
        if (item == null) return "";
        String url = item.mediaUrl == null ? "" : item.mediaUrl;
        if ("sticker".equals(mediaType(item)) && url.length() > 0) {
            return url + (url.indexOf('?') >= 0 ? "&preview=1" : "?preview=1");
        }
        return item.localPath != null && item.localPath.length() > 0 ? item.localPath : url;
    }

    public static String playableUrl(MessageItem item) {
        if (item == null || item.mediaUrl == null) return "";
        String url = item.mediaUrl;
        if ("audio".equals(mediaType(item))) {
            return url + (url.indexOf('?') >= 0 ? "&play=1" : "?play=1");
        }
        if ("sticker".equals(mediaType(item))) {
            return url + (url.indexOf('?') >= 0 ? "&preview=1" : "?preview=1");
        }
        return url;
    }

    public static String mediaType(MessageItem item) {
        if (item == null || item.mediaType == null) return "";
        String type = item.mediaType.toLowerCase(java.util.Locale.US);
        if ("ptt".equals(type) || type.indexOf("audio") >= 0) return "audio";
        if (type.indexOf("video") >= 0) return "video";
        if (type.indexOf("sticker") >= 0) return "sticker";
        if (type.indexOf("image") >= 0) return "image";
        return type;
    }

    private static Bitmap loadPreviewFile(String path, int reqWidth, int reqHeight) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, bounds);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, reqWidth, reqHeight);
        return BitmapFactory.decodeFile(path, opts);
    }

    public static Bitmap loadAvatar(String url) throws Exception {
        Bitmap cached = ImageCache.get(url);
        if (cached != null) return cached;

        byte[] data = downloadBytes(url, 256 * 1024);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, 48, 48);
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        bitmap = toCircle(bitmap);
        ImageCache.put(url, bitmap);
        return bitmap;
    }

    public static Bitmap toCircle(Bitmap src) {
        if (src == null) return null;
        int size = Math.min(src.getWidth(), src.getHeight());
        if (size <= 0) return src;
        Bitmap output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        canvas.drawCircle(size / 2.0f, size / 2.0f, size / 2.0f, paint);
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));
        int ox = (src.getWidth() - size) / 2;
        int oy = (src.getHeight() - size) / 2;
        canvas.drawBitmap(src, -ox, -oy, paint);
        return output;
    }

    public static File downloadToSd(String url, String fileName) throws Exception {
        return downloadToSd(url, fileName, 12 * 1024 * 1024);
    }

    public static File downloadToSd(MessageItem item) throws Exception {
        int maxBytes = maxDownloadBytes(item);
        return downloadToSd(item.mediaUrl, item.mediaName, maxBytes);
    }

    private static File downloadToSd(String url, String fileName, int maxBytes) throws Exception {
        byte[] data = downloadBytes(url + (url.indexOf('?') >= 0 ? "&download=1" : "?download=1"), maxBytes);
        File dir = mediaDir();
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, cleanName(fileName));
        if (out.exists() && out.length() == data.length) return out;
        FileOutputStream fos = new FileOutputStream(out);
        try {
            fos.write(data);
        } finally {
            fos.close();
        }
        return out;
    }

    private static int maxDownloadBytes(MessageItem item) {
        String type = item == null || item.mediaType == null ? "" : item.mediaType.toLowerCase(java.util.Locale.US);
        if (type.indexOf("video") >= 0) return 64 * 1024 * 1024;
        if (type.indexOf("audio") >= 0 || "ptt".equals(type)) return 24 * 1024 * 1024;
        if (type.indexOf("image") >= 0 || type.indexOf("sticker") >= 0) return 16 * 1024 * 1024;
        return 24 * 1024 * 1024;
    }

    public static File mediaDir() {
        return new File(new File(Environment.getExternalStorageDirectory(), "WAReborn"), "Media");
    }

    public static boolean localExists(String path) {
        return path != null && path.length() > 0 && new File(path).exists();
    }

    private static byte[] readFile(File file, int maxBytes) throws Exception {
        if (file.length() > maxBytes) throw new Exception("Media troppo grande");
        FileInputStream fis = new FileInputStream(file);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int total = 0;
            int read;
            while ((read = fis.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) throw new Exception("Media troppo grande");
                bos.write(buffer, 0, read);
            }
            return bos.toByteArray();
        } finally {
            fis.close();
        }
    }

    private static byte[] downloadBytes(String url, int maxBytes) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(20000);
        conn.setUseCaches(true);
        conn.connect();
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
            InputStream is = new BufferedInputStream(conn.getInputStream());
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buffer = new byte[4096];
                int total = 0;
                int read;
                while ((read = is.read(buffer)) != -1) {
                    total += read;
                    if (total > maxBytes) throw new Exception("Media troppo grande");
                    bos.write(buffer, 0, read);
                }
                return bos.toByteArray();
            } finally {
                is.close();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static int sampleSize(int width, int height, int reqWidth, int reqHeight) {
        int sample = 1;
        while ((width / sample) > reqWidth || (height / sample) > reqHeight) {
            sample *= 2;
        }
        return sample < 1 ? 1 : sample;
    }

    private static String cleanName(String value) {
        String name = value == null || value.length() == 0 ? "media.bin" : value;
        return name.replace('\\', '_').replace('/', '_').replace(':', '_').replace('*', '_').replace('?', '_').replace('"', '_').replace('<', '_').replace('>', '_').replace('|', '_');
    }
}
