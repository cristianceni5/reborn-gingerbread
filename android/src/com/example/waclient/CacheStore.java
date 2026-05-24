package com.example.waclient;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;

public class CacheStore extends SQLiteOpenHelper {
    private static final String DB_NAME = "wa_reborn_cache.db";
    private static final int DB_VERSION = 3;
    private static final int MAX_MESSAGES_PER_CHAT = 160;

    public CacheStore(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE chats (" +
                "id TEXT PRIMARY KEY," +
                "name TEXT," +
                "last_message TEXT," +
                "last_sender TEXT," +
                "member_names TEXT," +
                "profile_pic_url TEXT," +
                "timestamp INTEGER," +
                "unread INTEGER," +
                "is_group INTEGER," +
                "member_count INTEGER," +
                "is_muted INTEGER," +
                "is_pinned INTEGER)");

        db.execSQL("CREATE TABLE messages (" +
                "id TEXT PRIMARY KEY," +
                "chat_id TEXT," +
                "body TEXT," +
                "sender_id TEXT," +
                "sender_name TEXT," +
                "from_me INTEGER," +
                "timestamp INTEGER," +
                "is_media INTEGER," +
                "media_type TEXT," +
                "media_url TEXT," +
                "media_name TEXT," +
                "media_mime TEXT," +
                "local_path TEXT," +
                "media_size INTEGER," +
                "downloaded_at INTEGER," +
                "media_duration INTEGER)");
        db.execSQL("CREATE INDEX idx_messages_chat_time ON messages(chat_id, timestamp)");
    }

    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            addColumn(db, "messages", "local_path", "TEXT");
            addColumn(db, "messages", "media_size", "INTEGER");
            addColumn(db, "messages", "downloaded_at", "INTEGER");
        }
        if (oldVersion < 3) {
            addColumn(db, "messages", "media_duration", "INTEGER");
        }
    }

    public ArrayList<ChatItem> loadChats() {
        ArrayList<ChatItem> result = new ArrayList<ChatItem>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("chats", null, null, null, null, null, "timestamp DESC");
        try {
            while (c.moveToNext()) result.add(chatFromCursor(c));
        } finally {
            c.close();
        }
        return result;
    }

    public void saveChats(ArrayList<ChatItem> chats) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < chats.size(); i++) {
                db.insertWithOnConflict("chats", null, valuesForChat(chats.get(i)), SQLiteDatabase.CONFLICT_REPLACE);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void markChatRead(String chatId) {
        if (chatId == null || chatId.length() == 0) return;
        ContentValues values = new ContentValues();
        values.put("unread", 0);
        getWritableDatabase().update("chats", values, "id=?", new String[]{chatId});
    }

    public ArrayList<MessageItem> loadMessages(String chatId) {
        ArrayList<MessageItem> result = new ArrayList<MessageItem>();
        SQLiteDatabase db = getReadableDatabase();
        Cursor c = db.query("messages", null, "chat_id=?", new String[]{chatId}, null, null, "timestamp ASC");
        try {
            while (c.moveToNext()) result.add(messageFromCursor(c));
        } finally {
            c.close();
        }
        return result;
    }

    public void saveMessages(String chatId, ArrayList<MessageItem> messages) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            for (int i = 0; i < messages.size(); i++) {
                MessageItem item = messages.get(i);
                if (item == null || item.isDateSeparator || item.id == null || item.id.length() == 0) continue;
                preserveLocalMedia(db, item);
                db.insertWithOnConflict("messages", null, valuesForMessage(item), SQLiteDatabase.CONFLICT_REPLACE);
            }
            trimMessages(db, chatId);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public void saveIncomingBatch(java.util.ArrayList<MessageItem> items) {
        if (items == null || items.isEmpty()) return;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            java.util.HashSet<String> chatIds = new java.util.HashSet<String>();
            for (int i = 0; i < items.size(); i++) {
                MessageItem item = items.get(i);
                if (item == null || item.id == null || item.id.length() == 0) continue;
                preserveLocalMedia(db, item);
                db.insertWithOnConflict("messages", null, valuesForMessage(item), SQLiteDatabase.CONFLICT_REPLACE);
                chatIds.add(item.chatId);
                updateChatFromMessageInTx(db, item);
            }
            for (String chatId : chatIds) trimMessages(db, chatId);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private void updateChatFromMessageInTx(SQLiteDatabase db, MessageItem item) {
        if (item == null || item.chatId == null || item.chatId.length() == 0) return;
        Cursor c = db.query("chats", null, "id=?", new String[]{item.chatId}, null, null, null);
        ChatItem chat = null;
        try {
            if (c.moveToFirst()) chat = chatFromCursor(c);
        } finally {
            c.close();
        }
        if (chat == null) {
            chat = new ChatItem();
            chat.id = item.chatId;
            chat.name = item.chatId;
        }
        chat.lastMessage = item.body;
        if (chat.lastMessage == null || chat.lastMessage.length() == 0) {
            chat.lastMessage = item.isMedia ? "[" + item.mediaType + "]" : "";
        }
        chat.lastSender = item.senderName;
        chat.timestamp = item.timestamp;
        if (!item.fromMe) chat.unread = chat.unread + 1;
        db.insertWithOnConflict("chats", null, valuesForChat(chat), SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void saveMessage(MessageItem item) {
        if (item == null || item.isDateSeparator || item.id == null || item.id.length() == 0) return;
        SQLiteDatabase db = getWritableDatabase();
        preserveLocalMedia(db, item);
        db.insertWithOnConflict("messages", null, valuesForMessage(item), SQLiteDatabase.CONFLICT_REPLACE);
        trimMessages(db, item.chatId);
    }

    public void updateMediaLocal(String messageId, String localPath, long size) {
        if (messageId == null || messageId.length() == 0) return;
        ContentValues values = new ContentValues();
        values.put("local_path", localPath);
        values.put("media_size", size);
        values.put("downloaded_at", System.currentTimeMillis() / 1000);
        getWritableDatabase().update("messages", values, "id=?", new String[]{messageId});
    }

    public void updateChatFromMessage(MessageItem item) {
        if (item == null || item.chatId == null || item.chatId.length() == 0) return;
        SQLiteDatabase db = getWritableDatabase();
        Cursor c = db.query("chats", null, "id=?", new String[]{item.chatId}, null, null, null);
        ChatItem chat = null;
        try {
            if (c.moveToFirst()) chat = chatFromCursor(c);
        } finally {
            c.close();
        }
        if (chat == null) {
            chat = new ChatItem();
            chat.id = item.chatId;
            chat.name = item.chatId;
        }
        chat.lastMessage = item.body;
        if (chat.lastMessage == null || chat.lastMessage.length() == 0) {
            chat.lastMessage = item.isMedia ? "[" + item.mediaType + "]" : "";
        }
        chat.lastSender = item.senderName;
        chat.timestamp = item.timestamp;
        if (!item.fromMe) chat.unread = chat.unread + 1;
        db.insertWithOnConflict("chats", null, valuesForChat(chat), SQLiteDatabase.CONFLICT_REPLACE);
    }

    private void trimMessages(SQLiteDatabase db, String chatId) {
        if (chatId == null || chatId.length() == 0) return;
        db.execSQL("DELETE FROM messages WHERE chat_id=? AND id NOT IN (" +
                "SELECT id FROM messages WHERE chat_id=? ORDER BY timestamp DESC LIMIT " + MAX_MESSAGES_PER_CHAT + ")",
                new Object[]{chatId, chatId});
    }

    private void preserveLocalMedia(SQLiteDatabase db, MessageItem item) {
        if (item.localPath != null && item.localPath.length() > 0) return;
        Cursor c = db.query("messages", new String[]{"local_path", "media_size", "downloaded_at"}, "id=?", new String[]{item.id}, null, null, null);
        try {
            if (c.moveToFirst()) {
                item.localPath = getString(c, "local_path");
                item.mediaSize = getLong(c, "media_size");
                item.downloadedAt = getLong(c, "downloaded_at");
            }
        } finally {
            c.close();
        }
    }

    private ContentValues valuesForChat(ChatItem item) {
        ContentValues values = new ContentValues();
        values.put("id", item.id);
        values.put("name", item.name);
        values.put("last_message", item.lastMessage);
        values.put("last_sender", item.lastSender);
        values.put("member_names", item.memberNames);
        values.put("profile_pic_url", item.profilePicUrl);
        values.put("timestamp", item.timestamp);
        values.put("unread", item.unread);
        values.put("is_group", item.isGroup ? 1 : 0);
        values.put("member_count", item.memberCount);
        values.put("is_muted", item.isMuted ? 1 : 0);
        values.put("is_pinned", item.isPinned ? 1 : 0);
        return values;
    }

    private ChatItem chatFromCursor(Cursor c) {
        ChatItem item = new ChatItem();
        item.id = getString(c, "id");
        item.name = getString(c, "name");
        item.lastMessage = getString(c, "last_message");
        item.lastSender = getString(c, "last_sender");
        item.memberNames = getString(c, "member_names");
        item.profilePicUrl = getString(c, "profile_pic_url");
        item.timestamp = getLong(c, "timestamp");
        item.unread = getInt(c, "unread");
        item.isGroup = getInt(c, "is_group") == 1;
        item.memberCount = getInt(c, "member_count");
        item.isMuted = getInt(c, "is_muted") == 1;
        item.isPinned = getInt(c, "is_pinned") == 1;
        return item;
    }

    private ContentValues valuesForMessage(MessageItem item) {
        ContentValues values = new ContentValues();
        values.put("id", item.id);
        values.put("chat_id", item.chatId);
        values.put("body", item.body);
        values.put("sender_id", item.senderId);
        values.put("sender_name", item.senderName);
        values.put("from_me", item.fromMe ? 1 : 0);
        values.put("timestamp", item.timestamp);
        values.put("is_media", item.isMedia ? 1 : 0);
        values.put("media_type", item.mediaType);
        values.put("media_url", item.mediaUrl);
        values.put("media_name", item.mediaName);
        values.put("media_mime", item.mediaMime);
        values.put("local_path", item.localPath);
        values.put("media_size", item.mediaSize);
        values.put("downloaded_at", item.downloadedAt);
        values.put("media_duration", item.mediaDuration);
        return values;
    }

    private MessageItem messageFromCursor(Cursor c) {
        MessageItem item = new MessageItem();
        item.id = getString(c, "id");
        item.chatId = getString(c, "chat_id");
        item.body = getString(c, "body");
        item.from = getString(c, "sender_id");
        item.senderId = item.from;
        item.senderName = getString(c, "sender_name");
        item.fromMe = getInt(c, "from_me") == 1;
        item.timestamp = getLong(c, "timestamp");
        item.isMedia = getInt(c, "is_media") == 1;
        item.mediaType = getString(c, "media_type");
        item.mediaUrl = getString(c, "media_url");
        item.mediaName = getString(c, "media_name");
        item.mediaMime = getString(c, "media_mime");
        item.localPath = getString(c, "local_path");
        item.mediaSize = getLong(c, "media_size");
        item.downloadedAt = getLong(c, "downloaded_at");
        item.mediaDuration = getInt(c, "media_duration");
        return item;
    }

    private void addColumn(SQLiteDatabase db, String table, String column, String type) {
        try {
            db.execSQL("ALTER TABLE " + table + " ADD COLUMN " + column + " " + type);
        } catch (Exception ignored) {
        }
    }

    private String getString(Cursor c, String column) {
        int index = c.getColumnIndex(column);
        return index >= 0 && !c.isNull(index) ? c.getString(index) : "";
    }

    private long getLong(Cursor c, String column) {
        int index = c.getColumnIndex(column);
        return index >= 0 && !c.isNull(index) ? c.getLong(index) : 0;
    }

    private int getInt(Cursor c, String column) {
        int index = c.getColumnIndex(column);
        return index >= 0 && !c.isNull(index) ? c.getInt(index) : 0;
    }
}
