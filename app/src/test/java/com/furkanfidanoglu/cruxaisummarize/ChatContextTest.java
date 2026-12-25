package com.furkanfidanoglu.cruxaisummarize;

import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;
import com.furkanfidanoglu.cruxaisummarize.data.model.ConversationMemory;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ChatContextTest {
    @Test public void audioFollowUpUsesOnlyTheLatestInMemoryExcerpt() {
        MessageModel audio = new MessageModel("audio", "user", "Question", "AUDIO", null);
        List<MessageModel> messages = new ArrayList<>(Arrays.asList(audio));
        List<Map<String,String>> payload = ChatContext.recent(messages);
        ChatContext.includeLatestExcerpt(payload, messages);
        assertTrue(payload.get(0).get("text").contains("audio unavailable"));
        audio.cacheExcerpt("private phrase" + repeated('a', 8100));
        payload = ChatContext.recent(messages);
        ChatContext.includeLatestExcerpt(payload, messages);
        assertTrue(payload.get(0).get("text").contains("private phrase"));
        assertEquals(8000, payload.get(0).get("text").length());
        assertFalse(ChatContext.historyText(audio).contains("private phrase"));
        messages.add(new MessageModel("next", "user", "Photo", "IMAGE", null));
        payload = ChatContext.recent(messages);
        ChatContext.includeLatestExcerpt(payload, messages);
        assertFalse(payload.get(0).get("text").contains("private phrase"));
    }

    @Test public void linkFollowUpKeepsQuotedCopyOutOfStoredHistory() {
        MessageModel link = new MessageModel("link", "user", "https://site.example/", "LINK", null);
        link.cacheExcerpt("Project Z" + repeated('x', 8100));
        List<MessageModel> messages = new ArrayList<>(Arrays.asList(link));
        List<Map<String,String>> payload = ChatContext.recent(messages);
        ChatContext.includeLatestExcerpt(payload, messages);
        assertTrue(payload.get(0).get("text").contains("Project Z"));
        assertEquals(8000, payload.get(0).get("text").length());
        assertFalse(ChatContext.historyText(link).contains("Project Z"));
        messages.add(new MessageModel("photo","user","photo","IMAGE",null));
        payload = ChatContext.recent(messages);
        ChatContext.includeLatestExcerpt(payload, messages);
        assertFalse(payload.toString().contains("Project Z"));
    }

    @Test public void historyTitleHandlesOldTruncatedBoldAndKeepsCode() {
        assertEquals("Kısaca: Sofra Art…", ChatContext.historyTitle("Kısaca: **Sofra Art…"));
        assertEquals("Özet ve not", ChatContext.historyTitle("**Özet** ve **not**"));
        assertEquals("`**kod**` 2 ** 3", ChatContext.historyTitle("`**kod**` 2 ** 3"));
        assertEquals("", ChatContext.historyTitle(null));
    }

    @Test public void recentDocumentsAreOnlyQuotedInTheFollowUpPayload() {
        List<MessageModel> messages = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            MessageModel file = new MessageModel("doc" + i, "user", "File " + i, "DOC", null);
            file.setFileName("Source" + i);
            file.setDocumentText("marker" + i + repeated('x', 7760) + "🌱" + repeated('z', 36000) + "end" + i);
            messages.add(file);
            if (i == 0) messages.add(message(1, "old reply"));
        }
        messages.add(message(1, "Shall I explain each separately?"));
        var history = ChatContext.recent(messages);
        var docs = ChatContext.documentTurn(messages);
        var request = ChatContext.withDocuments(history, docs, MessageModel::getDocumentText);
        assertEquals(3, docs.size());
        assertFalse(history.toString().contains("marker"));
        assertFalse(request.toString().contains("marker0"));
        for (int i=1; i<=3; i++) {
            assertTrue(request.toString().contains("marker"+i));
            assertTrue(request.toString().contains("end"+i));
        }
        assertEquals(history.get(history.size()-1), request.get(request.size()-1));
        int total = 0;
        for (var entry : request) {
            String text = entry.get("text");
            assertTrue(text.length() <= ChatContext.MAX_HISTORY_TEXT);
            assertFalse(Character.isHighSurrogate(text.charAt(text.length()-1)));
            total += text.length();
        }
        assertTrue(total <= ChatContext.MAX_HISTORY_TOTAL);
        assertTrue(request.size() <= ChatContext.MAX_HISTORY_ITEMS);
        messages.add(new MessageModel("id", "user", "photo", "IMAGE", null));
        assertTrue(ChatContext.documentTurn(messages).isEmpty());
        assertEquals("Başlık", ChatContext.historyTitle("### **Başlık**"));
    }

    @Test public void documentReaderTextIsNotConversationContext() {
        MessageModel m = new MessageModel("test", "user", "report.xlsx", "DOC", null);
        m.setFileName("report.xlsx");
        assertNull(m.getDocumentText());
        m.setDocumentText("private-cell-42");
        assertEquals("private-cell-42", m.getDocumentText());
        assertFalse(ChatContext.historyText(m).contains("private-cell"));
        assertFalse(ChatContext.recent(Arrays.asList(m)).toString().contains("private-cell"));
        m.setRole("model");
        assertNull(m.getDocumentText());
        m.setRole("user");
        m.setDocumentText(repeated('a', 45_001));
        assertNull(m.getDocumentText());
    }

    @Test
    public void truncationPreservesSurrogatePairsAndFinalQuestion() {
        assertEquals("A", ChatContext.clip("A🌱Z", 2));
        assertEquals("A🌱", ChatContext.clip("A🌱Z", 3));
        assertFalse(ChatContext.hasText(" \u00A0\u2002\u3000\uFEFF\n"));
        assertTrue(ChatContext.hasText("\u00A0 한"));
        String prefix = "BELGE:\n";
        String question = "\n\nYazar kim? 🌱";
        String prompt = ChatContext.prompt(prefix, repeated('ç', 54_000), question);
        assertTrue(prompt.startsWith(prefix));
        assertTrue(prompt.endsWith(question));
        assertEquals(ChatContext.MAX_PROMPT, prompt.length());
    }

    @Test
    public void recentContextPrefersNewestMessagesWithinBothLimits() {
        List<MessageModel> items = new ArrayList<>();
        for (int index = 0; index < 80; index++) items.add(message(index, "Message " + index));
        List<Map<String, String>> recent = ChatContext.recent(items);
        assertEquals(64, recent.size());
        assertEquals("Message 16", recent.get(0).get("text"));
        assertEquals("Message 79", recent.get(63).get("text"));
        for (int index = 0; index < 80; index++) items.get(index).setContent(index + repeated('x', 8_050));
        recent = ChatContext.recent(items);
        assertEquals(24, recent.size());
        assertTrue(recent.get(0).get("text").startsWith("56x"));
        assertEquals("model", recent.get(23).get("role"));
    }

    @Test
    public void legacyMessagesKeepDisplayedContentAndUseCanonicalContext() {
        MessageModel old = new MessageModel();
        old.setDocUrl("https://example.test/private");
        old.setFileName("report.pdf");
        old.normalizeLegacy("old-message");
        assertEquals("old-message", old.getId());
        assertEquals("user", old.getRole());
        assertEquals("[DOC: report.pdf]", ChatContext.historyText(old));
        old.setContextText("[DOC: report.pdf]\nWhat changed?");
        assertEquals("", old.getContent());
        assertEquals("[DOC: report.pdf]\nWhat changed?", ChatContext.recent(Arrays.asList(old)).get(0).get("text"));
        MessageModel answer = new MessageModel(null, "assistant", "Previous answer", null, null);
        answer.normalizeLegacy("answer");
        assertEquals("model", answer.getRole());
    }

    @Test
    public void reloadingHistoryMergesConcurrentMessagesById() {
        SessionManager session = SessionManager.getInstance();
        session.clearSession();
        try {
            session.setActiveChatId("previous");
            session.markSavedChat();
            MessageModel concurrent = message(2, "Most recent local result");
            session.addMessage(concurrent);
            session.mergeLoadedMessages(Arrays.asList(message(1, "Earlier"), message(2, "Snapshot copy")));
            assertEquals(2, session.getActiveMessages().size());
            assertSame(concurrent, session.getActiveMessages().get(1));
            assertTrue(session.isSavedChat());
            session.setActiveChatId("next");
            assertTrue(session.getActiveMessages().isEmpty());
            assertFalse(session.isSavedChat());
        } finally {
            session.clearSession();
        }
    }

    @Test
    public void olderConversationMemoryRefreshesAfterEightMessagesAndKeepsSourceModel() {
        List<MessageModel> items = new ArrayList<>();
        for (int index = 0; index < 71; index++) items.add(message(index, "Message " + index));
        assertNull(ConversationMemory.refresh(items, null));
        items.get(7).setModelVersion("fixture-model");
        items.add(message(71, "Message 71"));
        ConversationMemory first = ConversationMemory.refresh(items, null);
        assertEquals("7", first.getThroughMessageId());
        assertEquals("fixture-model", first.getModelVersion());
        assertFalse(first.getText().contains("Message 71"));
        for (int index = 72; index < 79; index++) items.add(message(index, "Message " + index));
        assertSame(first, ConversationMemory.refresh(items, first));
        items.add(message(79, "Message 79"));
        ConversationMemory next = ConversationMemory.refresh(items, first);
        assertEquals("15", next.getThroughMessageId());
        assertEquals("fixture-model", next.getModelVersion());
        first.setVersion("unrecognized");
        assertNotSame(first, ConversationMemory.refresh(items, first));
    }

    private static MessageModel message(int id, String text) {
        return new MessageModel(Integer.toString(id), id % 2 == 0 ? "user" : "model", text, "TEXT", null);
    }

    private static String repeated(char value, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, value);
        return new String(chars);
    }
}
