package com.furkanfidanoglu.cruxaisummarize.util.managers;

import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class AttachmentPayloadTest {
    @Test public void extractedDocumentsKeepTheirFormatWithoutTheirNameOrPath() {
        for (AttachmentFormat format : new AttachmentFormat[]{
                AttachmentFormat.CSV, AttachmentFormat.XLSX, AttachmentFormat.XLS, AttachmentFormat.DOCX}) {
            MessageModel item = new MessageModel();
            item.setFileName("private." + format.extension);
            String source = "Item | Count\nDelta | 11";
            Map<String, String> data = new ChatDelivery.Part(item, format, null, source).payload();
            assertEquals(format.extension, data.get("format"));
            assertEquals(source, data.get("text"));
            assertEquals(2, data.size());
            assertFalse(data.toString().contains("private"));
        }
    }

    @Test public void formatDoesNotConsumeSourceTextOrSplitEmoji() {
        String prefix = "x".repeat(ChatContext.MAX_PROMPT - 1);
        Map<String, String> data = new ChatDelivery.Part(new MessageModel(), AttachmentFormat.XLSX,
                null, prefix + "🌱").payload();
        assertEquals(prefix, data.get("text"));
        assertEquals("xlsx", data.get("format"));
    }
}
