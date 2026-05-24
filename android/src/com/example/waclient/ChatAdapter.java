package com.example.waclient;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.AsyncTask;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.List;

public class ChatAdapter extends ArrayAdapter<ChatItem> {
    private LayoutInflater inflater;

    static class Holder {
        TextView avatar;
        ImageView avatarImage;
        TextView name;
        TextView last;
        TextView meta;
        TextView unread;
        TextView muted;
    }

    public ChatAdapter(Context context, List<ChatItem> chats) {
        super(context, 0, chats);
        inflater = LayoutInflater.from(context);
    }

    public View getView(int position, View convertView, ViewGroup parent) {
        try {
            Holder holder;
            View row = convertView;
            if (row == null || !(row.getTag() instanceof Holder)) {
                row = inflater.inflate(R.layout.item_chat, parent, false);
                holder = new Holder();
                holder.avatar = (TextView) row.findViewById(R.id.txtChatAvatar);
                holder.avatarImage = (ImageView) row.findViewById(R.id.imgChatAvatar);
                holder.name = (TextView) row.findViewById(R.id.txtChatName);
                holder.last = (TextView) row.findViewById(R.id.txtChatLast);
                holder.meta = (TextView) row.findViewById(R.id.txtChatMeta);
                holder.unread = (TextView) row.findViewById(R.id.txtUnread);
                holder.muted = (TextView) row.findViewById(R.id.txtMuted);
                row.setTag(holder);
            } else {
                holder = (Holder) row.getTag();
            }

            ChatItem item = getItem(position);
            boolean hasUnread = item.unread > 0;
            boolean isPinned = item.isPinned;

            // sfondo riga
            if (isPinned) {
                row.setBackgroundColor(Color.rgb(15, 25, 31));
            } else if (hasUnread) {
                row.setBackgroundColor(Color.rgb(17, 27, 33));
            } else {
                row.setBackgroundColor(Color.rgb(17, 27, 33));
            }

            // avatar
            String name = safeName(item);
            holder.avatar.setText(initials(name));
            bindAvatar(holder.avatarImage, holder.avatar, item);

            // nome: bold se non letti
            holder.name.setText(name);
            holder.name.setTypeface(Typeface.DEFAULT, hasUnread ? Typeface.BOLD : Typeface.NORMAL);
            holder.name.setTextColor(Color.rgb(233, 237, 239));

            // ultimo messaggio
            String last = item.lastMessage == null ? "" : item.lastMessage;
            if (item.isGroup && item.lastSender != null && item.lastSender.length() > 0 && last.length() > 0) {
                last = shortName(item.lastSender) + ": " + last;
            }
            if (last.length() == 0 && item.isGroup) {
                if (item.memberNames != null && item.memberNames.length() > 0) {
                    last = item.memberNames;
                } else if (item.memberCount > 0) {
                    last = item.memberCount + " partecipanti";
                }
            }
            holder.last.setText(last);
            holder.last.setTextColor(hasUnread ? Color.rgb(233, 237, 239) : Color.rgb(134, 150, 160));
            holder.last.setTypeface(Typeface.DEFAULT, hasUnread ? Typeface.BOLD : Typeface.NORMAL);

            // orario: verde se non letti
            holder.meta.setText(TimeFormat.chat(item.timestamp));
            holder.meta.setTextColor(hasUnread ? Color.rgb(37, 211, 102) : Color.rgb(134, 150, 160));

            // badge non letti
            if (hasUnread) {
                holder.unread.setVisibility(View.VISIBLE);
                holder.unread.setText(item.unread > 99 ? "99+" : String.valueOf(item.unread));
                // badge grigio se mutato, verde altrimenti
                holder.unread.setBackgroundResource(item.isMuted ? R.drawable.unread_badge_muted : R.drawable.unread_badge);
            } else {
                holder.unread.setVisibility(View.GONE);
            }

            // Indicatore compatto per chat silenziate, compatibile con Gingerbread.
            if (item.isMuted) {
                holder.muted.setVisibility(View.VISIBLE);
                holder.muted.setText("*");
            } else {
                holder.muted.setVisibility(View.GONE);
            }

            return row;
        } catch (Throwable t) {
            TextView fallback = new TextView(getContext());
            ChatItem item = getItem(position);
            fallback.setText(safeName(item));
            fallback.setTextColor(Color.rgb(233, 237, 239));
            fallback.setTextSize(16);
            fallback.setPadding(10, 12, 10, 12);
            fallback.setBackgroundColor(Color.rgb(17, 27, 33));
            return fallback;
        }
    }

    private String safeName(ChatItem item) {
        if (item == null) return "Chat";
        if (item.name != null && item.name.length() > 0) return item.name;
        if (item.id != null && item.id.length() > 0) return item.id;
        return "Chat";
    }

    private String initials(String value) {
        if (value == null || value.length() == 0) return "?";
        String clean = value.trim();
        if (clean.length() == 0) return "?";
        return clean.substring(0, 1).toUpperCase(java.util.Locale.US);
    }

    private String shortName(String value) {
        if (value == null) return "";
        int at = value.indexOf('@');
        if (at > 0) return value.substring(0, at);
        int space = value.indexOf(' ');
        return space > 0 ? value.substring(0, space) : value;
    }

    private void bindAvatar(final ImageView image, final TextView fallback, ChatItem item) {
        final String url = item == null ? "" : item.profilePicUrl;
        if (url == null || url.length() == 0) {
            image.setTag("");
            image.setVisibility(View.GONE);
            image.setImageBitmap(null);
            fallback.setVisibility(View.VISIBLE);
            return;
        }

        image.setTag(url);
        Bitmap cached = ImageCache.get(url);
        if (cached != null) {
            fallback.setVisibility(View.GONE);
            image.setVisibility(View.VISIBLE);
            image.setImageBitmap(cached);
            return;
        }

        image.setVisibility(View.GONE);
        image.setImageBitmap(null);
        fallback.setVisibility(View.VISIBLE);
        if (!ImageCache.beginLoad(url)) return;

        new AsyncTask<Void, Void, Bitmap>() {
            protected Bitmap doInBackground(Void... values) {
                try {
                    return MediaHelper.loadAvatar(url);
                } catch (Exception e) {
                    return null;
                }
            }

            protected void onPostExecute(Bitmap bitmap) {
                ImageCache.endLoad(url);
                if (bitmap != null && url.equals(image.getTag())) {
                    fallback.setVisibility(View.GONE);
                    image.setVisibility(View.VISIBLE);
                    image.setImageBitmap(bitmap);
                }
            }

            protected void onCancelled() {
                ImageCache.endLoad(url);
            }
        }.execute();
    }
}
