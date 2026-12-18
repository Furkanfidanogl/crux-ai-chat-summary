package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;

/**
 * Stages an untrusted content URI into an app-private cache file with a real byte ceiling.
 *
 * <p>Provider metadata is advisory only: the number of bytes actually read is enforced here, so
 * a provider that reports a missing or misleading size cannot cause an oversized allocation.</p>
 */
public final class AttachmentInput {
    /** Table/CSV input limit shared by the data picker and the parser. */
    public static final long MAX_TABLE_BYTES = 512L * 1024L;
    /** Document picker limit. PDF/TXT are uploaded, Office files are parsed locally. */
    public static final long MAX_DOCUMENT_BYTES = 8L * 1024 * 1024;
    static final long MAX_PDF_CACHE_BYTES = 4 * MAX_DOCUMENT_BYTES;
    private static final Object PDF_CACHE_LOCK = new Object();
    /** Audio picker limit, matching the Storage rule and backend media ceiling. */
    public static final long MAX_AUDIO_BYTES = AttachmentFormat.MAX_UPLOAD_BYTES;
    /** Maximum bytes read for an image source before sampling. */
    public static final long MAX_IMAGE_SOURCE_BYTES = 32L * 1024 * 1024;
    static final long CACHE_LIFETIME_MS = 24L * 60 * 60 * 1_000L;

    private AttachmentInput() {}

    public static final class TooLarge extends IOException {}
    public static final class InvalidType extends IOException {}

    public static File stage(Context context, Uri uri, AttachmentFormat format, long limit)
            throws IOException {
        if (format == null) throw new InvalidType();
        if (limit <= 0L) throw new IllegalArgumentException("A positive byte limit is required.");
        File directory = cacheDirectory(context);
        if (format == AttachmentFormat.PDF) {
            synchronized (PDF_CACHE_LOCK) {
                long available = remainingPdfCacheBytes(directory);
                if (available <= 0) throw new TooLarge();
                return stageFile(context, uri, format, Math.min(limit, available), directory);
            }
        }
        return stageFile(context, uri, format, limit, directory);
    }

    private static File cacheDirectory(Context context) throws IOException {
        File directory = new File(context.getCacheDir(), "chat-attachments");
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Attachment cache unavailable.");
        }
        return directory;
    }

    public static File newPreview(Context context) throws IOException {
        return File.createTempFile("crux-preview-", ".tmp", cacheDirectory(context));
    }

    static long remainingPdfCacheBytes(File directory) throws IOException {
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Attachment cache unavailable.");
        long available = MAX_PDF_CACHE_BYTES;
        for (File file : files) {
            String name = file.getName();
            if (name.startsWith("crux-") && name.endsWith(".pdf") && file.isFile() && isInside(directory, file)) {
                available = Math.max(0, available - Math.min(available, file.length()));
            }
        }
        return available;
    }

    private static File stageFile(Context context, Uri uri, AttachmentFormat format, long limit, File directory)
            throws IOException {
        File file = File.createTempFile("crux-", "." + format.extension, directory);
        boolean ready = false;
        try {
            try (InputStream input = context.getContentResolver().openInputStream(uri);
                 OutputStream output = new FileOutputStream(file)) {
                if (input == null) throw new IOException("Attachment unavailable.");
                copyBounded(input, output, limit);
            }
            try (InputStream input = new FileInputStream(file)) {
                if (!format.matchesHeader(input)) throw new InvalidType();
            }
            ready = true;
            return file;
        } finally {
            if (!ready) delete(file);
        }
    }

    public static long copyBounded(InputStream input, OutputStream output, long limit)
            throws IOException {
        if (limit <= 0L) throw new IllegalArgumentException("A positive byte limit is required.");
        byte[] buffer = new byte[32 * 1024];
        long total = 0;
        while (true) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            int read = input.read(buffer);
            if (read < 0) return total;
            if (read == 0) throw new IOException("Empty read.");
            if (read > limit - total) throw new TooLarge();
            output.write(buffer, 0, read);
            total += read;
        }
    }

    /**
     * Returns true only for a path that resolves inside this app's attachment cache. Preference
     * values and provider results are untrusted; an outside path must never be deleted.
     */
    public static boolean isOwnedCacheFile(Context context, File file) {
        if (context == null || file == null) return false;
        return isInside(new File(context.getCacheDir(), "chat-attachments"), file);
    }

    static boolean isInside(File directory, File file) {
        if (directory == null || file == null) return false;
        try {
            String base = directory.getCanonicalPath() + File.separator;
            String path = file.getCanonicalPath();
            return path.startsWith(base) && path.length() > base.length();
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    /** Deletes only an app-owned cache file; user/provider files are never touched. */
    public static void deleteOwned(Context context, File file) {
        if (isOwnedCacheFile(context, file)) delete(file);
    }

    /** Deletes a staged file, ignoring providers/filesystems that refuse the operation. */
    public static void delete(File file) {
        if (file == null) return;
        try {
            if (file.isFile()) file.delete();
        } catch (RuntimeException ignored) {
            // Best effort; the cache sweeper retries on the next launch.
        }
    }

    public static void cleanExpired(Context context) {
        cleanDirectory(new File(context.getCacheDir(), "chat-attachments"),
                System.currentTimeMillis() - CACHE_LIFETIME_MS);
    }

    static void cleanDirectory(File directory, long cutoff) {
        File[] files = directory == null ? null : directory.listFiles();
        if (files == null) return;
        for (File file : files) {
            try {
                if (file.isFile() && file.getName().startsWith("crux-")
                        && file.lastModified() < cutoff) {
                    file.delete();
                }
            } catch (RuntimeException ignored) {
                // Keep sweeping the remaining entries.
            }
        }
    }
}
