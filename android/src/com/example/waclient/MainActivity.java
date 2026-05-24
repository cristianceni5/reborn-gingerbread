package com.example.waclient;

import android.app.Activity;
import android.content.Intent;
import android.os.AsyncTask;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

public class MainActivity extends Activity {
    private TextView txtStatus;
    private TextView txtEmptyChats;
    private EditText editSearch;
    private ListView listChats;
    private ArrayList<ChatItem> allChats = new ArrayList<ChatItem>();
    private ArrayList<ChatItem> chats = new ArrayList<ChatItem>();
    private ChatAdapter adapter;
    private CacheStore cacheStore;
    private Exception loadError;
    private boolean firstResume = true;
    private long lastChatsLoadMs = 0;
    private static final long MIN_REFRESH_MS = 30000;

    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        setContentView(R.layout.activity_main);

        NetworkHelper.init(this);
        cacheStore = new CacheStore(this);

        txtStatus = (TextView) findViewById(R.id.txtMainStatus);
        txtEmptyChats = (TextView) findViewById(R.id.txtEmptyChats);
        editSearch = (EditText) findViewById(R.id.editSearchChats);
        listChats = (ListView) findViewById(R.id.listChats);
        View btnRefresh = findViewById(R.id.btnRefreshChats);
        View btnSearch = findViewById(R.id.btnSearchChats);

        try {
            listChats.setCacheColorHint(0xFF111B21);
            listChats.setScrollingCacheEnabled(false);
        } catch (Throwable ignored) {
        }
        adapter = new ChatAdapter(this, chats);
        listChats.setAdapter(adapter);
        listChats.setEmptyView(txtEmptyChats);

        listChats.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                ChatItem item = chats.get(position);
                Intent intent = new Intent(MainActivity.this, ChatActivity.class);
                intent.putExtra("chatId", item.id);
                intent.putExtra("chatName", item.name);
                intent.putExtra("isGroup", item.isGroup);
                intent.putExtra("memberCount", item.memberCount);
                intent.putExtra("memberNames", item.memberNames);
                intent.putExtra("profilePicUrl", item.profilePicUrl);
                startActivity(intent);
            }
        });

        btnRefresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                loadChats();
            }
        });

        btnSearch.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                toggleSearch();
            }
        });

        editSearch.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterChats();
            }

            public void afterTextChanged(Editable s) {
            }
        });

        startService(new Intent(this, PollingService.class));
        loadCachedChats();
        loadChats();
    }

    protected void onResume() {
        super.onResume();
        if (firstResume) {
            firstResume = false;
        } else if (System.currentTimeMillis() - lastChatsLoadMs > MIN_REFRESH_MS) {
            loadChats();
        }
    }

    protected void onDestroy() {
        if (cacheStore != null) cacheStore.close();
        super.onDestroy();
    }

    private void loadChats() {
        lastChatsLoadMs = System.currentTimeMillis();
        if (chats.size() == 0) txtStatus.setText("Caricamento chat...");
        new AsyncTask<Void, Void, String>() {
            protected String doInBackground(Void... values) {
                try {
                    loadError = null;
                    return NetworkHelper.get("/chats");
                } catch (Exception e) {
                    loadError = e;
                    return null;
                }
            }

            protected void onPostExecute(String result) {
                if (result == null) {
                    txtStatus.setText(NetworkHelper.describe(loadError));
                    txtEmptyChats.setText(chats.size() == 0 ? NetworkHelper.describe(loadError) : "Nessuna chat");
                    return;
                }

                try {
                    JSONArray arr = new JSONArray(result);
                    allChats.clear();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject obj = arr.getJSONObject(i);
                        ChatItem item = new ChatItem();
                        item.id = obj.optString("id");
                        item.name = obj.optString("name", item.id);
                        item.lastMessage = obj.optString("lastMessage", "");
                        item.lastSender = obj.optString("lastSender", "");
                        item.timestamp = obj.optLong("timestamp", 0);
                        item.unread = obj.optInt("unread", 0);
                        item.isGroup = obj.optBoolean("isGroup", false);
                        item.memberCount = obj.optInt("memberCount", 0);
                        item.memberNames = obj.optString("memberNames", "");
                        item.profilePicUrl = absoluteUrl(obj.optString("profilePicUrl", ""));
                        item.isMuted = obj.optBoolean("isMuted", false);
                        item.isPinned = obj.optBoolean("isPinned", false);
                        allChats.add(item);
                    }
                    cacheStore.saveChats(allChats);
                    filterChats();
                    txtStatus.setText("WhatsApp");
                } catch (Exception e) {
                    txtStatus.setText("JSON chat non valido");
                    txtEmptyChats.setText("Chat non leggibili");
                }
            }
        }.execute();
    }

    private void loadCachedChats() {
        ArrayList<ChatItem> cached = cacheStore.loadChats();
        if (cached.size() == 0) return;
        allChats.clear();
        allChats.addAll(cached);
        filterChats();
        txtStatus.setText("WhatsApp");
    }

    private void toggleSearch() {
        if (editSearch.getVisibility() == View.VISIBLE) {
            editSearch.setText("");
            editSearch.setVisibility(View.GONE);
        } else {
            editSearch.setVisibility(View.VISIBLE);
            editSearch.requestFocus();
        }
    }

    private void filterChats() {
        String query = editSearch == null ? "" : editSearch.getText().toString().toLowerCase(java.util.Locale.US).trim();
        chats.clear();
        for (int i = 0; i < allChats.size(); i++) {
            ChatItem item = allChats.get(i);
            if (query.length() == 0 || matches(item, query)) chats.add(item);
        }
        txtEmptyChats.setText(query.length() > 0 ? "Nessun risultato" : "Nessuna chat");
        adapter.notifyDataSetChanged();
        txtStatus.setText(query.length() > 0 ? "Cerca" : "WhatsApp");
    }

    private boolean matches(ChatItem item, String query) {
        if (item == null) return false;
        return contains(item.name, query)
                || contains(item.lastMessage, query)
                || contains(item.lastSender, query)
                || contains(item.memberNames, query)
                || contains(item.id, query);
    }

    private boolean contains(String value, String query) {
        return value != null && value.toLowerCase(java.util.Locale.US).indexOf(query) >= 0;
    }

    private String absoluteUrl(String value) {
        if (value == null || value.length() == 0) return "";
        if (value.indexOf("http") == 0) return value;
        return NetworkHelper.url(value);
    }
}
