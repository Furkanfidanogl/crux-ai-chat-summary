package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import androidx.annotation.NonNull;

/** Small, safe helpers for metadata exposed by Android's Storage Access Framework. */
public final class ContentUriUtil {
    private ContentUriUtil() {}

    /**
     * Reads the display name and size without trusting either value. Providers frequently return
     * {@code null}, {@code 0} or {@link AssetFileDescriptor#UNKNOWN_LENGTH} for sizes; callers must
     * treat any negative result as "unknown" and rely on the byte-bounded staging copy instead.
     */
    @NonNull
    public static Metadata getMetadata(@NonNull Context context, @NonNull Uri uri) {
        String name = uri.getLastPathSegment();
        long size = -1L;

        try (Cursor cursor = context.getContentResolver().query(
                uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null,
                null,
                null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    String provided = cursor.getString(nameIndex);
                    if (provided != null && !provided.trim().isEmpty()) name = provided;
                }
                if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex);
            }
        } catch (RuntimeException ignored) {
            // Some document providers do not expose metadata. Bounded consumers still validate.
        }

        if (size <= 0L) {
            try (AssetFileDescriptor descriptor = context.getContentResolver()
                    .openAssetFileDescriptor(uri, "r")) {
                if (descriptor != null && descriptor.getLength() > 0L) size = descriptor.getLength();
            } catch (Exception ignored) {
                size = -1L;
            }
        }

        // Zero, negative and null all mean "unknown". A provider that reports a wrong positive
        // size is still advisory: the bounded staging copy decides how many bytes actually exist.
        if (size <= 0L) size = -1L;

        name = AttachmentFormat.safeName(name);
        if (name.isEmpty()) name = "attachment";
        return new Metadata(name, size);
    }

    public static final class Metadata {
        public final String displayName;
        public final long size;

        public Metadata(String displayName, long size) {
            this.displayName = displayName;
            this.size = size;
        }
    }
}
