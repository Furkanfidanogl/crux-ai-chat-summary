package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;

import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The single source of truth for the file formats Crux can attach.
 *
 * <p>Identification deliberately combines three independent signals: the file extension, the
 * MIME type supplied by the document provider and the leading bytes read from the staged copy.
 * A disagreement rejects the file before any parsing or upload starts, while missing or generic
 * provider metadata can still fall back to a verified extension.</p>
 */
public enum AttachmentFormat {
    PDF("pdf", "application/pdf", "DOC"),
    TEXT("txt", "text/plain", "DOC"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", null),
    CSV("csv", "text/csv", null),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", null),
    XLS("xls", "application/vnd.ms-excel", null),
    MP3("mp3", "audio/mpeg", "AUDIO"),
    WAV("wav", "audio/wav", "AUDIO"),
    M4A("m4a", "audio/m4a", "AUDIO"),
    AAC("aac", "audio/aac", "AUDIO"),
    FLAC("flac", "audio/flac", "AUDIO"),
    OGG("ogg", "audio/ogg", "AUDIO"),
    JPEG("jpg", "image/jpeg", "IMAGE");

    public static final long MAX_UPLOAD_BYTES = 10L * 1024 * 1024;
    private static final int MAX_NAME = 160;
    private static final int MAX_EXTENSION = 11;
    private static final String GENERIC_MIME = "application/octet-stream";

    /**
     * Control characters plus the bidi/format overrides that can visually reorder a file name.
     * Zero-width joiners are intentionally preserved because they are part of emoji sequences.
     */
    private static final Pattern UNSAFE_DISPLAY = Pattern.compile(
            "[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F-\\u009F"
                    + "\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069\\u200E\\u200F]");
    private static final Pattern UNSAFE_NAME = Pattern.compile(
            "[\\p{Cc}\\u2028\\u2029\\u202A-\\u202E\\u2066-\\u2069\\u200E\\u200F]");

    public final String extension;
    public final String mime;
    public final String mediaType;

    AttachmentFormat(String extension, String mime, String mediaType) {
        this.extension = extension;
        this.mime = mime;
        this.mediaType = mediaType;
    }

    /** Removes control/bidi characters, neutralises path separators and bounds the name. */
    public static String safeName(String value) {
        if (value == null) return "";
        String name = UNSAFE_NAME.matcher(value).replaceAll("")
                .replace('/', '_').replace('\\', '_').trim();
        if (name.isEmpty()) return "";
        if (name.length() <= MAX_NAME) return name;

        int dot = name.lastIndexOf('.');
        String suffix = dot > 0 && name.length() - dot <= MAX_EXTENSION ? name.substring(dot) : "";
        int available = Math.max(1, MAX_NAME - suffix.length());
        return ChatContext.clip(name, available) + suffix;
    }

    /** Sanitises untrusted message text for display while keeping line breaks and emoji. */
    public static String safeDisplayText(String value) {
        if (value == null) return "";
        return UNSAFE_DISPLAY.matcher(value).replaceAll("");
    }

    /**
     * Resolves a format from the provider display name and MIME type.
     *
     * @param audio true when the caller is opening the audio picker
     * @return the matching format, or {@code null} when extension and MIME disagree
     */
    public static AttachmentFormat identify(String fileName, String contentType, boolean audio) {
        String name = safeName(fileName).toLowerCase(Locale.ROOT);
        String mime = normalizeMime(contentType);

        AttachmentFormat named = null;
        for (AttachmentFormat format : values()) {
            if (name.endsWith("." + format.extension)) named = format;
        }
        if (name.endsWith(".oga")) named = OGG;

        if (named != null) {
            if ("AUDIO".equals(named.mediaType) != audio || named == JPEG) return null;
            return compatible(named, mime) ? named : null;
        }

        // A name with an unknown extension must not be guessed from MIME alone.
        if (name.lastIndexOf('.') > 0) return null;

        if (mime.isEmpty() || mime.equals(GENERIC_MIME)) return null;
        for (AttachmentFormat format : values()) {
            if ("AUDIO".equals(format.mediaType) == audio && format != JPEG
                    && format.mime.equals(mime)) {
                return format;
            }
        }
        return null;
    }

    /** Returns a short, readable type label for attachment cards. */
    public static String displayType(String fileName, String mime) {
        String name = safeName(fileName).toLowerCase(Locale.ROOT);
        for (AttachmentFormat format : values()) {
            if (name.endsWith("." + format.extension) || name.endsWith(".oga") && format == OGG) {
                return format.extension.toUpperCase(Locale.ROOT);
            }
        }
        if (fileName != null && !name.isEmpty()) {
            int dot = name.lastIndexOf('.');
            if (dot >= 0 && dot < name.length() - 1) {
                String extension = name.substring(dot + 1);
                if (extension.matches("[a-z0-9]{1,8}")) return extension.toUpperCase(Locale.ROOT);
            }
        }
        String normalized = normalizeMime(mime);
        int slash = normalized.indexOf('/');
        if (slash >= 0 && slash < normalized.length() - 1) {
            String subtype = normalized.substring(slash + 1);
            return subtype.toUpperCase(Locale.ROOT);
        }
        return "FILE";
    }

    public static String normalizeMime(String contentType) {
        if (contentType == null) return "";
        int parameter = contentType.indexOf(';');
        String mime = parameter < 0 ? contentType : contentType.substring(0, parameter);
        return mime.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean compatible(AttachmentFormat format, String mime) {
        if (mime.isEmpty() || mime.equals(GENERIC_MIME) || mime.equals(format.mime)) return true;
        switch (format) {
            case DOCX:
            case XLSX:
                return mime.equals("application/zip");
            case CSV:
                return mime.equals("text/plain") || mime.equals("text/comma-separated-values")
                        || mime.equals("application/vnd.ms-excel");
            case MP3:
                return mime.equals("audio/mp3") || mime.equals("audio/x-mp3");
            case WAV:
                return mime.equals("audio/x-wav") || mime.equals("audio/wave")
                        || mime.equals("audio/vnd.wave");
            case AAC:
                return mime.equals("audio/aac-adts") || mime.equals("audio/aacp") || mime.equals("audio/x-aac");
            case M4A:
                return mime.equals("audio/x-m4a") || mime.equals("application/mp4")
                        || mime.equals("audio/mp4");
            case FLAC:
                return mime.equals("audio/x-flac");
            case OGG:
                return mime.equals("application/ogg");
            default:
                return false;
        }
    }

    /**
     * Verifies the leading bytes of an already staged attachment. The stream is read once and only
     * the first sixteen bytes are retained.
     */
    public boolean matchesHeader(InputStream stream) throws IOException {
        byte[] bytes = new byte[16];
        int read = 0;
        while (read < bytes.length) {
            int next = stream.read(bytes, read, bytes.length - read);
            if (next < 0) break;
            if (next == 0) throw new IOException("Empty read.");
            read += next;
        }
        if (read == 0) return false;

        int first = bytes[0] & 255;
        int second = bytes[1] & 255;
        switch (this) {
            case PDF:
                return starts(bytes, read, 0, "%PDF-");
            case XLSX:
            case DOCX:
                return isZip(bytes, read) || this == XLSX && compoundHeader(bytes, read);
            case XLS:
                return compoundHeader(bytes, read);
            case MP3:
                return starts(bytes, read, 0, "ID3")
                        || (read >= 2 && first == 255 && (second & 0xe0) == 0xe0);
            case WAV:
                return starts(bytes, read, 0, "RIFF") && starts(bytes, read, 8, "WAVE");
            case M4A:
                return starts(bytes, read, 4, "ftyp");
            case AAC:
                return read >= 2 && first == 255 && (second & 0xf6) == 0xf0;
            case FLAC:
                return starts(bytes, read, 0, "fLaC");
            case OGG:
                return starts(bytes, read, 0, "OggS");
            case JPEG:
                return read >= 2 && first == 255 && second == 216;
            case CSV:
                if (utf16Bom(bytes, read)) return true;
                return textHeader(bytes, read);
            default:
                return textHeader(bytes, read);
        }
    }

    private static boolean textHeader(byte[] bytes, int read) {
        for (int i = 0; i < read; i++) if (bytes[i] == 0) return false;
        return read > 0;
    }

    private static boolean utf16Bom(byte[] bytes, int read) {
        return read >= 2 && ((bytes[0] & 255) == 255 && (bytes[1] & 255) == 254
                || (bytes[0] & 255) == 254 && (bytes[1] & 255) == 255);
    }

    private static boolean isZip(byte[] bytes, int read) {
        return read >= 4 && bytes[0] == 'P' && bytes[1] == 'K' && bytes[2] == 3 && bytes[3] == 4;
    }

    private static boolean compoundHeader(byte[] bytes, int read) {
        return read >= 8 && (bytes[0] & 255) == 0xd0 && (bytes[1] & 255) == 0xcf
                && (bytes[2] & 255) == 0x11 && (bytes[3] & 255) == 0xe0;
    }

    private static boolean starts(byte[] bytes, int read, int offset, String value) {
        if (read < offset + value.length()) return false;
        for (int i = 0; i < value.length(); i++) {
            if (bytes[offset + i] != value.charAt(i)) return false;
        }
        return true;
    }
}
