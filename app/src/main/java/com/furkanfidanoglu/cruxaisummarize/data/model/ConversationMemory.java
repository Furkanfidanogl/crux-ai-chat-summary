package com.furkanfidanoglu.cruxaisummarize.data.model;

import androidx.annotation.Keep;

import java.util.List;

/** A bounded, extractive note from the messages that have left the exact context window. */
@Keep
public final class ConversationMemory {
    private static final String VERSION = "extractive-v1";
    private static final int MAX_LENGTH = 2_400;
    private static final int REFRESH_AFTER = 8;
    private String version;
    private String modelVersion;
    private String throughMessageId;
    private String text;

    public ConversationMemory() {}

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }
    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) { this.modelVersion = modelVersion; }
    public String getThroughMessageId() { return throughMessageId; }
    public void setThroughMessageId(String throughMessageId) { this.throughMessageId = throughMessageId; }
    public String getText() { return text; }
    public void setText(String text) { this.text = text; }

    public static ConversationMemory refresh(List<MessageModel> messages, ConversationMemory previous) {
        int end = ChatContext.firstRecentIndex(messages);
        boolean hasPrevious = previous != null && VERSION.equals(previous.version)
                && previous.throughMessageId != null && ChatContext.hasText(previous.text);
        if (end < REFRESH_AFTER) return hasPrevious ? previous : null;

        int first = 0;
        StringBuilder note = new StringBuilder();
        if (hasPrevious) {
            for (int i = end - 1; i >= 0; i--) {
                if (previous.throughMessageId.equals(messages.get(i).getId())) {
                    first = i + 1;
                    break;
                }
            }
            if (first > 0) {
                if (end - first < REFRESH_AFTER) return previous;
                note.append(ChatContext.clip(previous.text, MAX_LENGTH)).append('\n');
            }
        }

        String sourceModel = first == 0 ? null : previous.modelVersion;
        // Keep the most recent older excerpts. Work and storage stay bounded for long transcripts.
        first = Math.max(first, end - 24);
        for (int i = first; i < end; i++) {
            MessageModel message = messages.get(i);
            if ("loading".equals(message.getId())
                    || (!"user".equals(message.getRole()) && !"model".equals(message.getRole()))) continue;
            String excerpt = ChatContext.clip(ChatContext.historyText(message), 240).replace('\n', ' ').trim();
            if (!ChatContext.hasText(excerpt)) continue;
            if (message.getModelVersion() != null) sourceModel = message.getModelVersion();
            note.append("model".equals(message.getRole()) ? "Assistant: " : "User: ")
                    .append(excerpt).append('\n');
        }
        if (!ChatContext.hasText(note.toString())) return null;
        String tail = note.length() > MAX_LENGTH ? note.substring(note.length() - MAX_LENGTH) : note.toString();
        if (!tail.isEmpty() && Character.isLowSurrogate(tail.charAt(0))) tail = tail.substring(1);
        ConversationMemory memory = new ConversationMemory();
        memory.version = VERSION;
        memory.modelVersion = sourceModel;
        memory.throughMessageId = messages.get(end - 1).getId();
        memory.text = tail;
        return memory;
    }
}
