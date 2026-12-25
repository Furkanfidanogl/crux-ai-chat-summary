package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AttachmentFormatTest {

    @Test public void safeNameRemovesControlsBidiAndUsesSafeSeparators() {
        assertEquals("", AttachmentFormat.safeName(null));
        assertEquals("", AttachmentFormat.safeName("   "));
        assertEquals("safe.pdf", AttachmentFormat.safeName("sa\u202Efe\n.pdf"));
        assertEquals("a_b_c.pdf", AttachmentFormat.safeName("a/b\\c.pdf"));
        assertEquals("emoji\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67.txt",
                AttachmentFormat.safeName("emoji\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67.txt"));
        assertEquals("line.txt", AttachmentFormat.safeName("li\u2028ne.txt"));
        assertTrue(AttachmentFormat.safeName("   ").isEmpty());
    }

    @Test public void safeNameKeepsTurkishCharactersAndBoundsLongNames() {
        assertEquals("Çok-özel-dosya.pdf", AttachmentFormat.safeName("Çok-özel-dosya.pdf"));

        StringBuilder source = new StringBuilder();
        for (int index = 0; index < 300; index++) source.append(index % 2 == 0 ? 'a' : 'b');
        source.append(".pdf");
        String safe = AttachmentFormat.safeName(source.toString());
        assertTrue(safe.length() <= 160);
        assertTrue(safe.endsWith(".pdf"));

        StringBuilder emoji = new StringBuilder();
        for (int index = 0; index < 200; index++) emoji.append("\uD83D\uDE00");
        emoji.append(".txt");
        String bounded = AttachmentFormat.safeName(emoji.toString());
        assertTrue(bounded.length() <= 160);
        assertTrue(bounded.endsWith(".txt"));
        assertFalse(Character.isHighSurrogate(bounded.charAt(bounded.length() - 5)));
    }

    @Test public void displayTextKeepsNewlinesAndEmojiButRemovesDirectionOverrides() {
        String source = "lines\nkept\t\u202Ehidden\u2066also\uD83D\uDC68\u200D\uD83D\uDC69";
        // Direction overrides are removed; the visible text and emoji joiners are preserved.
        assertEquals("lines\nkept\thiddenalso\uD83D\uDC68\u200D\uD83D\uDC69",
                AttachmentFormat.safeDisplayText(source));
        assertEquals("", AttachmentFormat.safeDisplayText(null));
    }

    @Test public void identifyCombinesExtensionMimeAndPickerKind() {
        assertEquals(AttachmentFormat.PDF,
                AttachmentFormat.identify("report.PDF", "Application/PDF; charset=binary", false));
        assertEquals(AttachmentFormat.PDF,
                AttachmentFormat.identify("report.pdf", "application/octet-stream", false));
        assertEquals(AttachmentFormat.DOCX,
                AttachmentFormat.identify("report.docx", "application/zip", false));
        assertEquals(AttachmentFormat.XLS,
                AttachmentFormat.identify("report.xls", "application/vnd.ms-excel", false));
        assertEquals(AttachmentFormat.CSV,
                AttachmentFormat.identify("report.csv", "text/plain", false));
        assertEquals(AttachmentFormat.AAC, AttachmentFormat.identify("sample.aac", "audio/aac-adts", true));
        assertNull(AttachmentFormat.identify("sample.mp3", "audio/aac-adts", true));
        assertNull(AttachmentFormat.identify("sample.aac", "audio/aac-adts", false));
        assertEquals(AttachmentFormat.MP3, AttachmentFormat.identify("track.mp3", "audio/mpeg", true));
        assertEquals(AttachmentFormat.OGG, AttachmentFormat.identify("track.oga", "audio/ogg", true));
        assertEquals(AttachmentFormat.M4A, AttachmentFormat.identify("track.m4a", "audio/mp4", true));

        // Extension and MIME disagreement must fail closed.
        assertNull(AttachmentFormat.identify("report.pdf", "audio/mpeg", false));
        assertNull(AttachmentFormat.identify("report.pdf", "image/jpeg", false));
        assertNull(AttachmentFormat.identify("report.xlsx", "application/vnd.ms-excel", false));
        assertNull(AttachmentFormat.identify("report.docx", "application/pdf", false));
        assertNull(AttachmentFormat.identify("track.mp3", "audio/mpeg", false));
        assertNull(AttachmentFormat.identify("photo.jpg", "image/jpeg", false));
        assertNull(AttachmentFormat.identify("payload.bin", "application/pdf", false));
        assertNull(AttachmentFormat.identify("payload.exe", "application/pdf", false));

        // Missing extensions may only be resolved from a specific, matching MIME type.
        assertEquals(AttachmentFormat.PDF,
                AttachmentFormat.identify("report", "application/pdf", false));
        assertEquals(AttachmentFormat.MP3,
                AttachmentFormat.identify("track", "audio/mpeg", true));
        assertNull(AttachmentFormat.identify("payload", "application/octet-stream", false));
        assertNull(AttachmentFormat.identify("track", "", true));
    }

    @Test public void displayTypePrefersValidatedExtensionThenMime() {
        assertEquals("PDF", AttachmentFormat.displayType("report.pdf", "application/pdf"));
        assertEquals("MP3", AttachmentFormat.displayType("song.mp3", "audio/mpeg"));
        assertEquals("DOCX", AttachmentFormat.displayType("notes.docx", null));
        assertEquals("JSON", AttachmentFormat.displayType("data.json", "application/json"));
        assertEquals("PDF", AttachmentFormat.displayType("no-extension", "application/pdf"));
        assertEquals("FILE", AttachmentFormat.displayType("", ""));
    }

    @Test public void headerMatrixAcceptsOnlyMatchingSyntheticSignatures() throws Exception {
        assertTrue(AttachmentFormat.PDF.matchesHeader(ascii("%PDF-1.7")));
        assertFalse(AttachmentFormat.PDF.matchesHeader(ascii("plain text")));
        assertTrue(AttachmentFormat.TEXT.matchesHeader(ascii("A text document")));
        assertFalse(AttachmentFormat.TEXT.matchesHeader(bytes("a\0b")));
        assertTrue(AttachmentFormat.CSV.matchesHeader(bytes("\uFEFFname,value")));
        assertTrue(AttachmentFormat.CSV.matchesHeader(new ByteArrayInputStream(
                new byte[]{(byte) 0xff, (byte) 0xfe, 0x41, 0x00})));
        assertFalse(AttachmentFormat.TEXT.matchesHeader(new ByteArrayInputStream(new byte[0])));

        assertTrue(AttachmentFormat.DOCX.matchesHeader(bytes("PK\u0003\u0004rest")));
        assertTrue(AttachmentFormat.XLSX.matchesHeader(bytes("PK\u0003\u0004rest")));
        assertFalse(AttachmentFormat.DOCX.matchesHeader(bytes("PK\u0001\u0002rest")));
        byte[] compound = new byte[]{(byte) 0xd0, (byte) 0xcf, 0x11, (byte) 0xe0,
                0x00, 0x00, 0x00, 0x00};
        assertTrue(AttachmentFormat.XLS.matchesHeader(new ByteArrayInputStream(compound)));
        assertTrue(AttachmentFormat.XLSX.matchesHeader(new ByteArrayInputStream(compound)));
        assertFalse(AttachmentFormat.DOCX.matchesHeader(new ByteArrayInputStream(compound)));

        assertTrue(AttachmentFormat.MP3.matchesHeader(ascii("ID3")));
        assertTrue(AttachmentFormat.MP3.matchesHeader(new ByteArrayInputStream(new byte[]{(byte) 0xff, (byte) 0xfb})));
        assertTrue(AttachmentFormat.WAV.matchesHeader(ascii("RIFF0000WAVE")));
        assertFalse(AttachmentFormat.WAV.matchesHeader(ascii("RIFF0000AVI ")));
        assertTrue(AttachmentFormat.M4A.matchesHeader(ascii("0000ftypM4A ")));
        assertTrue(AttachmentFormat.AAC.matchesHeader(new ByteArrayInputStream(new byte[]{(byte) 0xff, (byte) 0xf1})));
        assertTrue(AttachmentFormat.FLAC.matchesHeader(ascii("fLaC")));
        assertTrue(AttachmentFormat.OGG.matchesHeader(ascii("OggS")));
        assertTrue(AttachmentFormat.JPEG.matchesHeader(new ByteArrayInputStream(new byte[]{(byte) 0xff, (byte) 0xd8})));
        assertFalse(AttachmentFormat.JPEG.matchesHeader(new ByteArrayInputStream(new byte[]{(byte) 0xff, (byte) 0xd9})));
    }

    private static ByteArrayInputStream ascii(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static ByteArrayInputStream bytes(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
