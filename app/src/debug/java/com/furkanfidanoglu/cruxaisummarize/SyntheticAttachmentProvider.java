package com.furkanfidanoglu.cruxaisummarize;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Synthetic provider for attachment tests. It can advertise a size that differs from the bytes it
 * actually serves, omit the size entirely, or return a short-lived pipe that ends mid-stream.
 * Everything lives under the app cache; no real document provider or network is involved.
 */
public final class SyntheticAttachmentProvider extends ContentProvider {
    public static final String AUTHORITY = "com.furkanfidanoglu.cruxaisummarize.test.attachments";

    public static File directory(android.content.Context context) {
        File directory = new File(context.getCacheDir(), "synthetic-attachments");
        if (!directory.isDirectory()) directory.mkdirs();
        return directory;
    }

    public static Uri fileUri(String id, String name, String declaredSize) {
        Uri.Builder builder = Uri.parse("content://" + AUTHORITY + "/file").buildUpon()
                .appendQueryParameter("id", id)
                .appendQueryParameter("name", name);
        if (declaredSize != null) builder.appendQueryParameter("size", declaredSize);
        return builder.build();
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(column)) {
                row.add(uri.getQueryParameter("name"));
            } else if (OpenableColumns.SIZE.equals(column)) {
                String size = uri.getQueryParameter("size");
                if (size == null || "null".equals(size)) row.add(null);
                else row.add(Long.parseLong(size));
            } else {
                row.add(null);
            }
        }
        return cursor;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only synthetic provider");
        String id = uri.getQueryParameter("id");
        String bytes = uri.getQueryParameter("bytes");
        if (bigId(id) && bytes != null) return pipe(Integer.parseInt(bytes));
        File file = new File(directory(getContext()), safe(id));
        if (!file.isFile()) throw new FileNotFoundException("Synthetic file missing");
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /** A file that serves at most {@code count} bytes and then closes like a truncated stream. */
    private ParcelFileDescriptor pipe(int count) {
        try {
            ParcelFileDescriptor[] pair = ParcelFileDescriptor.createPipe();
            FileOutputStream output = new FileOutputStream(pair[1].getFileDescriptor());
            byte[] chunk = "a".repeat(Math.min(count, 4096)).getBytes(StandardCharsets.US_ASCII);
            int remaining = count;
            while (remaining > 0) {
                int write = Math.min(remaining, chunk.length);
                output.write(chunk, 0, write);
                remaining -= write;
            }
            output.close();
            pair[1].close();
            return pair[0];
        } catch (IOException failure) {
            return null;
        }
    }

    private static boolean bigId(String id) {
        return id != null && id.startsWith("pipe-");
    }

    private static String safe(String value) {
        return value == null ? "" : value.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    @Override public String getType(Uri uri) {
        String name = uri.getQueryParameter("name");
        if (name != null) {
            for (var format : com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat.values()) {
                if (name.endsWith("." + format.extension)) return format.mime;
            }
        }
        return "text/plain";
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException();
    }
}
