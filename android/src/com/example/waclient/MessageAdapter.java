package com.example.waclient;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.AsyncTask;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.List;

public class MessageAdapter extends ArrayAdapter<MessageItem> {

    private static final int TYPE_SEPARATOR = 0;
    private static final int TYPE_MESSAGE   = 1;

    private LayoutInflater inflater;
    private boolean showSenderNames;
    private int bubbleMaxWidth;
    private MediaActions mediaActions;

    public interface MediaActions {
        void onAudioToggle(MessageItem item);
        void onAudioSeek(MessageItem item, int progress);
        boolean isAudioPlaying(MessageItem item);
        int audioProgress(MessageItem item);
        int audioDurationSeconds(MessageItem item);
    }

    static class Holder {
        LinearLayout bubble;
        TextView sender;
        TextView message;
        ImageView preview;
        TextView mediaCard;
        LinearLayout audioPlayer;
        ImageButton audioButton;
        SeekBar audioSeek;
        TextView audioTime;
    }

    public MessageAdapter(Context context, List<MessageItem> messages, boolean showSenderNames) {
        this(context, messages, showSenderNames, null);
    }

    public MessageAdapter(Context context, List<MessageItem> messages, boolean showSenderNames, MediaActions mediaActions) {
        super(context, 0, messages);
        inflater = LayoutInflater.from(context);
        this.showSenderNames = showSenderNames;
        this.mediaActions = mediaActions;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        bubbleMaxWidth = (int) (dm.widthPixels * 0.72f);
    }

    @Override
    public int getViewTypeCount() {
        return 2;
    }

    @Override
    public int getItemViewType(int position) {
        MessageItem item = getItem(position);
        return (item != null && item.isDateSeparator) ? TYPE_SEPARATOR : TYPE_MESSAGE;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        MessageItem item = getItem(position);

        if (item != null && item.isDateSeparator) {
            if (convertView == null || convertView.getTag() instanceof Holder) {
                convertView = inflater.inflate(R.layout.item_date_separator, parent, false);
            }
            TextView sep = (TextView) convertView.findViewById(R.id.txtDateSeparator);
            sep.setText(item.body);
            return convertView;
        }

        try {
            Holder holder;
            if (convertView == null || !(convertView.getTag() instanceof Holder)) {
                convertView = inflater.inflate(R.layout.item_message, parent, false);
                holder = new Holder();
                holder.bubble   = (LinearLayout) convertView.findViewById(R.id.messageBubble);
                holder.sender   = (TextView) convertView.findViewById(R.id.txtSender);
                holder.message  = (TextView) convertView.findViewById(R.id.txtMessage);
                holder.preview  = (ImageView) convertView.findViewById(R.id.imgPreview);
                holder.mediaCard = (TextView) convertView.findViewById(R.id.txtMediaCard);
                holder.audioPlayer = (LinearLayout) convertView.findViewById(R.id.layoutAudioPlayer);
                holder.audioButton = (ImageButton) convertView.findViewById(R.id.btnAudioPlay);
                holder.audioSeek = (SeekBar) convertView.findViewById(R.id.seekAudio);
                holder.audioTime = (TextView) convertView.findViewById(R.id.txtAudioTime);
                convertView.setTag(holder);
            } else {
                holder = (Holder) convertView.getTag();
            }

            LinearLayout row = (LinearLayout) convertView;

            bindMessageText(holder.message, item);
            holder.message.setMaxWidth(bubbleMaxWidth);
            holder.bubble.setBackgroundResource(bubbleBackground(item));
            row.setGravity(item.fromMe ? Gravity.RIGHT : Gravity.LEFT);
            bindMedia(holder, item);

            if (!item.fromMe && showSenderNames) {
                holder.sender.setVisibility(View.VISIBLE);
                holder.sender.setText(cleanSender(
                        item.senderName == null || item.senderName.length() == 0 ? item.from : item.senderName));
            } else {
                holder.sender.setVisibility(View.GONE);
            }

            return convertView;

        } catch (Throwable t) {
            // fallback visibile: testo chiaro su sfondo scuro
            TextView fallback = new TextView(getContext());
            fallback.setText(item != null ? displayBody(item) : "");
            fallback.setTextColor(Color.rgb(233, 237, 239));
            fallback.setTextSize(15);
            fallback.setPadding(12, 8, 12, 8);
            return fallback;
        }
    }

    private void bindMedia(Holder holder, MessageItem item) {
        bindPreview(holder.preview, item);
        bindMediaCard(holder.mediaCard, item);
        bindAudioPlayer(holder, item);
    }

    private void bindPreview(final ImageView preview, final MessageItem item) {
        String type = MediaHelper.mediaType(item);
        if (item == null || !item.isMedia || (!"image".equals(type) && !"sticker".equals(type))
                || ((item.mediaUrl == null || item.mediaUrl.length() == 0) && !MediaHelper.localExists(item.localPath))) {
            preview.setVisibility(View.GONE);
            preview.setImageBitmap(null);
            return;
        }

        final String key = MediaHelper.previewUrl(item);
        preview.setVisibility(View.VISIBLE);
        setTopMargin(preview, hasVisibleText(item) || shouldShowSender(item) ? dp(5) : 0);
        preview.setTag(key);
        Bitmap cached = ImageCache.get(key);
        if (cached != null) {
            preview.setImageBitmap(cached);
            return;
        }
        preview.setImageBitmap(null);
        if (!ImageCache.beginLoad(key)) return;

        new AsyncTask<Void, Void, Bitmap>() {
            protected Bitmap doInBackground(Void... values) {
                try {
                    return MediaHelper.loadPreview(item);
                } catch (Exception e) {
                    return null;
                }
            }

            protected void onPostExecute(Bitmap bitmap) {
                ImageCache.endLoad(key);
                if (bitmap != null && key.equals(preview.getTag())) {
                    preview.setImageBitmap(bitmap);
                }
            }

            protected void onCancelled() {
                ImageCache.endLoad(key);
            }
        }.execute();
    }

