package com.furkanfidanoglu.cruxaisummarize;

import android.content.Context;
import android.net.Uri;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.ContentUriUtil;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * Exercises the advisory provider metadata contract with a synthetic ContentProvider. No picker,
 * account or network is involved, so the same cases run on every API level.
 */
@RunWith(AndroidJUnit4.class)
public class AttachmentMetadataTest {
    private Context context;
    private File sourceDirectory;

    @Before public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        sourceDirectory = SyntheticAttachmentProvider.directory(context);
    }

    @After public void tearDown() {
        File[] files = sourceDirectory.listFiles();
        if (files != null) for (File file : files) file.delete();
    }

    @Test public void highDeclaredSizeDoesNotRejectAValidStream() throws Exception {
        String id = "high-declared";
        write(id, 1000);
        Uri uri = SyntheticAttachmentProvider.fileUri(id, "note.txt", "999999999");

        assertTrue(ContentUriUtil.getMetadata(context, uri).size > 4096);
        File staged = AttachmentInput.stage(context, uri, AttachmentFormat.TEXT, 4096);
        assertEquals(1000, staged.length());
        staged.delete();
    }

    @Test public void lowDeclaredSizeStillEnforcesTheRealLimit() throws Exception {
        String id = "low-declared";
        write(id, 1025);
        Uri uri = SyntheticAttachmentProvider.fileUri(id, "note.txt", "10");
        int before = stagedCount();

        assertThrows(AttachmentInput.TooLarge.class,
                () -> AttachmentInput.stage(context, uri, AttachmentFormat.TEXT, 1024));
        assertEquals("A rejected copy must not remain in the cache", before, stagedCount());
    }

    @Test public void exactLimitBoundariesUseActualBytes() throws Exception {
        write("limit-minus-one", 1023);
        write("limit-equal", 1024);
        write("limit-plus-one", 1025);
        Uri minus = SyntheticAttachmentProvider.fileUri("limit-minus-one", "a.txt", null);
        Uri equal = SyntheticAttachmentProvider.fileUri("limit-equal", "b.txt", null);
        Uri plus = SyntheticAttachmentProvider.fileUri("limit-plus-one", "c.txt", null);

        File first = AttachmentInput.stage(context, minus, AttachmentFormat.TEXT, 1024);
        File second = AttachmentInput.stage(context, equal, AttachmentFormat.TEXT, 1024);
        assertEquals(1023, first.length());
        assertEquals(1024, second.length());
        assertThrows(AttachmentInput.TooLarge.class,
                () -> AttachmentInput.stage(context, plus, AttachmentFormat.TEXT, 1024));
        first.delete();
        second.delete();
    }

    @Test public void zeroNegativeAndNullSizesAreTreatedAsUnknownOrMeasured() throws Exception {
        write("metadata", 700);
        long zero = ContentUriUtil.getMetadata(context,
                SyntheticAttachmentProvider.fileUri("metadata", "a.txt", "0")).size;
        long negative = ContentUriUtil.getMetadata(context,
                SyntheticAttachmentProvider.fileUri("metadata", "a.txt", "-1")).size;
        long missing = ContentUriUtil.getMetadata(context,
                SyntheticAttachmentProvider.fileUri("metadata", "a.txt", "null")).size;
        long pipe = ContentUriUtil.getMetadata(context,
                SyntheticAttachmentProvider.fileUri("pipe-unknown", "a.txt", "null")).size;

        assertNotEquals("Zero must never be reported as a real size", 0, zero);
        assertNotEquals(0, negative);
        assertNotEquals(0, missing);
        assertTrue("A pipe has no measurable length", pipe <= 0);
    }

    @Test public void emptyStreamIsRejectedAndLeavesNoResidue() throws Exception {
        String id = "empty";
        write(id, 0);
        Uri uri = SyntheticAttachmentProvider.fileUri(id, "empty.txt", "0");
        int before = stagedCount();

        assertThrows(AttachmentInput.InvalidType.class,
                () -> AttachmentInput.stage(context, uri, AttachmentFormat.TEXT, 1024));
        assertEquals(before, stagedCount());
    }

    @Test public void truncatedPipeCopiesOnlyTheBytesItActuallyServes() throws Exception {
        Uri within = SyntheticAttachmentProvider.fileUri("pipe-600", "short.txt", "5000");
        within = within.buildUpon().appendQueryParameter("bytes", "600").build();
        File staged = AttachmentInput.stage(context, within, AttachmentFormat.TEXT, 1024);
        assertEquals(600, staged.length());
        staged.delete();

        Uri over = SyntheticAttachmentProvider.fileUri("pipe-1025", "long.txt", "1");
        over = over.buildUpon().appendQueryParameter("bytes", "1025").build();
        Uri finalOver = over;
        assertThrows(AttachmentInput.TooLarge.class,
                () -> AttachmentInput.stage(context, finalOver, AttachmentFormat.TEXT, 1024));
    }

    @Test public void displayNameIsSanitizedBeforeItReachesTheUi() {
        Uri uri = SyntheticAttachmentProvider.fileUri("name", "../evil\u202Ename.txt", "10");
        ContentUriUtil.Metadata metadata = ContentUriUtil.getMetadata(context, uri);
        assertEquals(".._evilname.txt", metadata.displayName);
    }

    @Test public void audioUsesTheStreamLimitEvenWhenTheLengthIsMissing() throws Exception {
        long limit = AttachmentInput.MAX_AUDIO_BYTES;
        for (long size : new long[]{limit - 1, limit, limit + 1}) {
            File source = new File(sourceDirectory, "audio-limit");
            try (java.io.RandomAccessFile output = new java.io.RandomAccessFile(source, "rw")) {
                output.setLength(size);
                output.write(new byte[]{'I', 'D', '3', 4, 0});
            }
            Uri uri = SyntheticAttachmentProvider.fileUri("audio-limit", "recording.mp3", "null");
            if (size <= limit) {
                File staged = AttachmentInput.stage(context, uri, AttachmentFormat.MP3, limit);
                try {
                    assertEquals(size, staged.length());
                } finally {
                    staged.delete();
                }
            } else {
                int before = stagedCount();
                assertThrows(AttachmentInput.TooLarge.class,
                        () -> AttachmentInput.stage(context, uri, AttachmentFormat.MP3, limit));
                assertEquals(before, stagedCount());
            }
        }
    }

    @Test public void cancelledCopyLeavesTheSourceAndNoPartialCache() throws Exception {
        write("cancel", 1024);
        Uri uri = SyntheticAttachmentProvider.fileUri("cancel", "cancel.txt", null);
        int before = stagedCount();
        java.util.concurrent.FutureTask<Boolean> copy = new java.util.concurrent.FutureTask<>(() -> {
            Thread.currentThread().interrupt();
            try {
                AttachmentInput.stage(context, uri, AttachmentFormat.TEXT, 4096);
                return false;
            } catch (java.io.InterruptedIOException expected) {
                return true;
            }
        });
        new Thread(copy, "attachment-cancel-fixture").start();
        assertTrue(copy.get(5, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(before, stagedCount());
        assertTrue(new File(sourceDirectory, "cancel").exists());
    }

    private void write(String id, int bytes) throws Exception {
        File file = new File(sourceDirectory, id);
        try (FileOutputStream output = new FileOutputStream(file)) {
            if (bytes > 0) output.write("a".repeat(bytes).getBytes(StandardCharsets.US_ASCII));
        }
    }

    private int stagedCount() {
        File[] files = new File(context.getCacheDir(), "chat-attachments").listFiles();
        int count = 0;
        if (files != null) for (File file : files) if (file.getName().startsWith("crux-")) count++;
        return count;
    }
}
