package com.example.waclient;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.ImageView;
import android.widget.AdapterView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;

public class ChatActivity extends Activity implements MessageAdapter.MediaActions {
    private String chatId;
    private String chatName;
    private String memberNames;
    private String profilePicUrl;
    private boolean isGroup;
    private int memberCount;
    private TextView txtTitle;
    private TextView txtSubtitle;
    private TextView txtEmptyMessages;
    private TextView txtAvatar;
    private ImageView imgAvatar;
    private ListView listMessages;
    private EditText editMessage;
    private ArrayList<MessageItem> messages = new ArrayList<MessageItem>();
    private MessageAdapter adapter;
    private CacheStore cacheStore;
    private Exception loadError;
    private Exception sendError;
    private MediaPlayer audioPlayer;
    private String playingAudioUrl;
    private boolean audioPrepared;
    private Handler audioHandler = new Handler();
    private Runnable audioTicker = new Runnable() {
        public void run() {
            if (audioPlayer != null) {
                adapter.notifyDataSetChanged();
                audioHandler.postDelayed(this, 1000);
            }
        }
    };

    private BroadcastReceiver receiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            String payload = intent.getStringExtra(PollingService.EXTRA_PAYLOAD);
            appendIncoming(payload);
        }
    };

    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_chat);

        NetworkHelper.init(this);
        cacheStore = new CacheStore(this);

        chatId = getIntent().getStringExtra("chatId");
        chatName = getIntent().getStringExtra("chatName");
        memberNames = getIntent().getStringExtra("memberNames");
        profilePicUrl = getIntent().getStringExtra("profilePicUrl");
        isGroup = getIntent().getBooleanExtra("isGroup", false);
        memberCount = getIntent().getIntExtra("memberCount", 0);

        txtTitle = (TextView) findViewById(R.id.txtChatTitle);
        txtSubtitle = (TextView) findViewById(R.id.txtChatSubtitle);
        txtEmptyMessages = (TextView) findViewById(R.id.txtEmptyMessages);
        txtAvatar = (TextView) findViewById(R.id.txtChatAvatar);
        imgAvatar = (ImageView) findViewById(R.id.imgChatAvatar);
        listMessages = (ListView) findViewById(R.id.listMessages);
        editMessage = (EditText) findViewById(R.id.editMessage);
        ImageButton btnBack = (ImageButton) findViewById(R.id.btnBackChat);
        ImageButton btnSend = (ImageButton) findViewById(R.id.btnSend);

        txtTitle.setText(titleText());
        txtSubtitle.setVisibility(View.GONE);
        txtAvatar.setText(initials(titleText()));
        bindHeaderAvatar();

        listMessages.setCacheColorHint(0xFF0B141A);
        listMessages.setScrollingCacheEnabled(false);
        adapter = new MessageAdapter(this, messages, isGroup, this);
        listMessages.setAdapter(adapter);
        listMessages.setEmptyView(txtEmptyMessages);
        listMessages.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                MessageItem item = messages.get(position);
                if (item.isDateSeparator) return;
                if (item.isMedia && item.mediaUrl != null && item.mediaUrl.length() > 0) {
                    handleMediaTap(item);
                }
            }
        });

        btnSend.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                sendMessage();
            }
        });

        btnBack.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                finish();
            }
        });

        registerReceiver(receiver, new IntentFilter(PollingService.ACTION_NEW_MESSAGES));
        startService(new Intent(this, PollingService.class));
        loadCachedMessages();
        loadMessages();
        markRead();
    }

    protected void onDestroy() {
        releaseAudio();
        unregisterReceiver(receiver);
        if (cacheStore != null) cacheStore.close();
        super.onDestroy();
    }

    private void loadMessages() {
        txtTitle.setText("Caricamento...");
        new AsyncTask<Void, Void, String>() {
            protected String doInBackground(Void... values) {
                try {
                    loadError = null;
                    String encoded = URLEncoder.encode(chatId, "UTF-8");
                    return NetworkHelper.get("/messages/" + encoded);
                } catch (Exception e) {
                    loadError = e;
                    return null;
                }
            }

            protected void onPostExecute(String result) {
                txtTitle.setText(titleText());
                txtSubtitle.setVisibility(View.GONE);
                if (result == null) {
                    txtEmptyMessages.setText(messages.size() == 0 ? NetworkHelper.describe(loadError) : "Nessun messaggio");
                    return;
                }
                messages.clear();
                appendMessages(result, false);
                cacheStore.saveMessages(chatId, messages);
                markRead();
            }
        }.execute();
    }

    private void markRead() {
        new AsyncTask<Void, Void, Boolean>() {
            protected Boolean doInBackground(Void... values) {
                try {
                    JSONObject payload = new JSONObject();
                    payload.put("chatId", chatId);
                    NetworkHelper.post("/read", payload);
                    cacheStore.markChatRead(chatId);
                    return Boolean.TRUE;
                } catch (Exception e) {
                    return Boolean.FALSE;
                }
            }
        }.execute();
    }

    private void sendMessage() {
        final String body = editMessage.getText().toString();
        if (body.trim().length() == 0) return;

        editMessage.setText("");
        new AsyncTask<Void, Void, Boolean>() {
            protected Boolean doInBackground(Void... values) {
                try {
                    sendError = null;
                    JSONObject payload = new JSONObject();
                    payload.put("to", chatId);
                    payload.put("body", body);
                    NetworkHelper.post("/send", payload);
                    return Boolean.TRUE;
                } catch (Exception e) {
                    sendError = e;
                    return Boolean.FALSE;
                }
            }

            protected void onPostExecute(Boolean ok) {
                if (ok.booleanValue()) {
                    MessageItem item = new MessageItem();
                    item.chatId = chatId;
                    item.body = body;
                    item.fromMe = true;
                    item.timestamp = System.currentTimeMillis() / 1000;
                    item.mediaUrl = "";
                    addMessageWithDate(item);
                    cacheStore.saveMessage(item);
                    cacheStore.updateChatFromMessage(item);
                    adapter.notifyDataSetChanged();
                    scrollToBottom();
                } else {
                    editMessage.setText(body);
                    Toast.makeText(ChatActivity.this, "Invio fallito: " + NetworkHelper.describe(sendError), Toast.LENGTH_LONG).show();
                }
            }
        }.execute();
    }

    private void appendIncoming(String payload) {
        appendMessages(payload, true);
    }

    private void appendMessages(String payload, boolean onlyCurrentChat) {
        try {
            JSONArray arr = new JSONArray(payload);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.getJSONObject(i);
                String incomingChatId = obj.optString("chatId", obj.optString("from"));
                if (onlyCurrentChat && !chatId.equals(incomingChatId)) continue;

                MessageItem item = new MessageItem();
                item.id = obj.optString("id");
                item.chatId = incomingChatId;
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
                int existingIndex = findExistingMessageIndex(item);
                if (existingIndex >= 0) {
                    mergeMessage(messages.get(existingIndex), item);
                    if (onlyCurrentChat) {
                        cacheStore.saveMessage(messages.get(existingIndex));
                        cacheStore.updateChatFromMessage(messages.get(existingIndex));
                    }
                    continue;
                }
                addMessageWithDate(item);
                if (onlyCurrentChat) {
                    cacheStore.saveMessage(item);
                    cacheStore.updateChatFromMessage(item);
                }
            }
            adapter.notifyDataSetChanged();
            scrollToBottom();
            if (onlyCurrentChat) markRead();
        } catch (Exception ignored) {
        }
    }

    private void loadCachedMessages() {
        ArrayList<MessageItem> cached = cacheStore.loadMessages(chatId);
        if (cached.size() == 0) return;
        messages.clear();
        for (int i = 0; i < cached.size(); i++) addMessageWithDate(cached.get(i));
        adapter.notifyDataSetChanged();
        scrollToBottom();
    }

    private void addMessageWithDate(MessageItem item) {
        String day = TimeFormat.day(item.timestamp);
        if (day.length() > 0 && shouldInsertDay(day)) {
            MessageItem separator = new MessageItem();
            separator.isDateSeparator = true;
            separator.body = day;
            separator.timestamp = item.timestamp;
            messages.add(separator);
        }
        messages.add(item);
    }

    private boolean shouldInsertDay(String day) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            MessageItem previous = messages.get(i);
            if (previous.isDateSeparator) {
                return !day.equals(previous.body);
            }
            if (previous.timestamp > 0) {
                return !day.equals(TimeFormat.day(previous.timestamp));
            }
        }
        return true;
    }

    private void scrollToBottom() {
        if (messages.size() > 0) {
            listMessages.setSelection(messages.size() - 1);
        }
    }

    private int findExistingMessageIndex(MessageItem incoming) {
        if (incoming == null) return -1;
        for (int i = 0; i < messages.size(); i++) {
            MessageItem item = messages.get(i);
            if (item == null || item.isDateSeparator) continue;
            if (incoming.id != null && incoming.id.length() > 0 && incoming.id.equals(item.id)) return i;
            if (sameFallbackIdentity(item, incoming)) return i;
        }
        return -1;
    }

    private boolean sameFallbackIdentity(MessageItem a, MessageItem b) {
        if (a == null || b == null) return false;
        if (a.fromMe != b.fromMe) return false;
        if (!equals(a.chatId, b.chatId) || !equals(a.body, b.body) || !equals(a.mediaUrl, b.mediaUrl)) return false;
        if (a.timestamp == 0 || b.timestamp == 0) return true;
        return Math.abs(a.timestamp - b.timestamp) <= 15;
    }

    private void mergeMessage(MessageItem target, MessageItem source) {
        if (target == null || source == null) return;
        if (source.id != null && source.id.length() > 0) target.id = source.id;
        if (source.senderId != null && source.senderId.length() > 0) target.senderId = source.senderId;
        if (source.senderName != null && source.senderName.length() > 0) target.senderName = source.senderName;
        if (source.from != null && source.from.length() > 0) target.from = source.from;
        if (source.timestamp > 0) target.timestamp = source.timestamp;
        if (source.mediaType != null && source.mediaType.length() > 0) target.mediaType = source.mediaType;
        if (source.mediaUrl != null && source.mediaUrl.length() > 0) target.mediaUrl = source.mediaUrl;
        if (source.mediaName != null && source.mediaName.length() > 0) target.mediaName = source.mediaName;
        if (source.mediaMime != null && source.mediaMime.length() > 0) target.mediaMime = source.mediaMime;
        if (source.localPath != null && source.localPath.length() > 0) target.localPath = source.localPath;
        target.isMedia = target.isMedia || source.isMedia;
        if (source.mediaSize > 0) target.mediaSize = source.mediaSize;
        if (source.downloadedAt > 0) target.downloadedAt = source.downloadedAt;
        if (source.mediaDuration > 0) target.mediaDuration = source.mediaDuration;
    }

    private boolean equals(String a, String b) {
        if (a == null) return b == null || b.length() == 0;
        if (b == null) return a.length() == 0;
        return a.equals(b);
    }

    private String titleText() {
        String title = chatName == null || chatName.length() == 0 ? chatId : chatName;
        if (isGroup && memberCount > 0) {
            title += " (" + memberCount + ")";
        }
        return title;
    }

    private String subtitleText() {
        if (isGroup && memberNames != null && memberNames.length() > 0) return memberNames;
        return "";
    }

    private String initials(String value) {
        if (value == null || value.length() == 0) return "?";
        String clean = value.trim();
        if (clean.length() == 0) return "?";
        return clean.substring(0, 1).toUpperCase(java.util.Locale.US);
    }

    private void bindHeaderAvatar() {
        if (profilePicUrl == null || profilePicUrl.length() == 0) {
            imgAvatar.setTag("");
            imgAvatar.setVisibility(View.GONE);
            txtAvatar.setVisibility(View.VISIBLE);
            return;
        }

        final String url = profilePicUrl;
        imgAvatar.setTag(url);
        Bitmap cached = ImageCache.get(url);
        if (cached != null) {
            txtAvatar.setVisibility(View.GONE);
            imgAvatar.setVisibility(View.VISIBLE);
            imgAvatar.setImageBitmap(cached);
            return;
        }

        imgAvatar.setVisibility(View.GONE);
        txtAvatar.setVisibility(View.VISIBLE);
        new AsyncTask<Void, Void, Bitmap>() {
            protected Bitmap doInBackground(Void... values) {
                try {
                    return MediaHelper.loadAvatar(url);
                } catch (Exception e) {
                    return null;
                }
            }

            protected void onPostExecute(Bitmap bitmap) {
                if (bitmap != null && url.equals(imgAvatar.getTag())) {
                    txtAvatar.setVisibility(View.GONE);
                    imgAvatar.setVisibility(View.VISIBLE);
                    imgAvatar.setImageBitmap(bitmap);
                }
            }
        }.execute();
    }

    private void handleMediaTap(MessageItem item) {
        String type = MediaHelper.mediaType(item);
        if ("audio".equals(type)) {
            playAudio(item);
            return;
        }
        if ("image".equals(type) || "sticker".equals(type)) {
            openImageViewer(item);
            return;
        }
        openRemoteMedia(item);
    }

    public void onAudioToggle(MessageItem item) {
        playAudio(item);
    }

    public void onAudioSeek(MessageItem item, int progress) {
        if (audioPlayer == null || !audioPrepared || !MediaHelper.playableUrl(item).equals(playingAudioUrl)) return;
        try {
            audioPlayer.seekTo(progress * 1000);
            adapter.notifyDataSetChanged();
        } catch (Exception ignored) {
        }
    }

    public boolean isAudioPlaying(MessageItem item) {
        try {
            return audioPlayer != null && audioPrepared && MediaHelper.playableUrl(item).equals(playingAudioUrl) && audioPlayer.isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    public int audioProgress(MessageItem item) {
        if (audioPlayer == null || !audioPrepared || !MediaHelper.playableUrl(item).equals(playingAudioUrl)) return 0;
        try {
            return audioPlayer.getCurrentPosition() / 1000;
        } catch (Exception e) {
            return 0;
        }
    }

    public int audioDurationSeconds(MessageItem item) {
        if (audioPlayer == null || !audioPrepared || !MediaHelper.playableUrl(item).equals(playingAudioUrl)) return 0;
        try {
            return audioPlayer.getDuration() / 1000;
        } catch (Exception e) {
            return 0;
        }
    }

    private void playAudio(MessageItem item) {
        final String url = MediaHelper.playableUrl(item);
        if (url.length() == 0) return;

        if (audioPlayer != null && url.equals(playingAudioUrl)) {
            if (!audioPrepared) {
                Toast.makeText(this, "Audio in caricamento...", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                if (audioPlayer.isPlaying()) {
                    audioPlayer.pause();
                } else {
                    audioPlayer.start();
                    startAudioTicker();
                }
                adapter.notifyDataSetChanged();
            } catch (Exception e) {
                releaseAudio();
            }
            return;
        }

        releaseAudio();
        Toast.makeText(this, "Carico audio...", Toast.LENGTH_SHORT).show();
        try {
            audioPlayer = new MediaPlayer();
            playingAudioUrl = url;
            audioPrepared = false;
            audioPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
            audioPlayer.setDataSource(url);
            audioPlayer.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                public void onPrepared(MediaPlayer mp) {
                    audioPrepared = true;
                    mp.start();
                    startAudioTicker();
                    adapter.notifyDataSetChanged();
                    Toast.makeText(ChatActivity.this, "Audio in riproduzione", Toast.LENGTH_SHORT).show();
                }
            });
            audioPlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                public void onCompletion(MediaPlayer mp) {
                    releaseAudio();
                }
            });
            audioPlayer.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    releaseAudio();
                    Toast.makeText(ChatActivity.this, "Audio non riproducibile", Toast.LENGTH_LONG).show();
                    return true;
                }
            });
            audioPlayer.prepareAsync();
        } catch (Exception e) {
            releaseAudio();
            Toast.makeText(this, "Audio non avviato", Toast.LENGTH_LONG).show();
        }
    }

    private void openImageViewer(MessageItem item) {
        String url = MediaHelper.playableUrl(item);
        if (url.length() == 0) return;
        Intent intent = new Intent(this, MediaViewerActivity.class);
        intent.putExtra("url", url);
        startActivity(intent);
    }

    private void startAudioTicker() {
        audioHandler.removeCallbacks(audioTicker);
        audioHandler.post(audioTicker);
    }

    private void releaseAudio() {
        audioHandler.removeCallbacks(audioTicker);
        try {
            if (audioPlayer != null) {
                try {
                    audioPlayer.stop();
                } catch (Exception ignored) {
                }
                audioPlayer.release();
            }
        } catch (Exception ignored) {
        }
        audioPlayer = null;
        playingAudioUrl = null;
        audioPrepared = false;
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void openRemoteMedia(MessageItem item) {
        String url = MediaHelper.playableUrl(item);
        if (url.length() == 0) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse(url), remoteMime(item));
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Nessuna app per aprire il media", Toast.LENGTH_LONG).show();
        }
    }

    private String remoteMime(MessageItem item) {
        String type = MediaHelper.mediaType(item);
        if ("sticker".equals(type)) return "image/png";
        if ("audio".equals(type)) return "audio/mpeg";
        if ("video".equals(type)) return item.mediaMime == null || item.mediaMime.length() == 0 ? "video/*" : item.mediaMime;
        if ("image".equals(type)) return item.mediaMime == null || item.mediaMime.length() == 0 ? "image/*" : item.mediaMime;
        return item.mediaMime == null || item.mediaMime.length() == 0 ? "*/*" : item.mediaMime;
    }

    private void downloadMedia(final MessageItem item) {
        if (MediaHelper.localExists(item.localPath)) {
            openMedia(item);
            return;
        }
        Toast.makeText(this, "Scarico media...", Toast.LENGTH_SHORT).show();
        new AsyncTask<Void, Void, java.io.File>() {
            protected java.io.File doInBackground(Void... values) {
                try {
                    return MediaHelper.downloadToSd(item);
                } catch (Exception e) {
                    return null;
                }
            }

            protected void onPostExecute(java.io.File file) {
                if (file == null) {
                    Toast.makeText(ChatActivity.this, "Download non riuscito", Toast.LENGTH_SHORT).show();
                    return;
                }
                item.localPath = file.getAbsolutePath();
                item.mediaSize = file.length();
                item.downloadedAt = System.currentTimeMillis() / 1000;
                cacheStore.updateMediaLocal(item.id, item.localPath, item.mediaSize);
                cacheStore.saveMessage(item);
                adapter.notifyDataSetChanged();
                Toast.makeText(ChatActivity.this, "Salvato: " + file.getName(), Toast.LENGTH_LONG).show();
                Intent scan = new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE);
                scan.setData(Uri.fromFile(file));
                sendBroadcast(scan);
            }
        }.execute();
    }

    private void openMedia(MessageItem item) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(Uri.parse("file://" + item.localPath), item.mediaMime == null || item.mediaMime.length() == 0 ? "*/*" : item.mediaMime);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Media gia salvato: " + item.localPath, Toast.LENGTH_LONG).show();
        }
    }
}
