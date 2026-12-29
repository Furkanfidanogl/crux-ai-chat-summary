package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import com.furkanfidanoglu.cruxaisummarize.BuildConfig;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;

/**
 * Resolves Firebase Storage download URLs to canonical object paths without ever trusting the
 * URL as a deletion target.
 *
 * <p>A URL is only accepted when its bucket matches the bucket of the current Firebase app, the
 * object lives under the initial account's {@code uploads/<uid>/} prefix and, for the current
 * three-segment layout, the chat and message segments match the Firestore document that referenced
 * it. Legacy two-segment objects ({@code uploads/<uid>/<file>}) have no chat/message information,
 * so they remain owner-scoped only. The returned path is always re-rooted at the verified bucket;
 * callers must never delete the URL itself.</p>
 */
public final class AttachmentStorage {
    private static final String UPLOADS = "uploads";

    private AttachmentStorage() {}

    /** Image and audio renderers may only open verified HTTP(S) download URLs. */
    public static String trustedDownload(String url, String bucket, String uid, String chat, String message) {
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://"))) return null;
        return resolveOwnedPath(url, bucket, uid, chat, message) == null ? null : url;
    }

    /** Builds the current, canonical object path used by uploads. */
    public static String attachmentPath(String uid, String chatId, String messageId, String extension) {
        return UPLOADS + "/" + uid + "/" + chatId + "/" + messageId + "." + extension;
    }

    /**
     * @return the canonical object path, or {@code null} when the URL must not be used for deletion
     */
    public static String resolveOwnedPath(String url, String expectedBucket, String uid,
                                          String chatId, String messageId) {
        if (url == null || expectedBucket == null || expectedBucket.isEmpty()
                || uid == null || uid.isEmpty()) {
            return null;
        }
        String path;
        try {
            if (url.startsWith("gs://")) {
                URI uri = URI.create(url);
                if (!expectedBucket.equals(uri.getRawAuthority())) return null;
                path = uri.getPath();
            } else {
                URI uri = URI.create(url);
                String scheme = uri.getScheme();
                boolean production = "https".equalsIgnoreCase(scheme)
                        && "firebasestorage.googleapis.com".equalsIgnoreCase(uri.getRawAuthority());
                boolean demo = BuildConfig.DEBUG && expectedBucket.startsWith("demo-") && "http".equals(scheme)
                        && "127.0.0.1:9199".equals(uri.getRawAuthority());
                if (!production && !demo) return null;
                String marker = "/v0/b/" + expectedBucket + "/o/";
                String raw = uri.getRawPath();
                if (raw == null || !raw.startsWith(marker)) return null;
                path = URLDecoder.decode(raw.substring(marker.length()).replace("+", "%2B"), "UTF-8");
                if (path.startsWith("/")) return null;
            }
        } catch (IllegalArgumentException | UnsupportedEncodingException malformed) {
            return null;
        }
        if (path == null) return null;
        if (path.startsWith("/")) path = path.substring(1);
        if (path.isEmpty() || path.contains("..") || path.contains("\\")) return null;

        String[] parts = path.split("/", -1);
        if (parts.length < 3 || !UPLOADS.equals(parts[0]) || !uid.equals(parts[1])) return null;
        for (int i = 2; i < parts.length; i++) {
            if (parts[i].isEmpty() || ".".equals(parts[i]) || "..".equals(parts[i])) return null;
        }
        if (parts.length == 3) {
            // Legacy owner-scoped upload: uploads/<uid>/<file>. The object has no chat/message
            // metadata, so only the account prefix can be verified.
            return path;
        }
        if (parts.length != 4 || chatId == null || chatId.isEmpty()
                || messageId == null || messageId.isEmpty() || !chatId.equals(parts[2])) {
            return null;
        }
        String file = parts[3];
        String prefix = messageId + ".";
        if (!file.startsWith(prefix) || file.length() == prefix.length()) return null;
        String extension = file.substring(prefix.length());
        if (!extension.matches("[a-z0-9]{1,11}")) return null;
        return path;
    }
}
