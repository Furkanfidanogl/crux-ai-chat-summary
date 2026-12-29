package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Deterministic, bounded text extraction for documents that cannot be sent as-is.
 *
 * <p>All parsers share the same budgets: expanded archive bytes, paragraph/row/cell counts and a
 * single output character ceiling. When a budget is reached the output ends with an ellipsis so
 * callers and tests can distinguish a complete document from a truncated one.</p>
 */
public final class DocumentText {
    static final int MAX_ENTRIES = 256;
    static final long MAX_ENTRY_BYTES = 8L * 1024 * 1024;
    static final long MAX_EXPANDED_BYTES = 24L * 1024 * 1024;
    static final int MAX_TEXT = 45_000;
    static final int MAX_PARAGRAPHS = 750;
    static final int MAX_ROWS = 600;
    static final int MAX_CELLS = 6_000;
    static final int MAX_CSV_RECORD = 16_384;
    static final String TRUNCATED = "\u2026";

    static {
        ZipSecureFile.setMaxEntrySize(MAX_ENTRY_BYTES);
        ZipSecureFile.setMinInflateRatio(0.01);
    }

    private DocumentText() {}

    /** The document is structurally valid but has no readable text. */
    public static final class EmptyDocument extends IOException {}
    /** The document is malformed, truncated or not the format its name claims. */
    public static final class CorruptDocument extends IOException {}
    /** The text encoding cannot be decoded without guessing. */
    public static final class UnsupportedEncoding extends IOException {}

    public static String extract(File file, AttachmentFormat format, Locale locale)
            throws IOException {
        if (file == null || format == null) throw new AttachmentInput.InvalidType();
        String result;
        try {
            switch (format) {
                case DOCX:
                    checkZip(file, "word/document.xml");
                    result = docx(file);
                    break;
                case XLSX:
                    if (isCompoundFile(file)) throw new org.apache.poi.EncryptedDocumentException(
                            "Encrypted spreadsheet");
                    checkZip(file, "xl/workbook.xml");
                    result = tables(file, locale);
                    break;
                case XLS:
                    // Keep the binary workbook path separate from the bounded OOXML reader.
                    if (!isCompoundFile(file)) throw new AttachmentInput.InvalidType();
                    result = tables(file, locale);
                    break;
                case CSV:
                    try (InputStream input = new FileInputStream(file)) {
                        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                        AttachmentInput.copyBounded(input, bytes, AttachmentInput.MAX_TABLE_BYTES);
                        result = csv(decode(bytes.toByteArray()));
                    }
                    break;
                default:
                    throw new AttachmentInput.InvalidType();
            }
        } catch (AttachmentInput.TooLarge | AttachmentInput.InvalidType | EmptyDocument
                 | UnsupportedEncoding | InterruptedIOException e) {
            throw e;
        } catch (CharacterCodingException e) {
            throw new UnsupportedEncoding();
        } catch (org.apache.poi.EncryptedDocumentException e) {
            throw e;
        } catch (IOException | RuntimeException | LinkageError
                 | java.util.ServiceConfigurationError e) {
            // A missing optional reader must not strand the attachment queue.
            throw new CorruptDocument();
        }
        if (!ChatContext.hasText(result)) throw new EmptyDocument();
        return result;
    }

    private static boolean isCompoundFile(File file) throws IOException {
        try (InputStream input = new FileInputStream(file)) {
            return AttachmentFormat.XLS.matchesHeader(input);
        }
    }