    private void bindMediaCard(TextView card, MessageItem item) {
        if (item == null || !item.isMedia) {
            card.setVisibility(View.GONE);
            return;
        }

        String type = MediaHelper.mediaType(item);
        if ("image".equals(type)) {
            card.setVisibility(View.GONE);
            return;
        }
        if ("audio".equals(type)) {
            card.setVisibility(View.GONE);
            return;
        }

        card.setVisibility(View.VISIBLE);
        card.setText(mediaCardText(item, type));
        if ("video".equals(type)) {
            card.setMinHeight(dp(112));
            card.setGravity(Gravity.CENTER);
        } else {
            card.setMinHeight(dp(58));
            card.setGravity(Gravity.CENTER_VERTICAL);
        }
    }

    private void bindAudioPlayer(Holder holder, final MessageItem item) {
        if (item == null || !item.isMedia || !"audio".equals(MediaHelper.mediaType(item))) {
            holder.audioPlayer.setVisibility(View.GONE);
            holder.audioButton.setOnClickListener(null);
            holder.audioSeek.setOnSeekBarChangeListener(null);
            return;
        }

        holder.audioPlayer.setVisibility(View.VISIBLE);
        setTopMargin(holder.audioPlayer, hasVisibleText(item) || shouldShowSender(item) ? dp(5) : 0);
        final boolean playing = mediaActions != null && mediaActions.isAudioPlaying(item);
        int progress = mediaActions == null ? 0 : mediaActions.audioProgress(item);
        int duration = mediaActions == null ? 0 : mediaActions.audioDurationSeconds(item);
        if (duration <= 0) duration = item.mediaDuration;

        holder.audioButton.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        holder.audioSeek.setOnSeekBarChangeListener(null);
        holder.audioSeek.setMax(duration > 0 ? duration : 1000);
        holder.audioSeek.setProgress(progress);
        holder.audioTime.setText(duration > 0 ? formatSeconds(progress) + "/" + formatSeconds(duration) : "--:--");

        holder.audioButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View view) {
                if (mediaActions != null) mediaActions.onAudioToggle(item);
            }
        });
        holder.audioSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && mediaActions != null) mediaActions.onAudioSeek(item, progress);
            }

            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
    }

    private void bindMessageText(TextView text, MessageItem item) {
        String body = displayBody(item);
        if (body.length() == 0) {
            text.setVisibility(View.GONE);
        } else {
            text.setVisibility(View.VISIBLE);
            text.setText(body);
        }
    }

    private int bubbleBackground(MessageItem item) {
        if (isBareVisualMedia(item)) {
            return item.fromMe ? R.drawable.bubble_out_media : R.drawable.bubble_in_media;
        }
        return item.fromMe ? R.drawable.bubble_out : R.drawable.bubble_in;
    }

    private boolean isBareVisualMedia(MessageItem item) {
        if (item == null || !item.isMedia || hasVisibleText(item)) return false;
        String type = MediaHelper.mediaType(item);
        return "image".equals(type) || "sticker".equals(type);
    }

    private boolean hasVisibleText(MessageItem item) {
        return item != null && item.body != null && item.body.length() > 0;
    }

    private boolean shouldShowSender(MessageItem item) {
        return item != null && !item.fromMe && showSenderNames;
    }

    private void setTopMargin(View view, int top) {
        ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (raw instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) raw;
            if (lp.topMargin != top) {
                lp.topMargin = top;
                view.setLayoutParams(lp);
            }
        }
    }

    private String displayBody(MessageItem item) {
        if (item == null) return "";
        if (item.body != null && item.body.length() > 0) return item.body;
        return "";
    }

    private String mediaCardText(MessageItem item, String type) {
        String label = mediaLabel(type);
        String name = item.mediaName == null || item.mediaName.length() == 0 ? label : item.mediaName;
        String state = MediaHelper.localExists(item.localPath) ? "Salvato - Tocca per aprire" : "Tocca per aprire";
        String size = item.mediaSize > 0 ? "\n" + readableSize(item.mediaSize) : "";
        if ("video".equals(type)) {
            return "VIDEO\n" + state + size;
        }
        if ("audio".equals(type) || "ptt".equals(type)) {
            return "AUDIO  Tocca per ascoltare" + size;
        }
        return label + "  " + name + "\n" + state + size;
    }

    private String mediaLabel(String type) {
        if ("video".equals(type)) return "Video";
        if ("audio".equals(type) || "ptt".equals(type)) return "Audio";
        if ("sticker".equals(type)) return "Sticker";
        if ("image".equals(type)) return "Foto";
        return "Media";
    }

    private String readableSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        return (bytes / (1024 * 1024)) + " MB";
    }

    private String formatSeconds(int seconds) {
        if (seconds < 0) seconds = 0;
        return (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + (seconds % 60);
    }

    private int dp(int value) {
        return (int) (value * getContext().getResources().getDisplayMetrics().density + 0.5f);
    }

    private String cleanSender(String value) {
        if (value == null) return "";
        int at = value.indexOf('@');
        if (at > 0) return value.substring(0, at);
        return value;
    }
}
