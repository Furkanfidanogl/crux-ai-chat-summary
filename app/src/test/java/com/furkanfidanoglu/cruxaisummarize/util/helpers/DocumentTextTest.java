package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

public class DocumentTextTest {
    @Rule public final TemporaryFolder files = new TemporaryFolder();

    @Test public void formatAndByteLimitsIgnoreUntrustedMetadata() throws Exception {
        assertEquals("safe.pdf", AttachmentFormat.safeName("sa\u202Efe\n.pdf"));
        assertNull(AttachmentFormat.identify("sample.pdf", "audio/mpeg", false));
        assertEquals(AttachmentFormat.M4A, AttachmentFormat.identify("sample.m4a", "audio/mp4", true));
        assertEquals(AttachmentFormat.DOCX, AttachmentFormat.identify("sample.docx", "application/octet-stream", false));
        assertTrue(AttachmentFormat.PDF.matchesHeader(ascii("%PDF-1.7")));
        assertTrue(AttachmentFormat.TEXT.matchesHeader(ascii("A text document")));
        assertFalse(AttachmentFormat.PDF.matchesHeader(ascii("plain text")));
        assertTrue(AttachmentFormat.MP3.matchesHeader(ascii("ID3")));
        assertTrue(AttachmentFormat.WAV.matchesHeader(ascii("RIFF0000WAVE")));
        assertTrue(AttachmentFormat.M4A.matchesHeader(ascii("0000ftypM4A ")));
        assertTrue(AttachmentFormat.AAC.matchesHeader(new ByteArrayInputStream(new byte[]{(byte) 255, (byte) 241})));
        assertTrue(AttachmentFormat.FLAC.matchesHeader(ascii("fLaC")));
        assertTrue(AttachmentFormat.OGG.matchesHeader(ascii("OggS")));
        assertTrue(AttachmentFormat.JPEG.matchesHeader(new ByteArrayInputStream(new byte[]{(byte) 255, (byte) 216})));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        assertEquals(5, AttachmentInput.copyBounded(ascii("hello"), result, 5));
        assertThrows(AttachmentInput.TooLarge.class, () -> AttachmentInput.copyBounded(ascii("hello!"), result, 5));
        assertThrows(IllegalArgumentException.class,
                () -> AttachmentInput.copyBounded(ascii("hello"), new ByteArrayOutputStream(), 0));
    }

    @Test public void csvHandlesQuotedAndMultilineFieldsAndRejectsEncodingAmbiguity() throws Exception {
        assertEquals("Name | Notes\nCrux | a; b next\n",
                DocumentText.csv("Name;Notes\r\nCrux;\"a; b\nnext\"\r\n"));
        assertEquals("Account | Name", DocumentText.decode("Account | Name".getBytes(StandardCharsets.UTF_16)));
        assertThrows(java.nio.charset.CharacterCodingException.class,
                () -> DocumentText.decode(new byte[]{(byte) 0xff}));
        assertThrows(AttachmentInput.InvalidType.class, () -> DocumentText.csv("a,\"unclosed"));
        String huge = new String(new char[16_385]).replace('\0', 'x');
        assertThrows(AttachmentInput.TooLarge.class, () -> DocumentText.csv(huge));
        assertEquals("a | b\"c", DocumentText.csv("a,\"b\"\"c\""));
        assertEquals("a | b | c", DocumentText.csv("a\tb\tc"));
        assertThrows(AttachmentInput.InvalidType.class, () -> DocumentText.csv("a,\"b\"c"));
        assertThrows(AttachmentInput.InvalidType.class, () -> DocumentText.csv("a,b\"c"));
        assertThrows(AttachmentInput.InvalidType.class, () -> DocumentText.csv("a,b\0c"));
        assertThrows(AttachmentInput.InvalidType.class, () -> DocumentText.csv("a,\"b\" "));
    }

    @Test public void csvRecordLimitAppliesToQuotedMultilineRecords() throws Exception {
        String atLimit = "a,\"" + new String(new char[16_380]).replace('\0', 'x') + "\"";
        assertEquals(16_384, atLimit.length());
        assertTrue(DocumentText.csv(atLimit).startsWith("a | x"));
        String overLimit = atLimit + "x";
        assertThrows(AttachmentInput.TooLarge.class, () -> DocumentText.csv(overLimit));
    }

