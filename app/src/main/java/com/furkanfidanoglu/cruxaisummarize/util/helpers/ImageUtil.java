package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Memory-bounded image decoding for camera and Photo Picker content URIs. */
public final class ImageUtil {
    /** Longest edge of the JPEG that is uploaded or kept in memory. */
    static final int MAX_DIMENSION = 2048;
    public static final int PROFILE_EDGE = 384;
    private static final long MAX_SOURCE_BYTES = AttachmentInput.MAX_IMAGE_SOURCE_BYTES;
    /**
     * Quality chosen for legibility of photographed documents. The 2048 px ceiling keeps the
     * resulting JPEG well below the 10 MiB upload limit even at this quality.
     */
    private static final int COMPRESSION_QUALITY = 92;

    private ImageUtil() {}

    /**
     * Opens the source as streams, samples before decode and only returns the compact JPEG result.
     * The original image is never copied into a full-size byte array.
     */
    @Nullable
    public static byte[] processImage(@NonNull Context context, @NonNull Uri uri) {
        return processImage(context, uri, MAX_DIMENSION, MAX_SOURCE_BYTES);
    }

    @Nullable
    public static byte[] processProfileImage(@NonNull Context context, @NonNull Uri uri) {
        return processImage(context, uri, PROFILE_EDGE, 12L * 1024 * 1024);
    }

    private static byte[] processImage(Context context, Uri uri, int edge, long sourceLimit) {
        java.io.File file = null;

        try {
            java.io.File directory = new java.io.File(context.getCacheDir(), "chat-attachments");
            if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) return null;
            file = java.io.File.createTempFile("crux-", ".image", directory);
            try (InputStream stream = context.getContentResolver().openInputStream(uri);
                 java.io.OutputStream output = new java.io.FileOutputStream(file)) {
                if (stream == null) return null;
                AttachmentInput.copyBounded(stream, output, sourceLimit);
            }
            return decode(file, edge);
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            return null;
        } finally {
            if (file != null) file.delete();
        }
    }

    /** The capture is already private. Its AttachmentJob owns deletion. */
    @Nullable
    public static byte[] processCapture(Context context, java.io.File file) {
        if (file == null || !file.getName().startsWith("crux-camera-")
                || !AttachmentInput.isOwnedCacheFile(context, file)) return null;
        // Some camera providers finish flushing after RESULT_OK. Never wait on the UI thread.
        long previous = -1;
        for (int i = 0; i < 12 && file.isFile(); i++) {
            long size = file.length();
            if (size > MAX_SOURCE_BYTES) return null;
            if (size > 0 && previous == size) return decode(file, MAX_DIMENSION);
            previous = size;
            try { Thread.sleep(80); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        }
        return null;
    }

    private static byte[] decode(java.io.File file, int edge) {
        Bitmap decoded = null;
        Bitmap oriented = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), bounds);

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outMimeType == null
                    || !bounds.outMimeType.startsWith("image/") || Thread.currentThread().isInterrupted()) return null;

            BitmapFactory.Options options = new BitmapFactory.Options();
            // Preserve enough detail for the square crop on high-density screens.
            int decodeEdge = edge == PROFILE_EDGE ? edge * 2 : edge;
            options.inSampleSize = calculateInSampleSize(bounds, decodeEdge, decodeEdge);
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;

            decoded = BitmapFactory.decodeFile(file.getPath(), options);
            if (decoded == null || Thread.currentThread().isInterrupted()) return null;

            int orientation = readOrientation(file);
            oriented = scaleAndOrient(decoded, orientation, edge);

            try (ByteArrayOutputStream output = new ByteArrayOutputStream(edge <= PROFILE_EDGE ? 16 * 1024 : 512 * 1024)) {
                long limit = edge == PROFILE_EDGE ? 65_536 : AttachmentFormat.MAX_UPLOAD_BYTES;
                for (int quality = COMPRESSION_QUALITY; quality >= 52; quality -= 8) {
                    output.reset();
                    if (!oriented.compress(Bitmap.CompressFormat.JPEG, quality, output)) return null;
                    if (output.size() <= limit) return output.toByteArray();
                }
                return null;
            }
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            return null;
        } finally {
            if (oriented != null && oriented != decoded && !oriented.isRecycled()) oriented.recycle();
            if (decoded != null && !decoded.isRecycled()) decoded.recycle();
        }
    }

    private static int readOrientation(java.io.File file) {
        try (InputStream stream = new java.io.FileInputStream(file)) {
            ExifInterface exif = new ExifInterface(stream);
            return exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (IOException | RuntimeException ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static Bitmap scaleAndOrient(Bitmap bitmap, int orientation, int edge) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.setScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.setRotate(180f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.setScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.setRotate(90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.setRotate(90f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.setRotate(-90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.setRotate(-90f);
                break;
            default:
                break;
        }

        int width = bitmap.getWidth(), height = bitmap.getHeight();
        if (edge == PROFILE_EDGE) width = height = Math.min(width, height);
        float scale = Math.min(1f, edge / (float) Math.max(width, height));
        if (scale != 1f) matrix.postScale(scale, scale);
        return Bitmap.createBitmap(bitmap, (bitmap.getWidth() - width) / 2,
                (bitmap.getHeight() - height) / 2, width, height, matrix, true);
    }

    static int calculateInSampleSize(BitmapFactory.Options options, int requiredWidth, int requiredHeight) {
        int sampleSize = 1;
        int width = options.outWidth;
        int height = options.outHeight;
        // Select a power of two first, then scale exactly once with the orientation matrix.
        while (width / sampleSize > requiredWidth * 3 / 2
                || height / sampleSize > requiredHeight * 3 / 2) {
            sampleSize *= 2;
        }
        // Avoid halving 12 MP camera shots below the target when decoding fits 16 MiB.
        if (sampleSize > 1 && Math.max(width, height) / sampleSize < requiredWidth) {
            int finer = sampleSize / 2;
            if ((long) ((width + finer - 1) / finer) * ((height + finer - 1) / finer) <= 4194304L)
                return finer;
        }
        return sampleSize;
    }
}
