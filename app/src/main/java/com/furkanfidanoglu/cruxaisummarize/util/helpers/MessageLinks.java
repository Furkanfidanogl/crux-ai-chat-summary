package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import java.util.regex.Pattern;

/** Shared by the composer and both message types. Network validation stays in WebScraper. */
public final class MessageLinks {
    private MessageLinks() {}

    // Match a whole domain suffix, never the domain inside an email or a code fragment like .trim().
    public static final Pattern WEB = Pattern.compile(
            "(?i)(?<![\\p{L}\\p{N}._@-])(?:(?:https?://|www\\.)\\S+"
                    + "|[a-z0-9][a-z0-9.-]*\\.(?:com|net|org|edu|gov|io|ai|tr)\\b"
                    + "(?!\\.[a-z0-9-])(?:[/?#]\\S*)?)\\b");

    public static boolean containsWebAddress(String text) {
        return text != null && (text.indexOf('.') >= 0 || text.contains("://")) && WEB.matcher(text).find();
    }
}
