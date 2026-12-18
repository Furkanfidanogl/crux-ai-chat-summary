package com.furkanfidanoglu.cruxaisummarize.data.model;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.Map;

public final class ChatContext {
    public static final int MAX_INPUT = 5_000;
    public static final int MAX_PROMPT = 50_000;
    public static final int MAX_HISTORY_ITEMS = 64;
    public static final int MAX_HISTORY_TEXT = 8_000;
    public static final int MAX_HISTORY_TOTAL = 192_000;

    private ChatContext() {}

    public static String clip(String text, int limit) {
        if (text == null) return "";
        if (text.length() <= limit) return text;
        int end = limit;
        if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))
                && Character.isLowSurrogate(text.charAt(end))) end--;
        return text.substring(0, end);
    }

    /** Older history rows can end inside a bold span because they were clipped first. */
    public static String historyTitle(String text) {
        if (text == null) return "";
        StringBuilder plain = new StringBuilder();
        int code = 0;
        for (int i = 0; i < text.length();) {
            char c = text.charAt(i);
            if (c == '`') {
                int end = i + 1;
                while (end < text.length() && text.charAt(end) == c) end++;
                if (code == 0) code = end - i;
                else if (code == end - i) code = 0;
                plain.append(text, i, end);
                i = end;
            } else if (code == 0 && text.startsWith("**", i)
                    && (i == 0 || text.charAt(i - 1) != '\\')
                    && (i > 0 && !Character.isWhitespace(text.charAt(i - 1))
                        || i + 2 < text.length() && !Character.isWhitespace(text.charAt(i + 2)))) {
                i += 2;
            } else {
                plain.append(c);
                i++;
            }
        }
        return plain.toString();
    }

    public static boolean hasText(String text) {
        return text != null && text.codePoints().anyMatch(ch ->
                !(ch >= 9 && ch <= 13) && ch != 32 && ch != 160 && ch != 0x1680
                        && !(ch >= 0x2000 && ch <= 0x200a) && ch != 0x2028 && ch != 0x2029
                        && ch != 0x202f && ch != 0x205f && ch != 0x3000 && ch != 0xfeff);
    }

    public static String prompt(String prefix, String source, String question) {
        return prefix + clip(source, Math.max(0, MAX_PROMPT - prefix.length() - question.length())) + question;
    }

    public static String historyText(MessageModel message) {
        if (hasText(message.getContextText())) return message.getContextText();
        String display = message.getContent();
        if ("user".equals(message.getRole()) && !"TEXT".equals(message.getType())) {
            String name = message.getFileName();
            return "[" + message.getType() + (hasText(name) ? ": " + name : "") + "]"
                    + (hasText(display) && !display.equals(name) ? "\n" + display : "");
        }
        return display;
    }

    public static List<Map<String, String>> recent(List<MessageModel> messages) {
        List<Map<String, String>> entries = new ArrayList<>();
        int first = firstRecentIndex(messages);
        for (int i = first; i < messages.size(); i++) {
            MessageModel message = messages.get(i);
            if ("loading".equals(message.getId())) continue;
            String role = message.getRole();
            if (!"user".equals(role) && !"model".equals(role)) continue;
            String text = clip(historyText(message), MAX_HISTORY_TEXT);
            if (!hasText(text)) continue;
            Map<String, String> entry = new HashMap<>();
            entry.put("role", role);
            entry.put("text", text);
            entries.add(entry);
        }
        return entries;
    }

    static int firstRecentIndex(List<MessageModel> messages) {
        int first = messages.size();
        int count = 0;
        int remaining = MAX_HISTORY_TOTAL;
        for (int i = first - 1; i >= 0 && count < MAX_HISTORY_ITEMS; i--) {
            MessageModel message = messages.get(i);
            if ("loading".equals(message.getId())
                    || (!"user".equals(message.getRole()) && !"model".equals(message.getRole()))) continue;
            String text = clip(historyText(message), MAX_HISTORY_TEXT);
            if (!hasText(text)) continue;
            if (text.length() > remaining) break;
            remaining -= text.length();
            first = i;
            count++;
        }
        return first;
    }
}
