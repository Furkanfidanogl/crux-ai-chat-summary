package com.furkanfidanoglu.cruxaisummarize.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.google.firebase.Timestamp;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class HistoryAdapter extends RecyclerView.Adapter<HistoryAdapter.ViewHolder> {

    private List<MessageModel> list = new ArrayList<>();
    private final OnItemClickListener listener;
    private final OnItemLongClickListener longListener;

    public interface OnItemClickListener {
        void onItemClick(MessageModel item);
    }

    public interface OnItemLongClickListener {
        void onItemLongClick(MessageModel item);
    }

    public HistoryAdapter(OnItemClickListener listener, OnItemLongClickListener longListener) {
        this.listener = listener;
        this.longListener = longListener;
    }

    public List<MessageModel> takeAll() {
        List<MessageModel> previous = list;
        list = new ArrayList<>();
        if (!previous.isEmpty()) notifyItemRangeRemoved(0, previous.size());
        return previous;
    }

    public void setList(List<MessageModel> items) {
        List<MessageModel> previous = list;
        List<MessageModel> next = new ArrayList<>(items);
        androidx.recyclerview.widget.DiffUtil.DiffResult diff =
                androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback() {
                    @Override public int getOldListSize() { return previous.size(); }
                    @Override public int getNewListSize() { return next.size(); }
                    @Override public boolean areItemsTheSame(int oldPosition, int newPosition) {
                        return java.util.Objects.equals(previous.get(oldPosition).getId(), next.get(newPosition).getId());
                    }
                    @Override public boolean areContentsTheSame(int oldPosition, int newPosition) {
                        MessageModel before = previous.get(oldPosition);
                        MessageModel after = next.get(newPosition);
                        return java.util.Objects.equals(before.getContent(), after.getContent())
                                && java.util.Objects.equals(before.getType(), after.getType())
                                && java.util.Objects.equals(before.getTimestamp(), after.getTimestamp());
                    }
                }, false);
        list = next;
        diff.dispatchUpdatesTo(this);
    }

    public void appendPage(List<MessageModel> page) {
        List<MessageModel> combined = new ArrayList<>(list);
        java.util.Set<String> known = new java.util.HashSet<>();
        for (MessageModel item : combined) known.add(item.getId());
        for (MessageModel item : page) {
            if (known.add(item.getId())) combined.add(item);
        }
        setList(combined);
    }

    public void showSaved(MessageModel preview) {
        List<MessageModel> next = new ArrayList<>(list);
        next.removeIf(row -> preview.getId().equals(row.getId()));
        next.add(0, preview);
        setList(next);
    }

    public void removeItem(MessageModel item) {
        int position = -1;
        for (int i = 0; i < list.size(); i++) {
            if (item.getId().equals(list.get(i).getId())) { position = i; break; }
        }
        if (position != -1) {
            list.remove(position);
            notifyItemRemoved(position);
        }
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_history_card, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(list.get(position), listener, longListener);
    }

    @Override
    public int getItemCount() {
        return list != null ? list.size() : 0;
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvTitle, tvDate, tvSubtitle;

        public ViewHolder(@NonNull View itemView) {
            super(itemView);
            tvTitle = itemView.findViewById(R.id.tvHistoryTitle);
            tvDate = itemView.findViewById(R.id.tvHistoryDate);
            tvSubtitle = itemView.findViewById(R.id.tvHistorySnippet);
        }

        public void bind(MessageModel item, OnItemClickListener listener, OnItemLongClickListener longListener) {

            String fullContent = com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext.historyTitle(item.getContent());
            // "New Chat" -> Strings
            tvTitle.setText(fullContent.isEmpty() ? itemView.getContext().getString(R.string.new_chat_title) : fullContent);

            if (item.getTimestamp() != null) {
                tvDate.setText(formatTimestamp(item.getTimestamp()));
            } else {
                tvDate.setText("");
            }

            String type = item.getType() != null ? item.getType() : "TEXT";

            // 🔥 Tipler artık String Resource'dan çekiliyor (Çeviriye uyumlu)
            switch (type) {
                case "IMAGE":
                    tvSubtitle.setText(itemView.getContext().getString(R.string.type_image_analysis));
                    break;
                case "AUDIO":
                    tvSubtitle.setText(itemView.getContext().getString(R.string.type_audio_summary));
                    break;
                case "DOC":
                    tvSubtitle.setText(itemView.getContext().getString(R.string.type_doc_analysis));
                    break;
                default:
                    tvSubtitle.setText(itemView.getContext().getString(R.string.type_tap_details));
                    break;
            }

            itemView.setOnClickListener(v -> listener.onItemClick(item));
            itemView.setOnLongClickListener(v -> {
                longListener.onItemLongClick(item);
                return true;
            });
        }

        private String formatTimestamp(Timestamp timestamp) {
            Date date = timestamp.toDate();
            Locale locale = itemView.getResources().getConfiguration().getLocales().get(0);
            String pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMd");
            SimpleDateFormat sdf = new SimpleDateFormat(pattern, locale);
            return sdf.format(date);
        }
    }
}