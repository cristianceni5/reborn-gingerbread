package com.example.waclient;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class TimeFormat {
    private static final SimpleDateFormat CHAT = new SimpleDateFormat("dd/MM HH:mm", Locale.ITALY);
    private static final SimpleDateFormat MESSAGE = new SimpleDateFormat("dd/MM/yy HH:mm", Locale.ITALY);
    private static final SimpleDateFormat DAY = new SimpleDateFormat("dd/MM/yyyy", Locale.ITALY);

    public static String chat(long timestamp) {
        if (timestamp <= 0) return "";
        try {
            return CHAT.format(new Date(timestamp * 1000L));
        } catch (Throwable t) {
            return "";
        }
    }

    public static String message(long timestamp) {
        if (timestamp <= 0) return "";
        try {
            return MESSAGE.format(new Date(timestamp * 1000L));
        } catch (Throwable t) {
            return "";
        }
    }

    public static String day(long timestamp) {
        if (timestamp <= 0) return "";
        try {
            return DAY.format(new Date(timestamp * 1000L));
        } catch (Throwable t) {
            return "";
        }
    }
}