    /**
     * Reads the complete ZIP once to enforce entry count, per-entry and total expansion limits
     * before any OOXML parser allocates memory. Uses the same limits as {@link ZipSecureFile}.
     */
    private static void checkZip(File file, String primary) throws IOException {
        try (InputStream header = new FileInputStream(file)) {
            byte[] signature = new byte[4];
            int read = header.read(signature);
            if (read != 4 || signature[0] != 'P' || signature[1] != 'K'
                    || signature[2] != 3 || signature[3] != 4) {
                throw new CorruptDocument();
            }
        }
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(file))) {
            byte[] buffer = new byte[16 * 1024];
            long total = 0;
            int entries = 0;
            boolean found = false;
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (++entries > MAX_ENTRIES) throw new AttachmentInput.TooLarge();
                if (entry.getMethod() != ZipEntry.STORED && entry.getMethod() != ZipEntry.DEFLATED) {
                    throw new AttachmentInput.InvalidType();
                }
                if (primary.equals(entry.getName())) found = true;
                long size = 0;
                for (int read; (read = zip.read(buffer)) != -1; ) {
                    interrupted();
                    size += read;
                    total += read;
                    if (size > MAX_ENTRY_BYTES || total > MAX_EXPANDED_BYTES) {
                        throw new AttachmentInput.TooLarge();
                    }
                }
            }
            if (!found) throw new AttachmentInput.InvalidType();
        }
    }

    private static String docx(File file) throws IOException {
        try (InputStream stream = new FileInputStream(file);
             XWPFDocument document = new XWPFDocument(stream)) {
            int tableCount = 0;
            for (IBodyElement item : document.getBodyElements()) {
                if (item instanceof XWPFTable) tableCount++;
            }

            StringBuilder text = new StringBuilder();
            boolean[] limited = {false};
            int paragraphs = 0;
            int rows = 0;
            int tableIndex = 0;
            for (IBodyElement item : document.getBodyElements()) {
                interrupted();
                if (text.length() >= MAX_TEXT || paragraphs >= MAX_PARAGRAPHS
                        || rows >= MAX_ROWS) {
                    limited[0] = true;
                    break;
                }
                if (item instanceof XWPFParagraph) {
                    XWPFParagraph paragraph = (XWPFParagraph) item;
                    // Numbered and bulleted paragraphs keep their original body position.
                    if (paragraph.getNumID() != null) append(text, "\u2022 ");
                    append(text, paragraph.getText());
                    append(text, "\n");
                    paragraphs++;
                } else if (item instanceof XWPFTable) {
                    tableIndex++;
                    if (tableCount > 1) {
                        append(text, "[Table ");
                        append(text, Integer.toString(tableIndex));
                        append(text, "]\n");
                    }
                    for (org.apache.poi.xwpf.usermodel.XWPFTableRow row
                            : ((XWPFTable) item).getRows()) {
                        interrupted();
                        if (rows >= MAX_ROWS || text.length() >= MAX_TEXT) {
                            limited[0] = true;
                            break;
                        }
                        rows++;
                        boolean first = true;
                        for (org.apache.poi.xwpf.usermodel.XWPFTableCell cell
                                : row.getTableCells()) {
                            if (!first) append(text, " | ");
                            append(text, singleLine(cell.getText()));
                            first = false;
                            if (text.length() >= MAX_TEXT) {
                                limited[0] = true;
                                break;
                            }
                        }
                        append(text, "\n");
                    }
                }
            }
            return finish(text, limited[0]);
        }
    }

    /** Keeps a table row on one logical line while preserving cell order and empty cells. */
    private static String singleLine(String value) {
        if (value == null) return "";
        return value.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
    }

    private static String tables(File file, Locale locale) throws IOException {
        try (Workbook workbook = WorkbookFactory.create(file, null, true)) {
            DataFormatter formatter = new DataFormatter(locale == null ? Locale.ROOT : locale);
            // Never evaluate formulas: only the cached result stored by the workbook is used.
            formatter.setUseCachedValuesForFormulaCells(true);

            StringBuilder text = new StringBuilder();
            boolean[] limited = {false};
            int rows = 0;
            int cells = 0;
            for (org.apache.poi.ss.usermodel.Sheet sheet : workbook) {
                if (rows >= MAX_ROWS || cells >= MAX_CELLS || text.length() >= MAX_TEXT) {
                    limited[0] = true;
                    break;
                }
                boolean started = false;
                for (Row row : sheet) {
                    interrupted();
                    if (rows >= MAX_ROWS || cells >= MAX_CELLS || text.length() >= MAX_TEXT) {
                        limited[0] = true;
                        break;
                    }
                    rows++;
                    StringBuilder line = new StringBuilder();
                    int lastColumn = -1;
                    for (Cell cell : row) {
                        if (cells >= MAX_CELLS || line.length() >= MAX_TEXT) {
                            limited[0] = true;
                            break;
                        }
                        cells++;
                        if (cell.getCellType() == CellType.BLANK) continue;
                        int column = cell.getColumnIndex();
                        if (lastColumn >= 0) append(line, " | ");
                        if (column > lastColumn + 1) {
                            append(line, "[" + (column + 1) + "] ");
                        }
                        append(line, cellText(cell, formatter));
                        lastColumn = column;
                        if (line.length() >= MAX_TEXT) limited[0] = true;
                    }
                    if (!ChatContext.hasText(line.toString())) continue;
                    if (!started) {
                        append(text, "\n[");
                        append(text, ChatContext.clip(sheet.getSheetName(), 120));
                        append(text, "]\n");
                        started = true;
                    }
                    append(text, line.toString());
                    append(text, "\n");
                }
            }
            return finish(text, limited[0]);
        }
    }

    /**
     * Uses a cached formula result when the workbook contains one. A formula without a cached
     * value is never calculated; it is rendered as a neutral marker instead of a misleading zero.
     */
    private static String cellText(Cell cell, DataFormatter formatter) {
        if (cell.getCellType() != CellType.FORMULA) return formatter.formatCellValue(cell);
        CellType cached = cell.getCachedFormulaResultType();
        if (cached == CellType.BLANK) return "";
        if (cached == CellType.ERROR) return formatter.formatCellValue(cell);
        if (cell instanceof XSSFCell && !((XSSFCell) cell).getCTCell().isSetV()) {
            return "[formula]";
        }
        return formatter.formatCellValue(cell);
    }

    static String decode(byte[] bytes) throws CharacterCodingException {
        if (bytes.length >= 4 && ((bytes[0] & 255) == 255 && (bytes[1] & 255) == 254
                && bytes[2] == 0 && bytes[3] == 0
                || bytes[0] == 0 && bytes[1] == 0
                && (bytes[2] & 255) == 254 && (bytes[3] & 255) == 255)) {
            throw new CharacterCodingException();
        }
        if (bytes.length >= 2 && (bytes[0] & 255) == 255 && (bytes[1] & 255) == 254) {
            return decodeUtf16(bytes, StandardCharsets.UTF_16LE, 2);
        }
        if (bytes.length >= 2 && (bytes[0] & 255) == 254 && (bytes[1] & 255) == 255) {
            return decodeUtf16(bytes, StandardCharsets.UTF_16BE, 2);
        }
        int start = bytes.length >= 3 && (bytes[0] & 255) == 239 && (bytes[1] & 255) == 187
                && (bytes[2] & 255) == 191 ? 3 : 0;
        return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, start, bytes.length - start)).toString();
    }

    private static String decodeUtf16(byte[] bytes, java.nio.charset.Charset charset, int offset)
            throws CharacterCodingException {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.length - offset)).toString();
    }

    /**
     * Fixed CSV policy: comma, semicolon or tab delimiter (detected from the first logical record),
     * RFC 4180 quoting with doubled quotes, CR/LF/CRLF record ends, and multi-line quoted fields
     * flattened to a space. A character after a closing quote or an unterminated quote is invalid.
     */
    static String csv(String csv) throws IOException {
        char separator = csvSeparator(csv);
        StringBuilder output = new StringBuilder();
        boolean[] limited = {false};
        int recordSize = 0;
        int rows = 0;
        int cells = 0;
        boolean hasContent = false;
        boolean quoted = false;
        boolean fieldStart = true;
        boolean closedQuote = false;
        for (int index = 0; index < csv.length(); index++) {
            if ((index & 1023) == 0) interrupted();
            char ch = csv.charAt(index);
            if (++recordSize > MAX_CSV_RECORD) throw new AttachmentInput.TooLarge();
            if (ch == '"' && (quoted || fieldStart)) {
                if (quoted && index + 1 < csv.length() && csv.charAt(index + 1) == '"') {
                    append(output, "\"");
                    index++;
                    recordSize++;
                } else {
                    quoted = !quoted;
                    closedQuote = !quoted;
                }
                fieldStart = false;
            } else if (!quoted && ch == separator) {
                if (++cells >= MAX_CELLS) {
                    limited[0] = true;
                    break;
                }
                append(output, " | ");
                fieldStart = true;
                closedQuote = false;
            } else if (ch == '\r' || ch == '\n') {
                if (ch == '\r' && index + 1 < csv.length() && csv.charAt(index + 1) == '\n') {
                    index++;
                }
                append(output, quoted ? " " : "\n");
                if (!quoted) {
                    if (++rows >= MAX_ROWS || cells >= MAX_CELLS
                            || output.length() >= MAX_TEXT) {
                        limited[0] = true;
                        break;
                    }
                    recordSize = 0;
                    fieldStart = true;
                    closedQuote = false;
                }
            } else {
                if (closedQuote || ch == 0 || ch == '"') throw new AttachmentInput.InvalidType();
                if (!Character.isWhitespace(ch) && !Character.isSpaceChar(ch)) hasContent = true;
                if (output.length() < MAX_TEXT) output.append(ch);
                else {
                    limited[0] = true;
                    break;
                }
                fieldStart = false;
            }
        }
        if (quoted) throw new AttachmentInput.InvalidType();
        return hasContent ? finish(output, limited[0]) : "";
    }

    private static char csvSeparator(String text) {
        int comma = 0;
        int semicolon = 0;
        int tabs = 0;
        boolean quoted = false;
        for (int i = 0; i < Math.min(text.length(), MAX_CSV_RECORD); i++) {
            char ch = text.charAt(i);
            if (ch == '"') quoted = !quoted;
            if (!quoted) {
                if (ch == '\n' || ch == '\r') break;
                if (ch == ',') comma++;
                else if (ch == ';') semicolon++;
                else if (ch == '\t') tabs++;
            }
        }
        if (tabs > comma && tabs > semicolon) return '\t';
        return semicolon > comma ? ';' : ',';
    }

    private static void append(StringBuilder output, String value) {
        output.append(ChatContext.clip(value, Math.max(0, MAX_TEXT - output.length())));
    }

    private static String finish(StringBuilder output, boolean limited) {
        boolean truncated = limited || output.length() >= MAX_TEXT;
        if (!truncated) return output.toString();
        int keep = MAX_TEXT - TRUNCATED.length();
        if (output.length() > keep) output.setLength(keep);
        if (output.length() > 0 && Character.isHighSurrogate(output.charAt(output.length() - 1))) {
            output.setLength(output.length() - 1);
        }
        output.append(TRUNCATED);
        return output.toString();
    }

    private static void interrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }
}