    @Test public void csvTruncatesAtRowAndCellBudgetsWithAVisibleMarker() throws Exception {
        StringBuilder rows = new StringBuilder();
        for (int index = 0; index < 700; index++) rows.append("a,b\n");
        String extracted = DocumentText.csv(rows.toString());
        assertTrue(extracted.endsWith(DocumentText.TRUNCATED));
        int newlines = 0;
        for (int index = 0; index < extracted.length(); index++) {
            if (extracted.charAt(index) == '\n') newlines++;
        }
        assertTrue("Rows must stay within the shared budget", newlines <= DocumentText.MAX_ROWS);

        StringBuilder cells = new StringBuilder("a");
        for (int index = 0; index < 7_000; index++) cells.append(",a");
        String wide = DocumentText.csv(cells.toString());
        assertTrue(wide.endsWith(DocumentText.TRUNCATED));
        assertTrue(wide.length() <= DocumentText.MAX_TEXT);
    }

    @Test public void csvEncodingDetectsBomAndRejectsGuesses() throws Exception {
        assertEquals("Name,Value", DocumentText.decode(
                new byte[]{(byte) 0xef, (byte) 0xbb, (byte) 0xbf, 'N', 'a', 'm', 'e', ',', 'V', 'a', 'l', 'u', 'e'}));

        byte[] utf16le = concat(new byte[]{(byte) 0xff, (byte) 0xfe},
                "Ad;Değer".getBytes(StandardCharsets.UTF_16LE));
        assertEquals("Ad;Değer", DocumentText.decode(utf16le));

        byte[] utf16be = concat(new byte[]{(byte) 0xfe, (byte) 0xff},
                "Ad;Değer".getBytes(StandardCharsets.UTF_16BE));
        assertEquals("Ad;Değer", DocumentText.decode(utf16be));

        assertThrows(java.nio.charset.CharacterCodingException.class,
                () -> DocumentText.decode(new byte[]{(byte) 0xff, (byte) 0xfe, 0x00, 0x00, 0x41}));
        assertThrows(java.nio.charset.CharacterCodingException.class,
                () -> DocumentText.decode(new byte[]{(byte) 0xff, (byte) 0xfe, 0x41, 0x00, 0x42}));
    }

    @Test public void wordPreservesParagraphAndTableOrder() throws Exception {
        File file = files.newFile("sample.docx");
        try (XWPFDocument document = new XWPFDocument(); FileOutputStream output = new FileOutputStream(file)) {
            document.createParagraph().createRun().setText("Header");
            document.createTable(1, 2).getRow(0).getCell(0).setText("Table");
            document.getTables().get(0).getRow(0).getCell(1).setText("Column");
            document.createParagraph().createRun().setText("Footer");
            document.write(output);
        }
        assertEquals("Header\nTable | Column\nFooter\n",
                DocumentText.extract(file, AttachmentFormat.DOCX, Locale.ROOT));
    }

    @Test public void wordLabelsMultipleTablesAndKeepsEmptyAndMultilineCells() throws Exception {
        File file = files.newFile("tables.docx");
        try (XWPFDocument document = new XWPFDocument(); FileOutputStream output = new FileOutputStream(file)) {
            document.createParagraph().createRun().setText("Intro");
            XWPFTable first = document.createTable(2, 3);
            first.getRow(0).getCell(0).setText("A");
            first.getRow(0).getCell(1).setText("");
            first.getRow(0).getCell(2).setText("Ç 😀");
            first.getRow(1).getCell(0).setText("line1\nline2");
            first.getRow(1).getCell(1).setText("E");
            first.getRow(1).getCell(2).setText("F");
            document.createParagraph().createRun().setText("Between");
            document.createTable(1, 1).getRow(0).getCell(0).setText("Second");
            document.createParagraph().createRun().setText("End");
            document.write(output);
        }
        String extracted = DocumentText.extract(file, AttachmentFormat.DOCX, Locale.ROOT);
        assertEquals("Intro\n[Table 1]\nA |  | Ç 😀\nline1 line2 | E | F\n"
                + "Between\n[Table 2]\nSecond\nEnd\n", extracted);
    }

    @Test public void wordKeepsListItemsInBodyOrder() throws Exception {
        File file = files.newFile("list.docx");
        try (XWPFDocument document = new XWPFDocument(); FileOutputStream output = new FileOutputStream(file)) {
            document.createParagraph().createRun().setText("Title");
            org.apache.poi.xwpf.usermodel.XWPFParagraph list = document.createParagraph();
            list.setNumID(BigInteger.ONE);
            list.createRun().setText("First item");
            list = document.createParagraph();
            list.setNumID(BigInteger.ONE);
            list.createRun().setText("Second item");
            document.createParagraph().createRun().setText("Closing");
            document.write(output);
        }
        assertEquals("Title\n\u2022 First item\n\u2022 Second item\nClosing\n",
                DocumentText.extract(file, AttachmentFormat.DOCX, Locale.ROOT));
    }

