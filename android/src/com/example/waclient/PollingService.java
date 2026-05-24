package com.example.waclient;

import android.app.Service;
import android.content.Intent;
import android.os.AsyncTask;
import android.os.Handler;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

public class PollingService extends Service {
    public static final String ACTION_NEW_MESSAGES = "com.example.waclient.NEW_MESSAGES";
    public static final String EXTRA_PAYLOAD = "payload";

    private static final int INTERVAL_MS = 4000;

    private Handler handler = new Handler();
    private CacheStore cacheStore;
    private long lastTimestamp = 0;
    private boolean running = false;

    private Runnable pollRunnable = new Runnable() {
        public void run() {
            new AsyncTask<Void, Void, String>() {
                protected String doInBackground(Void... values) {
                    try {
                        return NetworkHelper.get("/poll?since=" + lastTimestamp);
                    } catch (Exception e) {
                        return null;
                    }
                }

                protected void onPostExecute(String result) {
                    if (result != null && result.length() > 2) {
                        try {
                            JSONArray arr = new JSONArray(result);
                            if (arr.length() > 0) {
                                cacheIncoming(arr);
                                lastTimestamp = arr.getJSONObject(arr.length() - 1)
                                        .optLong("timestamp", lastTimestamp);
                                Intent intent = new Intent(ACTION_NEW_MESSAGES);
                                intent.putExtra(EXTRA_PAYLOAD, result);
                                sendBroadcast(intent);
                            }
                        } catch (Exception ignored) {
                        }
                    }

                    if (running) handler.postDelayed(pollRunnable, INTERVAL_MS);
                }
            }.execute();
        }
    };

    public void onCreate() {
        super.onCreate();
        NetworkHelper.init(this);
        cacheStore = new CacheStore(this);
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) {
            running = true;
            handler.post(pollRunnable);
        }
        return START_STICKY;
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    public void onDestroy() {
        running = false;
        handler.removeCallbacks(pollRunnable);
        if (cacheStore != null) cacheStore.close();
        super.onDestroy();
    }

    private void cacheIncoming(JSONArray arr) {
        try {
            java.util.ArrayList<MessageItem> items = new java.util.ArrayList<MessageItem>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                MessageItem item = new MessageItem();
                item.id = obj.optString("id");
                item.chatId = obj.optString("chatId", obj.optString("from"));
                item.body = obj.optString("body");
                item.from = obj.optString("from");
                item.senderId = obj.optString("senderId", item.from);
                item.senderName = obj.optString("senderName", item.from);
                item.fromMe = obj.optBoolean("fromMe", false);
                item.timestamp = obj.optLong("timestamp", 0);
                item.isMedia = obj.optBoolean("isMedia", false);
                item.mediaType = obj.optString("mediaType", "");
                item.mediaUrl = obj.optString("mediaUrl", "");
                item.mediaName = obj.optString("mediaName", "");
                item.mediaMime = obj.optString("mediaMime", "");
                item.localPath = obj.optString("localPath", "");
                item.mediaSize = obj.optLong("mediaSize", 0);
                item.downloadedAt = obj.optLong("downloadedAt", 0);
                item.mediaDuration = obj.optInt("mediaDuration", 0);
                if (item.isMedia && item.mediaUrl != null && item.mediaUrl.indexOf("http") != 0) {
                    item.mediaUrl = NetworkHelper.url(item.mediaUrl);
                }
                items.add(item);
            }
            cacheStore.saveIncomingBatch(items);
        } catch (Exception ignored) {
        }
    }
}
