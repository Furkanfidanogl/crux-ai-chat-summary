package com.furkanfidanoglu.cruxaisummarize.adapter;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.util.Patterns; // Artık bunu kullanmayacağız ama dursun
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern; // 🔥 Pattern sınıfı lazım

public class ChatAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private final List<MessageModel> messageList = new ArrayList<>();
    private Runnable onReplyGrowth;
    public void setOnReplyGrowth(Runnable listener) { onReplyGrowth = listener; }
    private String pendingMessage;
    private android.media.MediaPlayer audioPlayer;
    private TextView audioButton;
    private boolean audioReady;
    private String playingUrl;
    private static final int VIEW_TYPE_USER = 1;
    private static final int VIEW_TYPE_MODEL = 2;

    // 🔥🔥🔥 1. ÖZEL LINK DESENİ (REGEX) - "1.oyuncu" sorununu çözer 🔥🔥🔥
    // Açıklama:
    // - http:// veya https:// ile başlayanlar
    // - www. ile başlayanlar
    // - veya sonunda .com, .net, .org, .edu, .gov, .io, .ai, .tr olanlar
    // Bunun dışındaki (1.oyuncu gibi) şeyleri LİNK SAYMAZ.
    private static final Pattern STRICT_URL_PATTERN = Pattern.compile(
            "(?i)\\b((?:https?://|www\\.)\\S+|[a-z0-9.\\-]+\\.(?:com|net|org|edu|gov|io|ai|tr))\\b"
    );

    // 🔥 2. AKILLI FİLTRE (http ekleme)
    private static final Linkify.TransformFilter SMART_URL_FILTER = new Linkify.TransformFilter() {
        @Override
        public String transformUrl(Matcher match, String url) {
            if (url.toLowerCase().startsWith("http://") || url.toLowerCase().startsWith("https://")) {
                return url;
            } else {
                return "https://" + url;
            }
        }
    };

    public void setMessages(List<MessageModel> messages) {
        if (sameList(messageList, messages)) return;
        androidx.recyclerview.widget.DiffUtil.DiffResult updates =
                androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback() {
                    @Override public int getOldListSize() { return messageList.size(); }
                    @Override public int getNewListSize() { return messages.size(); }
                    @Override public boolean areItemsTheSame(int before, int after) {
                        return java.util.Objects.equals(messageList.get(before).getId(), messages.get(after).getId());
                    }
                    @Override public boolean areContentsTheSame(int before, int after) {
                        return sameContents(messageList.get(before), messages.get(after));
                    }
                }, false);
        messageList.clear();
        messageList.addAll(messages);
        updates.dispatchUpdatesTo(this);
    }

    private static boolean sameList(List<MessageModel> before, List<MessageModel> after) {
        if (before == after) return true;
        if (before.size() != after.size()) return false;
        for (int index = 0; index < before.size(); index++) {
            if (!sameContents(before.get(index), after.get(index))) return false;
        }
        return true;
    }

    /** Fields that a bound row displays; changing any of them must rebind the row. */
    private static boolean sameContents(MessageModel before, MessageModel after) {
        if (before == after) return true;
        if (before == null || after == null) return false;
        return java.util.Objects.equals(before.getId(), after.getId())
                && java.util.Objects.equals(before.getRole(), after.getRole())
                && java.util.Objects.equals(before.getContent(), after.getContent())
                && java.util.Objects.equals(before.getType(), after.getType())
                && java.util.Objects.equals(before.getFileName(), after.getFileName())
                && java.util.Objects.equals(before.getDocumentText(), after.getDocumentText())
                && java.util.Objects.equals(before.getDocUrl(), after.getDocUrl())
                && java.util.Objects.equals(before.getMediaMime(), after.getMediaMime())
                && before.getMediaSize() == after.getMediaSize()
                && java.util.Objects.equals(before.getImageUrl(), after.getImageUrl())
                && java.util.Objects.equals(before.getAudioUrl(), after.getAudioUrl())
                && before.getImage() == after.getImage()
                && java.util.Objects.equals(before.getTimestamp(), after.getTimestamp())
                && java.util.Objects.equals(before.getModelVersion(), after.getModelVersion());
    }

    /**
     * A stable cache key tied to the message/media identity, not to the URI string alone. Two
     * downloads that reuse a display name can therefore never swap thumbnails.
     */
    private static String mediaKey(MessageModel message) {
        String bytes = message.getImage() == null ? "0"
                : Integer.toHexString(Arrays.hashCode(message.getImage()));
        return message.getId() + "|" + message.getImageUrl() + "|" + bytes;
    }

    public void setPendingMessage(MessageModel message) {
        String pending = message == null ? null : message.getId();
        if (java.util.Objects.equals(pendingMessage, pending)) return;
        String previous = pendingMessage;
        pendingMessage = pending;
        for (int position = 0; position < messageList.size(); position++) {
            String id = messageList.get(position).getId();
            if (id.equals(pending) || id.equals(previous)) notifyItemChanged(position);
        }
    }

    @Override
    public int getItemViewType(int position) {
        MessageModel message = messageList.get(position);
        return "user".equalsIgnoreCase(message.getRole()) ? VIEW_TYPE_USER : VIEW_TYPE_MODEL;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == VIEW_TYPE_USER) {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat_user, parent, false);
            return new UserViewHolder(view);
        } else {
            View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_chat_gemini, parent, false);
            return new ModelViewHolder(view, () -> { if (onReplyGrowth != null) onReplyGrowth.run(); });
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        MessageModel message = messageList.get(position);
        if (holder instanceof UserViewHolder) {
            ((UserViewHolder) holder).bind(this, message, java.util.Objects.equals(pendingMessage, message.getId()));
        } else if (holder instanceof ModelViewHolder) {
            ((ModelViewHolder) holder).bind(message);
        }
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
        if (holder instanceof UserViewHolder) {
            UserViewHolder user = (UserViewHolder) holder;
            if (audioButton == user.playback) stopPlayback();
            // Recycling can run after Activity destruction. Clear the target without
            // asking Glide to create an Activity-bound request manager.
            Glide.with(user.itemView.getContext().getApplicationContext()).clear(user.ivImage);
        }
        if (holder instanceof ModelViewHolder) {
            ModelViewHolder model = (ModelViewHolder) holder;
            if (model.reveal != null) model.reveal.cancel();
        }
        super.onViewRecycled(holder);
    }

    public void stopPlayback() {
        if (audioPlayer != null) audioPlayer.release();
        audioPlayer = null;
        audioReady = false;
        playingUrl = null;
        if (audioButton != null) audioButton.setText(R.string.crux_audio_play);
        audioButton = null;
    }

    private void toggleAudio(TextView button, String url) {
        if (audioPlayer != null && audioButton == button && url.equals(playingUrl)) {
            if (!audioReady) return;
            try {
                if (audioPlayer.isPlaying()) {
                    audioPlayer.pause();
                    button.setText(R.string.crux_audio_play);
                } else {
                    audioPlayer.start();
                    button.setText(R.string.crux_audio_pause);
                }
            } catch (IllegalStateException stopped) {
                playbackError(button);
            }
            return;
        }
        stopPlayback();
        android.media.MediaPlayer player = new android.media.MediaPlayer();
        audioButton = button;
        playingUrl = url;
        audioPlayer = player;
        button.setText(R.string.crux_audio_loading);
        try {
            player.setAudioAttributes(new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            player.setOnPreparedListener(ready -> {
                if (audioPlayer != ready) return;
                try {
                    ready.start();
                    audioReady = true;
                    button.setText(R.string.crux_audio_pause);
                } catch (IllegalStateException stopped) {
                    playbackError(button);
                }
            });
            player.setOnCompletionListener(completed -> {
                if (audioPlayer == completed) stopPlayback();
            });
            player.setOnErrorListener((failed, what, extra) -> {
                if (audioPlayer == failed) playbackError(button);
                return true;
            });
            player.setDataSource(url);
            player.prepareAsync();
        } catch (java.io.IOException | RuntimeException error) {
            playbackError(button);
        }
    }

    private void playbackError(TextView button) {
        stopPlayback();
        CruxNotice.makeText(button.getContext(), R.string.crux_audio_error,
                android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override
    public int getItemCount() {
        return messageList.size();
    }

    // --- USER VIEW HOLDER ---
    public static class UserViewHolder extends RecyclerView.ViewHolder {
        TextView tvMessage;
        ImageView ivImage;
        TextView playback;

        UserViewHolder(View itemView) {
            super(itemView);
            tvMessage = itemView.findViewById(R.id.textUserMessage);
            ivImage = itemView.findViewById(R.id.imgAttached);
            playback = itemView.findViewById(R.id.audioPlayback);
            // Keep the text node and its link actions intact for assistive technology.
            androidx.core.view.ViewCompat.setAccessibilityDelegate(tvMessage,
                    new androidx.core.view.AccessibilityDelegateCompat() {
                        @Override public void onInitializeAccessibilityNodeInfo(
                                View host, androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                            super.onInitializeAccessibilityNodeInfo(host, info);
                            info.setRoleDescription(host.getContext().getString(R.string.crux_message_role_user));
                        }
                    });
        }

        void bind(ChatAdapter adapter, MessageModel message, boolean pending) {
            String audioUrl = !pending && "AUDIO".equals(message.getType())
                    ? trustedMediaUrl(message, message.getAudioUrl()) : null;
            boolean samePlayback = adapter.audioButton == playback && audioUrl != null
                    && audioUrl.equals(adapter.playingUrl);
            if (adapter.audioButton == playback && !samePlayback) adapter.stopPlayback();
            playback.setVisibility(audioUrl == null ? View.GONE : View.VISIBLE);
            if (!samePlayback) playback.setText(R.string.crux_audio_play);
            playback.setOnClickListener(audioUrl == null ? null : v -> adapter.toggleAudio(playback, audioUrl));
            ivImage.setAlpha(1f);
            String type = message.getType();
            String displayText = AttachmentFormat.safeDisplayText(message.getContent());
            String fileName = AttachmentFormat.safeName(message.getFileName());
            boolean hasText = displayText != null && !displayText.trim().isEmpty();
            boolean hasFileName = !"IMAGE".equals(type) && !fileName.isEmpty();
            boolean readable = hasFileName && ("DOC".equals(type) || "AUDIO".equals(type));
            // Selectable text consumes the first tap for focus. Selection lives in the reader.
            tvMessage.setTextIsSelectable(!readable);
            ViewGroup.MarginLayoutParams layoutParams = (ViewGroup.MarginLayoutParams) ivImage.getLayoutParams();

            String info = hasFileName ? attachmentInfo(itemView.getContext(), message, fileName) : null;
            String displayName = fileName;
            if ("application/pdf".equals(message.getMediaMime()) || fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".pdf")) {
                if (fileName.length() > 44) {
                    displayName = com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext.clip(fileName, 36)
                            + "…" + fileName.substring(fileName.length() - 4);
                    if (displayText.startsWith(fileName)) {
                        displayText = displayName + displayText.substring(fileName.length());
                    }
                }
            }
            if (hasText) {
                String shown = info == null ? displayText : displayText + "\n" + info;
                tvMessage.setText(shown);
                tvMessage.setVisibility(View.VISIBLE);
                layoutParams.bottomMargin = dpToPx(4);

                tvMessage.setAutoLinkMask(0);
                if (!readable) {
                    Linkify.addLinks(tvMessage, STRICT_URL_PATTERN, "https://", null, SMART_URL_FILTER);
                    Linkify.addLinks(tvMessage, Patterns.EMAIL_ADDRESS, "mailto:");
                    tvMessage.setMovementMethod(LinkMovementMethod.getInstance());
                    tvMessage.setLinkTextColor(androidx.core.content.ContextCompat.getColor(
                            tvMessage.getContext(), R.color.crux_accent));
                }
            } else if (hasFileName) {
                String docText = itemView.getContext().getString(R.string.label_doc_icon) + displayName;
                if (info != null) docText += "\n" + info;
                tvMessage.setText(docText);
                tvMessage.setVisibility(View.VISIBLE);
                layoutParams.bottomMargin = dpToPx(4);
            } else {
                tvMessage.setText("");
                tvMessage.setVisibility(View.GONE);
                layoutParams.bottomMargin = 0;
            }

            tvMessage.setOnClickListener(readable ? v -> {
                adapter.stopPlayback();
                com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentReader.open(v, message, null, null);
            } : null);
            if (readable) {
                tvMessage.setMovementMethod(null);
                tvMessage.setText(tvMessage.getText().toString());
            }
            if (info != null && message.getMediaSize() > 0) {
                String size = android.text.format.Formatter.formatFileSize(itemView.getContext(), message.getMediaSize());
                android.text.SpannableString styled = new android.text.SpannableString(tvMessage.getText());
                int offset = styled.toString().lastIndexOf(size);
                if (offset >= 0) {
                    styled.setSpan(new android.text.style.RelativeSizeSpan(0.78f), offset,
                            offset + size.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    tvMessage.setText(styled, TextView.BufferType.SPANNABLE);
                }
            }
            tvMessage.setClickable(readable || tvMessage.getUrls().length > 0);
            ivImage.setLayoutParams(layoutParams);
            itemView.findViewById(R.id.cardMessageContainer).setVisibility(tvMessage.getVisibility());

            String imageUrl = "IMAGE".equals(type) ? trustedMediaUrl(message, message.getImageUrl()) : null;
            boolean hasImage = "IMAGE".equals(type) && (message.getImage() != null || imageUrl != null);
            if (hasImage) {
                ivImage.setVisibility(View.VISIBLE);
                RequestOptions options = new RequestOptions()
                        .skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
                        .signature(new com.bumptech.glide.signature.ObjectKey(mediaKey(message)))
                        .override(dpToPx(220), dpToPx(180))
                        .centerCrop()
                        .placeholder(R.drawable.crux_message_loading)
                        .error(R.drawable.crux_message_error);

                if (message.getImage() != null) {
                    Glide.with(itemView.getContext())
                            .asBitmap()
                            .load(message.getImage())
                            .apply(options)
                            .diskCacheStrategy(DiskCacheStrategy.NONE)
                            .into(ivImage);
                } else {
                    Glide.with(itemView.getContext())
                            .load(imageUrl)
                            .apply(options)
                            .placeholder(photoLoading(itemView.getContext()))
                            .diskCacheStrategy(DiskCacheStrategy.NONE)
                            .into(ivImage);
                }
                ivImage.setContentDescription(hasFileName ? fileName : null);
                ivImage.setOnClickListener(v -> showFullScreenImage(itemView.getContext(), message, fileName));
            } else {
                Glide.with(itemView.getContext()).clear(ivImage);
                ivImage.setVisibility(View.GONE);
                ivImage.setContentDescription(null);
                ivImage.setOnClickListener(null);
            }
        }

        private static String trustedMediaUrl(MessageModel message, String url) {
            if (url == null) return null;
            var owner = com.google.firebase.auth.FirebaseAuth.getInstance().getCurrentUser();
            if (owner == null) return null;
            String bucket = com.google.firebase.FirebaseApp.getInstance().getOptions().getStorageBucket();
            String chat = com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager.getInstance().getActiveChatId();
            return com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentStorage.trustedDownload(
                    url, bucket, owner.getUid(), chat, message.getId());
        }

        private String attachmentInfo(Context context, MessageModel message, String fileName) {
            String type = AttachmentFormat.displayType(fileName, message.getMediaMime());
            String size = message.getMediaSize() > 0
                    ? android.text.format.Formatter.formatFileSize(context, message.getMediaSize())
                    : context.getString(R.string.crux_value_unavailable);
            return context.getString(R.string.crux_attachment_info, type, size);
        }

        private static android.graphics.drawable.Drawable photoLoading(Context context) {
            float d = context.getResources().getDisplayMetrics().density;
            android.graphics.Paint ink = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            ink.setStrokeWidth(2 * d);
            ink.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            ink.setStyle(android.graphics.Paint.Style.STROKE);
            ink.setColor(context.getColor(R.color.crux_accent));
            return new android.graphics.drawable.Drawable() {
                @Override public int getIntrinsicWidth() { return Math.round(200 * d); }
                @Override public int getIntrinsicHeight() { return Math.round(148 * d); }
                @Override public void draw(android.graphics.Canvas canvas) {
                    float x = getBounds().exactCenterX(), y = getBounds().exactCenterY(), r = 10 * d;
                    canvas.drawColor(context.getColor(R.color.crux_accent_soft));
                    boolean animate = android.animation.ValueAnimator.areAnimatorsEnabled();
                    float angle = animate ? android.os.SystemClock.uptimeMillis() % 1000 * .36f : 0;
                    canvas.drawArc(x-r, y-r, x+r, y+r, angle, 255, false, ink);
                    if (animate) invalidateSelf();
                }
                @Override public void setAlpha(int alpha) { ink.setAlpha(alpha); }
                @Override public void setColorFilter(android.graphics.ColorFilter filter) { ink.setColorFilter(filter); }
                @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
            };
        }

        public static void showFullScreenImage(Context context, MessageModel message, String fileName) {
            String imageUrl = trustedMediaUrl(message, message.getImageUrl());
            if (message.getImage() == null && imageUrl == null) return;
            Dialog dialog = new Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(new ColorDrawable(ContextCompat.getColor(context, R.color.crux_media_canvas)));
            }

            android.widget.FrameLayout rootLayout = new android.widget.FrameLayout(context);
            rootLayout.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            com.furkanfidanoglu.cruxaisummarize.util.helpers.TouchImageView touchImageView =
                    new com.furkanfidanoglu.cruxaisummarize.util.helpers.TouchImageView(context);
            touchImageView.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));

            if (message.getImage() != null) {
                Glide.with(context).load(message.getImage())
                        .skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
                        .signature(new com.bumptech.glide.signature.ObjectKey(mediaKey(message)))
                        .override(2048, 2048).fitCenter()
                        .into(touchImageView);
            } else if (imageUrl != null) {
                Glide.with(context).load(imageUrl)
                        .skipMemoryCache(true).diskCacheStrategy(DiskCacheStrategy.NONE)
                        .signature(new com.bumptech.glide.signature.ObjectKey(mediaKey(message)))
                        .override(2048, 2048).fitCenter()
                        .into(touchImageView);
            }
            if (fileName != null && !fileName.isEmpty()) {
                touchImageView.setContentDescription(fileName);
            }

            rootLayout.addView(touchImageView);

            androidx.appcompat.widget.AppCompatImageButton closeButton =
                    new androidx.appcompat.widget.AppCompatImageButton(context);
            int size = context.getResources().getDimensionPixelSize(R.dimen.crux_tap);
            android.widget.FrameLayout.LayoutParams closeParams = new android.widget.FrameLayout.LayoutParams(size, size);
            closeParams.gravity = android.view.Gravity.TOP | android.view.Gravity.END;
            closeParams.topMargin = Math.round(16 * context.getResources().getDisplayMetrics().density);
            closeParams.setMarginEnd(Math.round(16 * context.getResources().getDisplayMetrics().density));
            closeButton.setLayoutParams(closeParams);

            android.graphics.drawable.GradientDrawable circleBg = new android.graphics.drawable.GradientDrawable();
            circleBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            circleBg.setColor(ContextCompat.getColor(context, R.color.crux_media_control));
            closeButton.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x26FFFFFF), circleBg, null));
            closeButton.setImageResource(R.drawable.ic_close);
            closeButton.setColorFilter(ContextCompat.getColor(context, R.color.crux_media_icon));
            int inset = Math.round(13 * context.getResources().getDisplayMetrics().density);
            closeButton.setPadding(inset, inset, inset, inset);
            closeButton.setContentDescription(context.getString(R.string.crux_close));
            closeButton.setFocusable(true);
            closeButton.setFocusableInTouchMode(true);
            closeButton.setOnClickListener(v -> dialog.dismiss());

            rootLayout.addView(closeButton);

            dialog.setContentView(rootLayout);
            dialog.setCancelable(true);
            // Move focus (and TalkBack's cursor) to the labelled close control so the overlay can
            // always be dismissed without hunting for an unlabelled icon.
            dialog.setOnDismissListener(closed -> Glide.with(context.getApplicationContext()).clear(touchImageView));
            dialog.setOnShowListener(shown -> closeButton.requestFocus());
            dialog.show();
        }

        private int dpToPx(int dp) {
            return (int) (dp * itemView.getContext().getResources().getDisplayMetrics().density);
        }
    }

    // Parse before animating so a recycled row never shows unfinished Markdown markers.
    // Keep original content in the conversation for model context and history.
    public static android.text.Spanned formatReply(String raw) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        int open = -1, code = 0, from = 0;
        for (int i = 0; i < raw.length();) {
            char c = raw.charAt(i);
            if (c == '\\' && code == 0 && i + 1 < raw.length()) { i += 2; continue; }
            if (c == '`') {
                int end = i + 1;
                while (end < raw.length() && raw.charAt(end) == c) end++;
                if (code == 0) code = end - i;
                else if (code == end - i) code = 0;
                i = end;
                continue;
            }
            if (code != 0 || c != '*' || !raw.startsWith("**", i)) { i++; continue; }
            if (open < 0) {
                if (i + 2 < raw.length() && !Character.isWhitespace(raw.charAt(i + 2)))
                    open = i;
            } else if (i > open + 2 && !Character.isWhitespace(raw.charAt(i - 1))) {
                out.append(raw, from, open);
                int start = out.length();
                out.append(raw, open + 2, i);
                out.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        start, out.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                from = i + 2;
                open = -1;
            }
            i += 2;
        }
        out.append(raw, from, raw.length());
        if (raw.indexOf('#') < 0) return new android.text.SpannedString(out);
        android.text.SpannableStringBuilder result = new android.text.SpannableStringBuilder();
        int fence = 0;
        char marker = 0;
        for (int line = 0; line < out.length();) {
            int end = android.text.TextUtils.indexOf(out, '\n', line);
            if (end < 0) end = out.length();
            int first = line;
            while (first < end && out.charAt(first) == ' ') first++;
            int body = fence == 0 ? com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext
                    .headingStart(out, line, end) : line;
            if (first < end && (out.charAt(first) == '`' || out.charAt(first) == '~')) {
                int j = first;
                while (j < end && out.charAt(j) == out.charAt(first)) j++;
                if (fence == 0 && j - first >= 3) {
                    fence = j - first;
                    marker = out.charAt(first);
                } else if (marker == out.charAt(first) && j - first >= fence) fence = 0;
            }
            int start = result.length();
            result.append(out, body, end);
            if (body > line) {
                int stop = result.length();
                while (stop > start && Character.isWhitespace(result.charAt(stop - 1))) stop--;
                int closing = stop;
                while (closing > start && result.charAt(closing - 1) == '#') closing--;
                if (closing < stop && closing > start && Character.isWhitespace(result.charAt(closing - 1)))
                    result.delete(closing - 1, result.length());
                if (result.length() > start) result.setSpan(new android.text.style.StyleSpan(
                        android.graphics.Typeface.BOLD), start, result.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (end < out.length()) result.append('\n');
            line = end + 1;
        }
        return new android.text.SpannedString(result);
    }

    static class ModelViewHolder extends RecyclerView.ViewHolder {
        private final com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView text;
        private final TextView meta;
        private final View copy;
        private final View share;

        ModelViewHolder(View itemView, Runnable onGrowth) {
            super(itemView);
            text = itemView.findViewById(R.id.textBotMessage);
            itemView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (ob > ot && b - t > ob - ot && reveal != null && v.getParent() instanceof RecyclerView) {
                    RecyclerView list = (RecyclerView) v.getParent();
                    if (list.getAdapter() != null && getBindingAdapterPosition() == list.getAdapter().getItemCount() - 1)
                        onGrowth.run();
                }
            });
            androidx.core.view.ViewCompat.setAccessibilityDelegate(text,
                    new androidx.core.view.AccessibilityDelegateCompat() {
                        @Override public void onInitializeAccessibilityNodeInfo(
                                View host, androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                            super.onInitializeAccessibilityNodeInfo(host, info);
                            info.setRoleDescription(host.getContext().getString(R.string.crux_message_role_model));
                        }
                    });
            meta = itemView.findViewById(R.id.replyMeta);
            copy = itemView.findViewById(R.id.copyReply);
            share = itemView.findViewById(R.id.shareReply);
        }

        void bind(MessageModel message) {
            Context context = itemView.getContext();
            var formatted = new android.text.SpannableString(
                    formatReply(message.getContent() == null ? "" : message.getContent()));
            for (var bold : formatted.getSpans(0, formatted.length(), android.text.style.StyleSpan.class)) {
                if (bold.getStyle() == android.graphics.Typeface.BOLD) {
                    formatted.setSpan(new android.text.style.ForegroundColorSpan(context.getColor(R.color.crux_accent)),
                            formatted.getSpanStart(bold),
                            formatted.getSpanEnd(bold), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            String content = formatted.toString();

            boolean timestamp = message.getTimestamp() != null;
            meta.setVisibility(timestamp ? View.VISIBLE : View.GONE);
            if (timestamp) {
                java.util.Locale locale = context.getResources().getConfiguration().getLocales().get(0);
                String skeleton = android.text.format.DateFormat.is24HourFormat(context) ? "MMMdHm" : "MMMdhm";
                String pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton);
                meta.setText(new java.text.SimpleDateFormat(pattern, locale).format(message.getTimestamp().toDate()));
            }
            reveal(message, formatted);
            copy.setOnClickListener(anchor -> copyReply(context, content));
            share.setOnClickListener(anchor -> openReplyIntent(context, shareReply(content)));
        }

        private android.animation.ValueAnimator reveal;

        private void reveal(MessageModel message, android.text.Spanned formatted) {
            String content = formatted.toString();
            if (reveal != null) reveal.cancel();
            long elapsed = android.os.SystemClock.elapsedRealtime() - message.revealStart();
            reveal = null;
            int duration = Math.min(5200, 230 + content.length() * 13);
            var accessibility = itemView.getContext().getSystemService(android.view.accessibility.AccessibilityManager.class);
            if (content.isEmpty() || content.length() > 12000 || message.revealStart() == 0 || elapsed >= duration
                    || !android.animation.ValueAnimator.areAnimatorsEnabled()
                    || accessibility.isTouchExplorationEnabled()
                    || !accessibility.getEnabledAccessibilityServiceList(
                            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_SPOKEN).isEmpty()) {
                showComplete(formatted);
                return;
            }
            // Build a deterministic reading rhythm. The timestamp belongs to the reply,
            // so rebinding a recycled row never restarts the animation or the request.
            java.text.BreakIterator words = java.text.BreakIterator.getWordInstance();
            words.setText(content);
            int[] ends = new int[content.length()];
            int[] beats = new int[content.length()];
            int count = 0, total = 0;
            for (int start = words.first(), end = words.next(); end != java.text.BreakIterator.DONE;
                    start = end, end = words.next()) {
                int cp = content.codePointAt(start);
                boolean space = Character.isWhitespace(cp);
                boolean stop = ".!?…。！？".indexOf(cp) >= 0;
                boolean pause = ",:;،".indexOf(cp) >= 0;
                if (count > 0 && (space || stop || pause)) {
                    ends[count - 1] = end;
                    total += stop || cp == '\n' ? 125 : pause ? 65 : 0;
                } else {
                    beats[count] = total;
                    ends[count++] = end;
                    total += 42 + Math.min(10, end - start) * 10;
                }
            }
            final int size = count, weight = total;
            reveal = android.animation.ValueAnimator.ofFloat((float) elapsed / duration, 1f);
            reveal.setDuration(duration - elapsed);
            reveal.setInterpolator(new android.view.animation.LinearInterpolator());
            text.setMovementMethod(null);
            text.setText(formatted);
            text.setEnabled(false);
            text.revealTo(0);
            ((View) copy.getParent()).setVisibility(View.INVISIBLE);
            if (meta.getVisibility() != View.GONE) meta.setVisibility(View.INVISIBLE);
            reveal.addUpdateListener(frame -> {
                float fraction = (float) frame.getAnimatedValue();
                int index = Arrays.binarySearch(beats, 0, size, (int) (weight * fraction));
                if (index < 0) index = -index - 2;
                int end = ends[Math.max(0, index)];
                if (text.visibleLength() >= end) return;
                if (end == content.length()) showComplete(formatted);
                else text.revealTo(end);
            });
            reveal.start();
        }

        private void showComplete(CharSequence content) {
            text.revealTo(Integer.MAX_VALUE);
            text.setEnabled(true);
            ((View) copy.getParent()).setVisibility(View.VISIBLE);
            if (meta.getVisibility() == View.INVISIBLE) meta.setVisibility(View.VISIBLE);
            var linked = new android.text.SpannableString(content);
            Linkify.addLinks(linked, STRICT_URL_PATTERN, "https://", null, SMART_URL_FILTER);
            Linkify.addLinks(linked, Patterns.EMAIL_ADDRESS, "mailto:");
            text.setText(linked);
            text.setLinkTextColor(ContextCompat.getColor(text.getContext(), R.color.crux_accent));
            text.setMovementMethod(LinkMovementMethod.getInstance());
        }

        private static void copyReply(Context context, String content) {
            android.content.ClipboardManager clipboard = context.getSystemService(android.content.ClipboardManager.class);
            if (clipboard == null) return;
            android.content.ClipData clip = android.content.ClipData.newPlainText(
                    context.getString(R.string.crux_chat_reply_actions), content);
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
            clipboard.setPrimaryClip(clip);
            if (android.os.Build.VERSION.SDK_INT < 33) {
                CruxNotice.makeText(context, R.string.privacy_copied,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }

        private static android.content.Intent shareReply(String content) {
            return android.content.Intent.createChooser(new android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, content), null);
        }

        private static void openReplyIntent(Context context, android.content.Intent intent) {
            try {
                context.startActivity(intent);
            } catch (android.content.ActivityNotFoundException unavailable) {
                CruxNotice.makeText(context, R.string.crux_link_unavailable,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
    }
}