    @Test public void wordParagraphBudgetIsVisibleAndStable() throws Exception {
        File file = files.newFile("many.docx");
        try (XWPFDocument document = new XWPFDocument(); FileOutputStream output = new FileOutputStream(file)) {
            for (int index = 0; index < DocumentText.MAX_PARAGRAPHS + 1; index++) {
                document.createParagraph().createRun().setText("x");
            }
            document.write(output);
        }
        String extracted = DocumentText.extract(file, AttachmentFormat.DOCX, Locale.ROOT);
        assertTrue(extracted.endsWith(DocumentText.TRUNCATED));
        int paragraphs = 0;
        for (int index = 0; index + 1 < extracted.length(); index++) {
            if (extracted.charAt(index) == 'x' && extracted.charAt(index + 1) == '\n') paragraphs++;
        }
        assertEquals(DocumentText.MAX_PARAGRAPHS, paragraphs);
    }

    @Test public void wordRejectsEmptyCorruptAndNonWordArchives() throws Exception {
        File empty = files.newFile("empty.docx");
        try (XWPFDocument document = new XWPFDocument();
             FileOutputStream output = new FileOutputStream(empty)) {
            document.write(output);
        }
        assertThrows(DocumentText.EmptyDocument.class,
                () -> DocumentText.extract(empty, AttachmentFormat.DOCX, Locale.ROOT));

        File corrupt = files.newFile("corrupt.docx");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(corrupt))) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("not xml".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        assertThrows(DocumentText.CorruptDocument.class,
                () -> DocumentText.extract(corrupt, AttachmentFormat.DOCX, Locale.ROOT));

        File wrong = files.newFile("wrong.docx");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(wrong))) {
            zip.putNextEntry(new ZipEntry("other.xml"));
            zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        assertThrows(AttachmentInput.InvalidType.class,
                () -> DocumentText.extract(wrong, AttachmentFormat.DOCX, Locale.ROOT));
    }

    @Test public void bothSpreadsheetFormatsUseSheetNamesAndCachedFormulaResults() throws Exception {
        for (AttachmentFormat format : new AttachmentFormat[]{AttachmentFormat.XLS, AttachmentFormat.XLSX}) {
            File file = files.newFile("sheet." + format.extension);
            try (Workbook book = format == AttachmentFormat.XLS ? new HSSFWorkbook() : new XSSFWorkbook();
                 FileOutputStream output = new FileOutputStream(file)) {
                book.createSheet("Empty");
                Row row = book.createSheet("Data").createRow(0);
                row.createCell(0).setCellValue("total");
                Cell formula = row.createCell(1);
                formula.setCellFormula("1+2");
                book.getCreationHelper().createFormulaEvaluator().evaluateFormulaCell(formula);
                book.write(output);
            }
            String extracted = DocumentText.extract(file, format, Locale.US);
            assertTrue(extracted.contains("[Data]\ntotal | 3"));
            assertFalse(extracted.contains("Empty"));
            assertFalse(extracted.contains("1+2"));
        }
    }

    @Test public void spreadsheetUsesLocaleAwareDatesNumbersAndPercentages() throws Exception {
        File file = files.newFile("formats.xlsx");
        try (Workbook book = new XSSFWorkbook(); FileOutputStream output = new FileOutputStream(file)) {
            Sheet sheet = book.createSheet("Formats");
            Row row = sheet.createRow(0);
            Cell number = row.createCell(0);
            number.setCellValue(1234.5);
            CellStyle numberStyle = book.createCellStyle();
            numberStyle.setDataFormat(book.getCreationHelper().createDataFormat().getFormat("#,##0.00"));
            number.setCellStyle(numberStyle);

            Cell percent = row.createCell(1);
            percent.setCellValue(0.5);
            CellStyle percentStyle = book.createCellStyle();
            percentStyle.setDataFormat(book.getCreationHelper().createDataFormat().getFormat("0%"));
            percent.setCellStyle(percentStyle);

            Cell date = row.createCell(2);
            Calendar calendar = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"));
            calendar.clear();
            calendar.set(2024, Calendar.MARCH, 5);
            date.setCellValue(calendar.getTime());
            CellStyle dateStyle = book.createCellStyle();
            dateStyle.setDataFormat(book.getCreationHelper().createDataFormat().getFormat("yyyy-MM-dd"));
            date.setCellStyle(dateStyle);

            Cell negative = row.createCell(3);
            negative.setCellValue(-42.25);
            negative.setCellStyle(numberStyle);
            book.write(output);
        }
        String us = DocumentText.extract(file, AttachmentFormat.XLSX, Locale.US);
        String de = DocumentText.extract(file, AttachmentFormat.XLSX, Locale.GERMANY);
        assertTrue(us.contains("1,234.50"));
        assertTrue(de.contains("1.234,50"));
        assertTrue(us.contains("50%"));
        assertTrue(us.contains("2024-03-05"));
        assertFalse(us.contains("45356"));
        assertTrue(us.contains("-42.25"));
    }

    @Test public void spreadsheetHandlesMissingAndErrorFormulaCachesWithoutEvaluating() throws Exception {
        File file = files.newFile("formulas.xlsx");
        try (XSSFWorkbook book = new XSSFWorkbook(); FileOutputStream output = new FileOutputStream(file)) {
            Row row = book.createSheet("Formulas").createRow(0);
            Cell missing = row.createCell(0);
            missing.setCellFormula("1+2");
            Cell error = row.createCell(1);
            error.setCellFormula("1/0");
            assertEquals(CellType.ERROR, book.getCreationHelper().createFormulaEvaluator()
                    .evaluateFormulaCell(error));
            book.write(output);
        }
        String extracted = DocumentText.extract(file, AttachmentFormat.XLSX, Locale.US);
        assertTrue("Missing caches must not become a misleading zero: " + extracted,
                extracted.contains("[formula]"));
        assertTrue("Error caches should keep their error text: " + extracted,
                extracted.contains("#DIV/0!"));
    }

    @Test public void spreadsheetBudgetsApplyAcrossAllSheets() throws Exception {
        File file = files.newFile("budget.xlsx");
        try (Workbook book = new XSSFWorkbook(); FileOutputStream output = new FileOutputStream(file)) {
            for (int sheetIndex = 0; sheetIndex < 2; sheetIndex++) {
                Sheet sheet = book.createSheet("Sheet" + (sheetIndex + 1));
                for (int rowIndex = 0; rowIndex < 400; rowIndex++) {
                    sheet.createRow(rowIndex).createCell(0).setCellValue("value");
                }
            }
            book.write(output);
        }
        String extracted = DocumentText.extract(file, AttachmentFormat.XLSX, Locale.US);
        assertTrue(extracted.endsWith(DocumentText.TRUNCATED));
        int lines = 0;
        for (int index = 0; index < extracted.length(); index++) {
            if (extracted.charAt(index) == '\n') lines++;
        }
        assertTrue("line budget: " + lines, lines <= DocumentText.MAX_ROWS + 4);
    }

    @Test public void spreadsheetCannotSkipArchiveChecksByUsingTheBinaryWorkbookType() throws Exception {
        File file = files.newFile("workbook.xls");
        try (Workbook book = new XSSFWorkbook(); FileOutputStream output = new FileOutputStream(file)) {
            book.createSheet("Table").createRow(0).createCell(0).setCellValue("Report");
            book.write(output);
        }
        assertThrows(AttachmentInput.InvalidType.class,
                () -> DocumentText.extract(file, AttachmentFormat.XLS, Locale.US));
        assertTrue(DocumentText.extract(file, AttachmentFormat.XLSX, Locale.US).contains("Report"));
    }

    @Test public void spreadsheetSeparatesEmptyEncryptedAndCorruptWorkbooks() throws Exception {
        File empty = files.newFile("empty.xlsx");
        try (Workbook book = new XSSFWorkbook(); FileOutputStream output = new FileOutputStream(empty)) {
            book.write(output);
        }
        assertThrows(DocumentText.EmptyDocument.class,
                () -> DocumentText.extract(empty, AttachmentFormat.XLSX, Locale.US));

        // A compound (OLE2) file named .xlsx is treated as password protected, never parsed.
        File encrypted = files.newFile("encrypted.xlsx");
        try (Workbook book = new HSSFWorkbook(); FileOutputStream output = new FileOutputStream(encrypted)) {
            book.createSheet("Sheet").createRow(0).createCell(0).setCellValue("value");
            book.write(output);
        }
        assertThrows(org.apache.poi.EncryptedDocumentException.class,
                () -> DocumentText.extract(encrypted, AttachmentFormat.XLSX, Locale.US));

        File corrupt = files.newFile("corrupt.xlsx");
        try (FileOutputStream output = new FileOutputStream(corrupt)) {
            output.write("not a workbook".getBytes(StandardCharsets.UTF_8));
        }
        assertThrows(DocumentText.CorruptDocument.class,
                () -> DocumentText.extract(corrupt, AttachmentFormat.XLSX, Locale.US));
    }

    @Test public void csvExtractionRejectsInvalidEncodingAndAcceptsUtf16() throws Exception {
        File invalid = files.newFile("invalid.csv");
        try (FileOutputStream output = new FileOutputStream(invalid)) {
            output.write(new byte[]{'a', ',', (byte) 0xff});
        }
        assertThrows(DocumentText.UnsupportedEncoding.class,
                () -> DocumentText.extract(invalid, AttachmentFormat.CSV, Locale.ROOT));

        File utf16 = files.newFile("utf16.csv");
        try (FileOutputStream output = new FileOutputStream(utf16)) {
            output.write(new byte[]{(byte) 0xff, (byte) 0xfe});
            output.write("Ad;Değer\r\nBir;2\r\n".getBytes(StandardCharsets.UTF_16LE));
        }
        assertEquals("Ad | Değer\nBir | 2\n",
                DocumentText.extract(utf16, AttachmentFormat.CSV, Locale.ROOT));
    }

    @Test public void measureDenseCsvAndSpreadsheetAtTheirRowBudgets() throws Exception {
        File sheet = files.newFile("dense.xlsx");
        try (Workbook workbook = new XSSFWorkbook(); FileOutputStream out = new FileOutputStream(sheet)) {
            Sheet page = workbook.createSheet("Synthetic");
            for (int row = 0; row < DocumentText.MAX_ROWS; row++) {
                Row cells = page.createRow(row);
                for (int col = 0; col < 12; col++) cells.createCell(col).setCellValue(row * 12 + col);
            }
            workbook.write(out);
        }
        File csv = files.newFile("dense.csv");
        StringBuilder lines = new StringBuilder();
        for (int row = 0; row < DocumentText.MAX_ROWS; row++) {
            lines.append("2026-12-13,12,24,48,sample\n");
        }
        java.nio.file.Files.write(csv.toPath(), lines.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for (File sample : new File[]{csv, sheet}) {
            AttachmentFormat format = sample == csv ? AttachmentFormat.CSV : AttachmentFormat.XLSX;
            long[] elapsed = new long[5];
            for (int run = 0; run < elapsed.length; run++) {
                long start = System.nanoTime();
                String text = DocumentText.extract(sample, format, Locale.US);
                elapsed[run] = (System.nanoTime() - start) / 1_000_000;
                assertFalse(text.isEmpty());
                if (sample == sheet) assertTrue(text.endsWith(DocumentText.TRUNCATED));
            }
            java.util.Arrays.sort(elapsed);
            System.out.printf(Locale.ROOT, "CRUX_DOCUMENT_PROBE %s bytes=%d medianMs=%d maxMs=%d%n",
                    format, sample.length(), elapsed[2], elapsed[4]);
        }
    }

    @Test public void expiredCacheSweepOnlyRemovesOldStagedFiles() throws Exception {
        File directory = files.newFolder("cache");
        long now = System.currentTimeMillis();
        File oldStaged = new File(directory, "crux-old.txt");
        File newStaged = new File(directory, "crux-new.txt");
        File oldForeign = new File(directory, "photo-old.txt");
        assertTrue(oldStaged.createNewFile());
        assertTrue(newStaged.createNewFile());
        assertTrue(oldForeign.createNewFile());
        assertTrue(oldStaged.setLastModified(now - 48L * 60 * 60 * 1_000));
        assertTrue(oldForeign.setLastModified(now - 48L * 60 * 60 * 1_000));

        AttachmentInput.cleanDirectory(directory, now - 24L * 60 * 60 * 1_000);

        assertFalse(oldStaged.exists());
        assertTrue(newStaged.exists());
        assertTrue("User/provider files must not be swept", oldForeign.exists());
    }

    @Test public void archiveExpansionLimitsRejectOversizedEntries() throws Exception {
        File file = files.newFile("bomb.docx");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            byte[] chunk = new byte[1024 * 1024];
            for (int index = 0; index < 9; index++) zip.write(chunk);
            zip.closeEntry();
        }
        assertThrows(AttachmentInput.TooLarge.class,
                () -> DocumentText.extract(file, AttachmentFormat.DOCX, Locale.ROOT));
    }

    private static byte[] concat(byte[] first, byte[] second) {
        byte[] result = new byte[first.length + second.length];
        System.arraycopy(first, 0, result, 0, first.length);
        System.arraycopy(second, 0, result, first.length, second.length);
        return result;
    }

    private static ByteArrayInputStream ascii(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.US_ASCII));
    }
}
