package com.example.waclient;

public class ChatItem {
    public String id;
    public String name;
    public String lastMessage;
    public String lastSender;
    public String memberNames;
    public String profilePicUrl;
    public long timestamp;
    public int unread;
    public boolean isGroup;
    public int memberCount;
    public boolean isMuted;
    public boolean isPinned;

    public String toString() {
        String label = name == null || name.length() == 0 ? id : name;
        if (unread > 0) label += " (" + unread + ")";
        return label + "\n" + (lastMessage == null ? "" : lastMessage);
    }
}
