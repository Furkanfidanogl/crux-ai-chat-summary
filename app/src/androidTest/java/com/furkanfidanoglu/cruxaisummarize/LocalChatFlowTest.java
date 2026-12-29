package com.furkanfidanoglu.cruxaisummarize;

import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.furkanfidanoglu.cruxaisummarize.util.managers.ProfilePhoto;
import com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.SummaryPreferences;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.storage.FirebaseStorage;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static com.google.android.gms.tasks.Tasks.await;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class LocalChatFlowTest {
    @Test
    public void starterTemplatesSendTheExistingLocalizedPrompts() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        await(auth.createUserWithEmailAndPassword(UUID.randomUUID() + "@example.test", "synthetic-password"),
                15, TimeUnit.SECONDS);
        SessionManager session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
        int[][] templates = {
                {R.id.templateCapabilities, R.string.msg_prompt_capabilities},
                {R.id.templateAudio, R.string.msg_prompt_audio},
                {R.id.templateWebsite, R.string.msg_prompt_website}
        };
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> activity.findViewById(R.id.templateCapabilities) != null);
            for (int[] template : templates) {
                screen.onActivity(activity -> {
                    activity.findViewById(R.id.btnNewChat).performClick();
                    View header = activity.findViewById(R.id.headerLayout);
                    View title = activity.findViewById(R.id.chatTitle);
                    assertEquals(header.getWidth(), title.getLeft() + title.getRight(), 1);
                    assertEquals(activity.getString(R.string.title_text_chat),
                            title.getContentDescription().toString());
                    EditText composer = activity.findViewById(R.id.etMessage);
                    composer.setText("draft");
                    assertEquals(View.GONE, activity.findViewById(R.id.chatTemplates).getVisibility());
                    composer.setText("");
                    View action = activity.findViewById(template[0]);
                    assertTrue(action.isShown());
                    assertTrue(action.performClick());
                    assertEquals(View.GONE, activity.findViewById(R.id.layoutEmptyState).getVisibility());
                });
                waitFor(screen, activity -> session.getActiveMessages().size() == 2);
                screen.onActivity(activity -> {
                    assertEquals(activity.getString(template[1]), session.getActiveMessages().get(0).getContent());
                    assertEquals("Local answer", session.getActiveMessages().get(1).getContent());
                });
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test
    public void pendingExchangeSurvivesRecreationAndSavesOnlyOnce() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String email = UUID.randomUUID() + "@example.test";
        String uid = await(auth.createUserWithEmailAndPassword(email, "synthetic-password"),
                15, TimeUnit.SECONDS).getUser().getUid();
        DocumentReference chat = db.collection("users").document(uid).collection("chats").document("legacy");
        Map<String, Object> preview = new HashMap<>();
        preview.put("role", "history");
        preview.put("content", "Earlier reply");
        preview.put("timestamp", Timestamp.now());
        await(chat.set(preview), 10, TimeUnit.SECONDS);
        Map<String, Object> old = new HashMap<>();
        old.put("role", "assistant");
        old.put("content", "Earlier reply");
        await(chat.collection("messages").document("old").set(old), 10, TimeUnit.SECONDS);

        SessionManager session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            session.clearSession();
            session.setActiveChatId("legacy");
            session.markSavedChat();
        });
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> activity.findViewById(R.id.btnSend).isEnabled());
            screen.onActivity(activity -> {
                assertEquals("model", session.getActiveMessages().get(0).getRole());
                EditText input = activity.findViewById(R.id.etMessage);
                input.setText(" \u00A0\u3000\n");
                activity.findViewById(R.id.btnSend).performClick();
                assertNull(session.delivery("legacy"));
                input.setText("First message");
                View send = activity.findViewById(R.id.btnSend);
                send.performClick();
                assertFalse(send.isEnabled());
                send.performClick();
            });
            screen.recreate();
            waitFor(screen, activity -> session.getActiveMessages().size() == 3);
            assertEquals(3, await(chat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());
            assertEquals("Local answer", await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS).getString("content"));
            screen.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.etMessage)).setText("Follow-up");
                activity.findViewById(R.id.btnSend).performClick();
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 5);
            assertEquals(5, await(chat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());

            screen.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.etMessage)).setText("Delayed reply");
                activity.findViewById(R.id.btnSend).performClick();
                activity.findViewById(R.id.btnNewChat).performClick();
                assertNotEquals("legacy", session.getActiveChatId());
                assertEquals(View.VISIBLE, activity.findViewById(R.id.layoutEmptyState).getVisibility());
            });
            waitFor(screen, activity -> session.delivery("legacy") == null);
            screen.onActivity(activity -> assertTrue(session.getActiveMessages().isEmpty()));
            assertEquals(7, await(chat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());

        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test
    public void reconnectSavesExistingReplyWithoutAnotherGeneration() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String uid = createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        String scenario = UUID.randomUUID().toString();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            String chatId = sessionId(screen, session);
            DocumentReference chat = db.collection("users").document(uid).collection("chats").document(chatId);
            assertFalse(await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
            screen.onActivity(activity -> sendText(activity, "Reconnect " + scenario));
            awaitFixture(scenario, "awaiting");

            assertEquals("offline", fixture(scenario, "disconnect"));
            await(db.disableNetwork(), 10, TimeUnit.SECONDS);
            assertEquals("released", fixture(scenario, "release"));
            waitFor(screen, activity -> {
                ChatDelivery delivery = session.delivery(chatId);
                return delivery != null && delivery.getReply() != null;
            }, true);
            screen.onActivity(activity -> {
                ChatDelivery delivery = session.delivery(chatId);
                assertTrue(delivery.getState() == ChatDelivery.State.SAVING
                        || delivery.getState() == ChatDelivery.State.SAVE_FAILED);
                assertEquals("Local answer", delivery.getReply().getContent());
                assertEquals(View.VISIBLE, activity.findViewById(R.id.chatStatus).getVisibility());
            });

            waitForState(screen, ChatDelivery.State.SAVE_FAILED);
            screen.onActivity(activity -> {
                assertEquals(View.VISIBLE, activity.findViewById(R.id.btnRetryChat).getVisibility());
                activity.findViewById(R.id.btnRetryChat).performClick();
            });
            assertEquals("online", fixture(scenario, "connect"));
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            waitFor(screen, activity -> {
                ChatDelivery delivery = session.delivery(chatId);
                return delivery == null || delivery.getState() == ChatDelivery.State.SAVE_FAILED;
            }, true);
            screen.onActivity(activity -> {
                if (session.delivery(chatId) != null) activity.findViewById(R.id.btnRetryChat).performClick();
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            assertEquals(2, await(chat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());
            assertEquals("Local answer", await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS).getString("content"));
            assertEquals("1", fixture(scenario, "calls"));
        } finally {
            fixture(scenario, "connect");
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test
    public void deletedConversationDoesNotAcceptALateReply() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String uid = createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        String scenario = UUID.randomUUID().toString();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            String newChatId = sessionId(screen, session);
            DocumentReference newChat = db.collection("users").document(uid).collection("chats").document(newChatId);
            screen.onActivity(activity -> sendText(activity, "First message"));
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            await(newChat.update("conversationMemory", java.util.Collections.singletonMap("text", "Old memory")),
                    10, TimeUnit.SECONDS);
            screen.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.etMessage)).setText("Delayed reply " + scenario);
                activity.findViewById(R.id.btnSend).performClick();
            });
            awaitFixture(scenario, "awaiting");
            Map<String, Object> deleted = new HashMap<>();
            deleted.put("deleting", true);
            await(newChat.set(deleted), 10, TimeUnit.SECONDS);
            assertEquals("released", fixture(scenario, "release"));
            waitForState(screen, com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery.State.CANCELED);
            assertEquals(2, await(newChat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());
            assertFalse(await(newChat.get(Source.SERVER), 10, TimeUnit.SECONDS).contains("timestamp"));
            assertFalse(await(newChat.get(Source.SERVER), 10, TimeUnit.SECONDS).contains("conversationMemory"));
        } finally {
            fixture(scenario, "release");
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test
    public void olderMemoryIsPersistedWithItsSourceModel() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String uid = createDemoAccount(auth);
        DocumentReference chat = db.collection("users").document(uid).collection("chats").document("long-history");
        com.google.firebase.firestore.WriteBatch seed = db.batch();
        seed.set(chat, java.util.Collections.singletonMap("timestamp", Timestamp.now()));
        for (int index = 0; index < 72; index++) {
            MessageModel message = new MessageModel("older-" + index, index % 2 == 0 ? "user" : "model",
                    "Older " + index, "TEXT", new Timestamp(1_700_000_000L + index, 0));
            message.setModelVersion("fixture-model");
            seed.set(chat.collection("messages").document(message.getId()), message);
        }
        await(seed.commit(), 10, TimeUnit.SECONDS);
        SessionManager session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            session.clearSession();
            session.setActiveChatId(chat.getId());
            session.markSavedChat();
        });
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> session.getActiveMessages().size() == 72);
            screen.onActivity(activity -> sendText(activity, "Long history"));
            waitFor(screen, activity -> session.getActiveMessages().size() == 74);
            com.google.firebase.firestore.DocumentSnapshot snapshot = await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS);
            assertEquals("older-7", snapshot.getString("conversationMemory.throughMessageId"));
            assertEquals("extractive-v1", snapshot.getString("conversationMemory.version"));
            assertEquals("fixture-model", snapshot.getString("conversationMemory.modelVersion"));
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void largeConversationLoadsNewestPageThenPrependsWithoutLosingLegacyRows() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String uid = createDemoAccount(auth);
        DocumentReference chat = db.document("users/" + uid + "/chats/paged-history");
        var seed = db.batch();
        seed.set(chat, java.util.Collections.singletonMap("timestamp", Timestamp.now()));
        for (int i = 0; i < 110; i++) {
            String id = String.format(java.util.Locale.ROOT, "row-%03d", i);
            // Identical timestamps across the page boundary require the document-ID tiebreaker.
            seed.set(chat.collection("messages").document(id),
                    new MessageModel(id, "model", "Synthetic row " + i, "TEXT", new Timestamp(1_700_000_000, 0)));
        }
        seed.set(chat.collection("messages").document("aaa-legacy"),
                java.util.Collections.singletonMap("content", "First undated legacy row"));
        seed.set(chat.collection("messages").document("zzz-legacy"),
                java.util.Collections.singletonMap("content", "Undated legacy row"));
        await(seed.commit(), 15, TimeUnit.SECONDS);
        verifyStoredMessagePages(chat.getId());
        SessionManager session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            session.clearSession();
            session.setActiveChatId(chat.getId());
            session.markSavedChat();
        });
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> session.getActiveMessages().size() == 96);
            screen.onActivity(activity -> {
                assertEquals("row-014", session.getActiveMessages().get(0).getId());
                assertEquals("row-109", session.getActiveMessages().get(95).getId());
            });
            screen.recreate();
            for (int expected = 110; expected <= 112; expected++) {
                waitFor(screen, activity -> {
                    android.view.View older = activity.findViewById(R.id.btnOlderMessages);
                    return older.isShown() && older.isEnabled();
                });
                screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.btnOlderMessages).performClick()));
                int targetCount = expected;
                waitFor(screen, activity -> session.getActiveMessages().size() == targetCount);
            }
            screen.onActivity(activity -> {
                var messages = session.getActiveMessages();
                assertEquals("zzz-legacy", messages.get(0).getId());
                assertEquals("aaa-legacy", messages.get(1).getId());
                for (int i = 0; i < 110; i++) {
                    assertEquals(String.format(java.util.Locale.ROOT, "row-%03d", i), messages.get(i + 2).getId());
                }
                assertNull(session.getOlderMessagesCursor());
            });
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    private static void verifyStoredMessagePages(String chatId) throws Exception {
        var manager = com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager.getInstance();
        com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager.MessageCursor cursor = null;
        int[] expectedSizes = {96, 14, 1, 1};
        for (int size : expectedSizes) {
            var completed = new com.google.android.gms.tasks.TaskCompletionSource<
                    com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager.MessageCursor>();
            var current = cursor;
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> manager.getMessages(chatId, current,
                    new com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager.MessagesCallback() {
                        @Override public void onSuccess(java.util.List<MessageModel> messages,
                                com.furkanfidanoglu.cruxaisummarize.data.model.ConversationMemory memory,
                                com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager.MessageCursor next) {
                            if (messages.size() == size) completed.setResult(next);
                            else completed.setException(new IllegalStateException("Wrong page size: " + messages.size()));
                        }

                        @Override public void onError(String error) {
                            completed.setException(new IllegalStateException(error));
                        }
                    }));
            cursor = await(completed.getTask(), 10, TimeUnit.SECONDS);
        }
        assertNull(cursor);
    }

    private static String createDemoAccount(FirebaseAuth auth) throws Exception {
        return await(auth.createUserWithEmailAndPassword(UUID.randomUUID() + "@example.test", "synthetic-password"),
                15, TimeUnit.SECONDS).getUser().getUid();
    }

    private static void sendText(HomeActivity activity, String text) {
        ((EditText) activity.findViewById(R.id.etMessage)).setText(text);
        activity.findViewById(R.id.btnSend).performClick();
    }

    private static void awaitFixture(String scenario, String expected) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 30_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            if (expected.equals(fixture(scenario, "status"))) return;
            SystemClock.sleep(75);
        }
        fail("Local Functions did not reach the controlled checkpoint: " + expected);
    }

    private static String fixture(String scenario, String action) throws Exception {
        java.net.HttpURLConnection connection = (java.net.HttpURLConnection)
                new java.net.URL("http://127.0.0.1:5001/fixture/" + scenario + "/" + action).openConnection();
        connection.setConnectTimeout(2_000);
        connection.setReadTimeout(2_000);
        connection.setRequestMethod("status".equals(action) || "calls".equals(action) ? "GET" : "POST");
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                connection.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
            return reader.readLine();
        } finally {
            connection.disconnect();
        }
    }

    @Test
    public void attachmentUsesScopedStorageMetadataAndPersists() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String uid = await(auth.createUserWithEmailAndPassword(UUID.randomUUID() + "@example.test", "synthetic-password"),
                15, TimeUnit.SECONDS).getUser().getUid();
        SessionManager session = SessionManager.getInstance();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            java.io.File attachment = java.io.File.createTempFile("local-crux-", ".txt",
                    InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
            try (java.io.OutputStream output = new java.io.FileOutputStream(attachment)) {
                output.write("Synthesized document data.".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            String attachmentChat = sessionId(screen, session);
            String attachmentMessage = UUID.randomUUID().toString();
            // Simulate another device spending the last credit after selection.
            assertEquals("empty", fixture(attachmentMessage, "usage-empty"));
            screen.onActivity(activity -> {
                MessageModel message = new MessageModel(attachmentMessage, "user", "fixture.txt", "DOC", Timestamp.now());
                message.setFileName("fixture.txt");
                message.setMediaSize(attachment.length());
                message.setMediaMime("text/plain");
                ChatDelivery delivery = new ChatDelivery(activity, auth.getCurrentUser(), attachmentChat, true,
                        message, java.util.Collections.emptyList(), "Summarize file", null,
                        attachment, AttachmentFormat.TEXT);
                assertTrue(session.register(delivery));
                delivery.start();
            });
            com.google.firebase.storage.StorageReference object = FirebaseStorage.getInstance(app).getReference()
                    .child("uploads/" + uid + "/" + attachmentChat + "/" + attachmentMessage + ".txt");
            try {
                waitForState(screen, ChatDelivery.State.FAILED);
                screen.onActivity(activity -> assertEquals(activity.getString(R.string.crux_no_file_credit),
                        session.delivery(attachmentChat).getError().toString()));
                assertTrue(attachment.exists());
                try {
                    await(object.getMetadata(), 10, TimeUnit.SECONDS);
                    fail("An upload reached Storage at zero credits");
                } catch (java.util.concurrent.ExecutionException expected) {
                    assertEquals(com.google.firebase.storage.StorageException.ERROR_OBJECT_NOT_FOUND,
                            ((com.google.firebase.storage.StorageException) expected.getCause()).getErrorCode());
                }
            } finally {
                fixture(attachmentMessage, "usage-online");
            }
            screen.onActivity(activity -> session.delivery(attachmentChat).retry());
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            assertFalse(attachment.exists());
            com.google.firebase.storage.StorageMetadata metadata = await(object.getMetadata(), 10, TimeUnit.SECONDS);
            assertEquals("text/plain", metadata.getContentType());
            assertEquals(attachmentChat, metadata.getCustomMetadata("chatId"));
            assertEquals(attachmentMessage, metadata.getCustomMetadata("messageId"));
            String storedUrl = await(db.collection("users").document(uid).collection("chats")
                    .document(attachmentChat).collection("messages").document(attachmentMessage).get(Source.SERVER),
                    10, TimeUnit.SECONDS).getString("docUrl");
            assertNotNull(storedUrl);
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void normalDocxReaderAllowsCaptureButPdfRemainsProtected() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            for (String name : new String[]{"sample.DOCX", "sample.pdf"}) {
                screen.onActivity(activity -> {
                    MessageModel file = new MessageModel("reader", "user", name, "DOC", Timestamp.now());
                    file.setFileName(name);
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentReader.open(
                            activity.findViewById(R.id.etMessage), file, null, "Synthetic preview");
                });
                androidx.test.espresso.Espresso.onView(
                        androidx.test.espresso.matcher.ViewMatchers.withText("Synthetic preview"))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check((view, error) -> {
                            if (error != null) throw error;
                            android.view.WindowManager.LayoutParams params =
                                    (android.view.WindowManager.LayoutParams) view.getRootView().getLayoutParams();
                            assertEquals(name.endsWith(".pdf"),
                                    (params.flags & android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0);
                        });
                androidx.test.espresso.Espresso.pressBack();
            }
        } finally {
            auth.signOut();
        }
    }

    @Test public void pendingDocumentRemainsReadableUntilDismissed() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        java.io.File file = com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.newPreview(
                InstrumentationRegistry.getInstrumentation().getTargetContext());
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                out.write("Visible before upload".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnNewChat).performClick();
                String chat = session.getActiveChatId();
                MessageModel doc = new MessageModel(UUID.randomUUID().toString(), "user", "pending.txt", "DOC", Timestamp.now());
                doc.setFileName("pending.txt");
                ChatDelivery delivery = new ChatDelivery(activity, auth.getCurrentUser(), chat, true,
                        doc, java.util.Collections.emptyList(), "Read", null, file, AttachmentFormat.TEXT);
                // Hold the upload before the first network request.
                assertTrue(session.register(delivery));
                com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentReader.open(
                        activity.findViewById(R.id.etMessage), doc, null, null);
                session.abandon(chat);
                assertTrue(file.isFile());
            });
            View[] root = new View[1];
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.isRoot())
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check((view, error) -> {
                        if (error != null) throw error;
                        root[0] = view;
                    });
            // The reader decodes on its own executor, outside Espresso's main-loop synchronization.
            waitFor(screen, activity -> {
                java.util.ArrayList<View> matches = new java.util.ArrayList<>();
                root[0].findViewsWithText(matches, "Visible before upload", View.FIND_VIEWS_WITH_TEXT);
                return matches.size() == 1 && matches.get(0).isShown();
            });
            androidx.test.espresso.Espresso.pressBack();
            waitFor(screen, activity -> !file.exists());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
            file.delete();
        }
    }

    @Test public void mixedDocumentsSurviveShortFollowUp() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        java.io.File staged = java.io.File.createTempFile("mixed-", ".pdf",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            android.graphics.pdf.PdfDocument pdf = new android.graphics.pdf.PdfDocument();
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(staged)) {
                var page = pdf.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(400, 400, 1).create());
                android.graphics.Paint ink = new android.graphics.Paint();
                ink.setTextSize(18);
                page.getCanvas().drawText("PDFMARKER", 20, 50, ink);
                pdf.finishPage(page);
                pdf.writeTo(out);
            } finally { pdf.close(); }
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            String chat = sessionId(screen, session);
            screen.onActivity(activity -> {
                java.util.List<ChatDelivery.Part> parts = new java.util.ArrayList<>();
                for (String marker : new String[]{null, "ALPHAMARKER", "BETAMARKER"}) {
                    AttachmentFormat format = marker == null ? AttachmentFormat.PDF : AttachmentFormat.DOCX;
                    String name = marker == null ? "source.pdf" : "source.docx";
                    MessageModel item = new MessageModel(UUID.randomUUID().toString(), "user", name, "DOC", Timestamp.now());
                    item.setFileName(name);
                    item.setMediaMime(format.mime);
                    item.setDocumentText(marker);
                    parts.add(new ChatDelivery.Part(item, format, marker == null ? staged : null, marker));
                }
                ChatDelivery delivery = new ChatDelivery(activity, auth.getCurrentUser(), chat, true,
                        parts.get(0).item, java.util.Collections.emptyList(), "Mixed sources", null, staged, AttachmentFormat.PDF);
                delivery.setBatch(parts);
                assertTrue(session.register(delivery));
                delivery.start();
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 4);
            screen.onActivity(activity -> sendText(activity, "Evet"));
            waitFor(screen, activity -> session.getActiveMessages().size() == 6);
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
            staged.delete();
        }
    }

    @Test public void retryUsesSameStagedFileAndMessage() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        java.io.File staged = java.io.File.createTempFile("local-retry-", ".txt",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            String chat = sessionId(screen, session);
            String id = UUID.randomUUID().toString();
            screen.onActivity(activity -> {
                MessageModel message = new MessageModel(id, "user", "fixture.txt", "DOC", Timestamp.now());
                ChatDelivery delivery = new ChatDelivery(activity, auth.getCurrentUser(), chat, true,
                        message, java.util.Collections.emptyList(), "Summarize file", null, staged, AttachmentFormat.TEXT);
                assertTrue(session.register(delivery));
                delivery.start();
            });
            waitForState(screen, ChatDelivery.State.FAILED);
            DesignSystemTest.capture("delivery-notice");
            screen.onActivity(activity -> {
                View retry = activity.findViewById(R.id.btnRetryChat);
                View dismiss = activity.findViewById(R.id.btnCancelChat);
                assertEquals(View.VISIBLE, dismiss.getVisibility());
                assertEquals(retry.getTop(), dismiss.getTop(), 2);
                assertTrue(retry.getLeft() >= dismiss.getRight() || dismiss.getLeft() >= retry.getRight());
            });
            assertTrue(staged.exists());
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(staged)) {
                out.write("synthetic".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            screen.onActivity(activity -> {
                assertEquals(View.VISIBLE, activity.findViewById(R.id.btnRetryChat).getVisibility());
                activity.findViewById(R.id.btnRetryChat).performClick();
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            assertFalse(staged.exists());
            DocumentReference ref = FirebaseFirestore.getInstance(app).document("users/" + uid + "/chats/" + chat);
            assertEquals(2, await(ref.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());
            assertTrue(await(ref.collection("messages").document(id).get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
            staged.delete();
        }
    }

    private static void systemBack() throws java.io.IOException {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("gestureBack"))) {
            androidx.test.espresso.Espresso.pressBack();
            return;
        }
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var metrics = instrumentation.getTargetContext().getResources().getDisplayMetrics();
        int y = metrics.heightPixels / 2;
        String command = "input swipe 1 " + y + " " + metrics.widthPixels / 2 + " " + y + " 260";
        try (var stream = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.getUiAutomation().executeShellCommand(command))) {
            while (stream.read() != -1) { /* wait for dispatch */ }
        }
    }

    @Test public void scrollingAndBackKeepTheirOwnChatBehavior() throws java.io.IOException {
        SessionManager session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                for (int i = 0; i < 32; i++) {
                    session.addMessage(new MessageModel("back-" + i, "model",
                            "Synthetic response ".repeat(10), "TEXT", Timestamp.now()));
                }
                session.changed(session.getActiveChatId());
            });
            var chat = androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withId(R.id.chatRecyclerView));
            chat.perform(androidx.test.espresso.action.ViewActions.swipeDown());
            screen.onActivity(activity -> {
                assertEquals(32, session.getActiveMessages().size());
                activity.findViewById(R.id.btnAttach).performClick();
                assertTrue(activity.findViewById(R.id.layoutAttachments).isShown());
            });
            waitFor(screen, activity -> activity.hasWindowFocus()
                    && activity.findViewById(R.id.layoutAttachments).getHeight() > 0
                    && !androidx.core.view.ViewCompat.getRootWindowInsets(activity.findViewById(R.id.main))
                            .isVisible(androidx.core.view.WindowInsetsCompat.Type.ime()));
            systemBack();
            waitFor(screen, activity -> !activity.findViewById(R.id.layoutAttachments).isShown());
            screen.onActivity(activity -> {
                assertFalse(activity.findViewById(R.id.layoutAttachments).isShown());
                assertEquals(32, session.getActiveMessages().size());
            });
            systemBack();
            waitFor(screen, activity -> session.getActiveMessages().isEmpty());
            screen.onActivity(activity -> {
                assertTrue(session.getActiveMessages().isEmpty());
                assertTrue(activity.findViewById(R.id.layoutEmptyState).isShown());
            });
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
        }
    }

    @Test public void uncachedOfflineHistoryOffersRetryAndRecovers() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        String uid = createDemoAccount(auth);
        DocumentReference chat = db.document("users/" + uid + "/chats/offline-history");
        await(chat.set(java.util.Map.of("timestamp", Timestamp.now(), "title", "Synthetic offline history")),
                10, TimeUnit.SECONDS);
        await(db.disableNetwork(), 10, TimeUnit.SECONDS);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> ((androidx.navigation.fragment.NavHostFragment)
                    activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment))
                    .getNavController().navigate(R.id.nav_history));
            waitFor(screen, activity -> {
                android.widget.TextView status = activity.findViewById(R.id.historyStatus);
                return status != null && status.isShown() && status.isEnabled()
                        && activity.getString(R.string.crux_history_list_load_failed).contentEquals(status.getText());
            });
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.historyStatus).performClick()));
            waitFor(screen, activity -> {
                androidx.recyclerview.widget.RecyclerView history = activity.findViewById(R.id.rvHistory);
                return history != null && history.getChildCount() == 1;
            });
        } finally {
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            auth.signOut();
        }
    }

    @Test public void premiumRefreshNeverShowsPurchaseControls() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        String scenario = UUID.randomUUID().toString();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            fixture(scenario, "usage-premium");
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.plans));
            waitFor(screen, activity -> {
                android.widget.TextView status = activity.findViewById(R.id.tvUsage);
                return status != null && activity.getString(R.string.crux_plan_usage,
                        activity.getString(R.string.label_plan_premium), 29, 30).contentEquals(status.getText());
            });
            for (int i = 0; i < 2; i++) {
                screen.onActivity(activity -> {
                    assertTrue(activity.findViewById(R.id.tvUsage).performClick());
                    assertEquals(View.GONE, activity.findViewById(R.id.btnUpgrade).getVisibility());
                    assertEquals(View.GONE, activity.findViewById(R.id.tvPrice).getVisibility());
                });
                waitFor(screen, activity -> activity.getString(R.string.crux_plan_usage,
                        activity.getString(R.string.label_plan_premium), 29, 30)
                        .contentEquals(activity.<android.widget.TextView>findViewById(R.id.tvUsage).getText()));
                screen.onActivity(activity -> {
                    assertEquals(View.GONE, activity.findViewById(R.id.btnUpgrade).getVisibility());
                    assertEquals(View.GONE, activity.findViewById(R.id.tvPrice).getVisibility());
                });
            }
            fixture(scenario, "usage-online");
            screen.onActivity(activity -> activity.findViewById(R.id.tvUsage).performClick());
            waitFor(screen, activity -> activity.findViewById(R.id.btnUpgrade).getVisibility() == View.VISIBLE
                    && activity.findViewById(R.id.tvPrice).getVisibility() == View.VISIBLE);
        } finally {
            fixture(scenario, "usage-online");
            auth.signOut();
        }
    }

    @Test public void plansAndProfileRecoverFromAnOfflineRequest() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        // Always exercise offline recovery with the local backend. Changing the whole device's
        // radios is an additional opt-in check, never a requirement on a shared phone.
        boolean airplane = "true".equals(InstrumentationRegistry.getArguments().getString("airplaneProbe"));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        createDemoAccount(auth);
        String scenario = UUID.randomUUID().toString();
        fixture(scenario, "usage-offline");
        boolean switchRadios = airplane && android.provider.Settings.Global.getInt(
                InstrumentationRegistry.getInstrumentation().getTargetContext().getContentResolver(),
                android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) == 0;
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            await(db.disableNetwork(), 10, TimeUnit.SECONDS);
            var automation = instrumentation.getUiAutomation();
            if (switchRadios) try (var shell = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    automation.executeShellCommand("cmd connectivity airplane-mode enable"))) {
                shell.readAllBytes();
            }
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> {
                android.widget.TextView status = activity.findViewById(R.id.photoStatus);
                return status != null && status.isShown()
                        && activity.getString(R.string.crux_photo_load_failed).contentEquals(status.getText());
            });
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            screen.onActivity(activity -> activity.findViewById(R.id.photoStatus).performClick());
            waitFor(screen, activity -> !activity.findViewById(R.id.photoStatus).isShown());
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.plans));
            waitFor(screen, activity -> {
                android.widget.TextView status = activity.findViewById(R.id.tvUsage);
                return status != null && activity.getString(R.string.crux_usage_unavailable)
                        .contentEquals(status.getText());
            });
            fixture(scenario, "usage-online");
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.tvUsage).performClick()));
            waitFor(screen, activity -> {
                android.widget.TextView status = activity.findViewById(R.id.tvUsage);
                return status != null && activity.getString(R.string.crux_plan_usage,
                        activity.getString(R.string.label_plan_free), 10, 10).contentEquals(status.getText());
            });
        } finally {
            if (switchRadios) try (var shell = new android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation
                    .getUiAutomation().executeShellCommand("cmd connectivity airplane-mode disable"))) {
                shell.readAllBytes();
            }
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            auth.signOut();
            fixture(scenario, "usage-online");
        }
    }

    private static void navigateForOfflineProbe(HomeActivity activity, int destination) {
        ((androidx.navigation.fragment.NavHostFragment) activity.getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment)).getNavController().navigate(destination);
    }

    @Test public void avatarPersistsAfterSignOutAndIsPrivate() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        var app = configureLocalFirebase();
        var auth = FirebaseAuth.getInstance(app);
        var uid = createDemoAccount(auth);
        var owner = auth.getCurrentUser();
        String email = owner.getEmail();
        var photo = FirebaseFirestore.getInstance(app).document("users/" + uid + "/private/avatar");
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var file = new java.io.File(SyntheticAttachmentProvider.directory(context), "avatar-private.jpg");
        try {
            var sample = android.graphics.Bitmap.createBitmap(320, 320, android.graphics.Bitmap.Config.ARGB_8888);
            sample.eraseColor(0xff453872);
            try (var stream = new java.io.FileOutputStream(file)) {
                assertTrue(sample.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, stream));
            } finally {
                sample.recycle();
            }
            var uri = SyntheticAttachmentProvider.fileUri(file.getName(), file.getName(), Long.toString(file.length()));
            byte[] jpeg = await(ProfilePhoto.save(context, owner, uri), 15, TimeUnit.SECONDS);
            assertArrayEquals(jpeg, await(photo.get(Source.SERVER), 10, TimeUnit.SECONDS).getBlob("jpeg").toBytes());
            auth.signOut();
            createDemoAccount(auth);
            assertNull(await(ProfilePhoto.load(owner), 10, TimeUnit.SECONDS));
            try {
                await(photo.get(Source.SERVER), 10, TimeUnit.SECONDS);
                fail("A second account must not read the avatar");
            } catch (java.util.concurrent.ExecutionException denied) {
                var error = (com.google.firebase.firestore.FirebaseFirestoreException) denied.getCause();
                assertEquals(com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED, error.getCode());
            }
            auth.signOut();
            var restored = await(auth.signInWithEmailAndPassword(email, "synthetic-password"),
                    15, TimeUnit.SECONDS).getUser();
            assertArrayEquals(jpeg, await(ProfilePhoto.load(restored), 10, TimeUnit.SECONDS));
            try (var screen = ActivityScenario.launch(HomeActivity.class)) {
                screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
                waitFor(screen, activity -> {
                    android.widget.ImageView image = activity.findViewById(R.id.imgProfile);
                    return image != null && image.getPaddingLeft() == 0 && image.getImageTintList() == null;
                });
            }
            await(ProfilePhoto.remove(restored), 10, TimeUnit.SECONDS);
            assertFalse(await(photo.get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
        } finally {
            auth.signOut();
            file.delete();
        }
    }

    @Test public void cancellingPhotoPickerKeepsExistingPhotoWithoutAnExtraConsentDialog() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        var photo = FirebaseFirestore.getInstance(app).document("users/" + uid + "/private/avatar");
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var contract = new androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia();
        var request = new androidx.activity.result.PickVisualMediaRequest.Builder()
                .setMediaType(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build();
        var intent = contract.createIntent(instrumentation.getTargetContext(), request);
        var filter = new android.content.IntentFilter(intent.getAction());
        if (intent.getType() != null) filter.addDataType(intent.getType());
        if (intent.getCategories() != null) {
            for (String category : intent.getCategories()) filter.addCategory(category);
        }
        var monitor = instrumentation.addMonitor(filter,
                new android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null), true);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> activity.findViewById(R.id.photoAction) != null
                    && activity.findViewById(R.id.photoAction).isEnabled());
            screen.onActivity(activity -> activity.findViewById(R.id.photoAction).performClick());
            instrumentation.waitForIdleSync();
            assertEquals(1, monitor.getHits());
            assertFalse(await(photo.get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
            var bitmap = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888);
            var buffer = new java.io.ByteArrayOutputStream();
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, buffer));
            bitmap.recycle();
            var data = com.google.firebase.firestore.Blob.fromBytes(buffer.toByteArray());
            await(photo.set(java.util.Map.of("jpeg", data)), 10, TimeUnit.SECONDS);
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_text));
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> {
                android.widget.ImageView image = activity.findViewById(R.id.imgProfile);
                return image != null && image.getPaddingLeft() == 0 && image.getImageTintList() == null;
            });
            screen.onActivity(activity -> activity.findViewById(R.id.photoAction).performClick());
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(R.string.crux_photo_choose))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            instrumentation.waitForIdleSync();
            assertEquals(2, monitor.getHits());
            assertEquals(data, await(photo.get(Source.SERVER), 10, TimeUnit.SECONDS).getBlob("jpeg"));
        } finally {
            instrumentation.removeMonitor(monitor);
            auth.signOut();
        }
    }

    @Test public void settingsDialogLocaleMatrix() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("dialogMatrix")));
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var prefs = context.getSharedPreferences("Settings", android.content.Context.MODE_PRIVATE);
        String prior = prefs.getString("My_Lang", null);
        try {
            for (String language : new String[]{"tr", "en", "de", "es", "fr", "ko"}) {
                prefs.edit().putString("My_Lang", language).commit();
                profilePhotoAndSummaryDialogsHaveDeliberateInitialFocus();
            }
        } finally {
            prefs.edit().putString("My_Lang", prior).commit();
        }
    }

    @Test public void profilePhotoAndSummaryDialogsHaveDeliberateInitialFocus() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> activity.findViewById(R.id.photoAction) != null);
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.photoAction).isShown()));
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.summaryPreferences).performClick()));
            var root = androidx.test.espresso.matcher.RootMatchers.isDialog();
            for (int id : new int[]{R.string.crux_summary_detailed, R.string.crux_summary_bullets}) {
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(id))
                        .inRoot(root).perform(androidx.test.espresso.action.ViewActions.click())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isChecked()));
            }
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button1))
                    .inRoot(root).perform(androidx.test.espresso.action.ViewActions.click());
            screen.onActivity(activity -> {
                var saved = com.furkanfidanoglu.cruxaisummarize.util.helpers.SummaryPreferences.read(activity, uid);
                assertEquals(2, saved.length);
                assertEquals(1, saved.format);
            });
            screen.onActivity(activity -> activity.findViewById(R.id.btnHelpSupport).performClick());
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button2))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog()).check((view, error) -> {
                        if (error != null) throw error;
                        assertTrue(view.isShown() && view.isFocused());
                        assertEquals(view.getContext().getString(R.string.crux_close),
                                view.getContentDescription().toString());
                    }).perform(androidx.test.espresso.action.ViewActions.click());
            android.graphics.Bitmap avatar = android.graphics.Bitmap.createBitmap(8, 8,
                    android.graphics.Bitmap.Config.ARGB_8888);
            byte[] photo;
            try (var output = new java.io.ByteArrayOutputStream()) {
                assertTrue(avatar.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, output));
                photo = output.toByteArray();
            } finally {
                avatar.recycle();
            }
            await(FirebaseFirestore.getInstance(app).document("users/" + uid + "/private/avatar")
                    .set(java.util.Map.of("jpeg", com.google.firebase.firestore.Blob.fromBytes(photo))),
                    10, TimeUnit.SECONDS);
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_text));
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> {
                android.widget.ImageView image = activity.findViewById(R.id.imgProfile);
                return image != null && image.getImageTintList() == null && image.getPaddingLeft() == 0;
            });
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.photoAction).performClick()));
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers
                    .withText(R.string.crux_photo_remove)).inRoot(root).check((view, error) -> {
                if (error != null) throw error;
                assertTrue(view.isClickable() && !view.isFocused());
            });
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers
                    .withId(android.R.id.button2)).inRoot(root).check((view, error) -> {
                if (error != null) throw error;
                assertTrue("Photo sheet starts on close", view.isShown() && view.isFocused());
            }).perform(androidx.test.espresso.action.ViewActions.click());
        } finally {
            auth.signOut();
        }
    }

    @Test public void temporaryChatDropsDelayedResponseAfterNewChat() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        String scenario = UUID.randomUUID().toString();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(session::beginTemporary);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            String id = sessionId(screen, session);
            var current = new java.util.concurrent.atomic.AtomicReference<HomeActivity>();
            screen.onActivity(activity -> {
                current.set(activity);
                sendText(activity, "Delayed reply " + scenario);
            });
            awaitFixture(scenario, "awaiting");
            // ActivityScenario waits for idle, but the fixture is intentionally holding the active RPC.
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                HomeActivity activity = current.get();
                activity.findViewById(R.id.btnNewChat).performClick();
                assertFalse(session.isTemporary());
                assertNull(session.delivery(id));
                assertEquals(0, activity.getWindow().getAttributes().flags
                        & android.view.WindowManager.LayoutParams.FLAG_SECURE);
                assertTrue(session.getActiveMessages().isEmpty());
                assertTrue(activity.findViewById(R.id.btnAttach).isShown());
            });
            assertEquals("released", fixture(scenario, "release"));
            screen.onActivity(activity -> sendText(activity, "Regular chat"));
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            assertEquals("Regular chat", session.getActiveMessages().get(0).getContent());
            var chats = FirebaseFirestore.getInstance(app).collection("users/" + uid + "/chats");
            assertEquals(1, await(chats.get(Source.SERVER), 10, TimeUnit.SECONDS).size());
            assertFalse(await(chats.document(id).get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
            assertTrue(await(chats.document(id).collection("messages").get(Source.SERVER),
                    10, TimeUnit.SECONDS).isEmpty());
        } finally {
            fixture(scenario, "release");
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void temporaryChatNeverWritesAnExchangeAndResetsOnBackground() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        var session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> activity.hasWindowFocus() && activity.findViewById(R.id.conversationArt).isShown());
            screen.onActivity(activity -> activity.findViewById(R.id.btnAttach).performClick());
            var target = androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.conversationArt));
            // Opening attachments shortens the welcome scroll area on compact screens.
            // Bring the actual card into view before testing the outside tap.
            waitFor(screen, activity -> {
                android.view.ViewGroup welcome = activity.findViewById(R.id.layoutEmptyState);
                if (welcome.isLayoutRequested() || welcome.getHeight() == 0) return false;
                welcome.scrollTo(0, welcome.getChildAt(0).getHeight());
                android.view.View card = activity.findViewById(R.id.conversationArt);
                android.graphics.Rect visible = new android.graphics.Rect();
                return card.getGlobalVisibleRect(visible) && visible.height() == card.getHeight();
            });
            target.perform(androidx.test.espresso.action.ViewActions.click());
            screen.onActivity(activity -> {
                assertFalse(activity.findViewById(R.id.layoutAttachments).isShown());
                assertTrue(activity.hasWindowFocus());
            });
            target.perform(androidx.test.espresso.action.ViewActions.click());
            assertFalse(session.isTemporary());
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button1))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            screen.onActivity(activity -> {
                assertTrue(session.isTemporary());
                assertFalse(activity.findViewById(R.id.btnAttach).isShown());
                assertFalse(activity.findViewById(R.id.chatTemplates).isShown());
                assertTrue((activity.getWindow().getAttributes().flags
                        & android.view.WindowManager.LayoutParams.FLAG_SECURE) != 0);
                EditText field = activity.findViewById(R.id.etMessage);
                assertFalse(field.isSaveEnabled());
                field.setText("Temporary synthetic input");
                activity.findViewById(R.id.btnSend).performClick();
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            assertTrue(await(FirebaseFirestore.getInstance(app).collection("users/" + uid + "/chats")
                    .get(Source.SERVER), 10, TimeUnit.SECONDS).isEmpty());
            screen.moveToState(androidx.lifecycle.Lifecycle.State.CREATED);
            assertFalse(session.isTemporary());
            assertTrue(session.getActiveMessages().isEmpty());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void summaryChoicesPersistPerAccountAndResetAfterClear() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String owner = UUID.randomUUID().toString();
        String other = UUID.randomUUID().toString();
        try {
            new SummaryPreferences(0, 1).save(context, owner);
            assertEquals("short", SummaryPreferences.read(context, owner).forRequest().get("length"));
            assertEquals("bullets", SummaryPreferences.read(context, owner).forRequest().get("format"));
            assertEquals("balanced", SummaryPreferences.read(context, other).forRequest().get("length"));
            assertEquals("paragraph", SummaryPreferences.read(context, other).forRequest().get("format"));
        } finally {
            SummaryPreferences.clear(context, owner);
        }
        assertEquals(SummaryPreferences.read(context, other).forRequest(),
                SummaryPreferences.read(context, owner).forRequest());
    }

    @Test public void offlineNoteAllowsTypingAndRetriesBeforeSaving() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        var app = configureLocalFirebase();
        var auth = FirebaseAuth.getInstance(app);
        var db = FirebaseFirestore.getInstance(app);
        String uid = createDemoAccount(auth);
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            await(db.disableNetwork(), 10, TimeUnit.SECONDS);
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> activity.findViewById(R.id.memoryAction) != null);
            screen.onActivity(activity -> activity.findViewById(R.id.memoryAction).performClick());
            var input = androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withId(R.id.memoryNote));
            input.perform(androidx.test.espresso.action.ViewActions.replaceText("Local draft"),
                    androidx.test.espresso.action.ViewActions.closeSoftKeyboard());
            var action = androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button1));
            waitForDialogAction(action, R.string.crux_chat_retry);
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            action.perform(androidx.test.espresso.action.ViewActions.click());
            waitForDialogAction(action, R.string.crux_memory_save);
            input.check(androidx.test.espresso.assertion.ViewAssertions.matches(
                    androidx.test.espresso.matcher.ViewMatchers.withText("Local draft")));
            var document = db.document("users/" + uid + "/private/context");
            assertFalse(await(document.get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
            action.perform(androidx.test.espresso.action.ViewActions.click());
            await(db.waitForPendingWrites(), 10, TimeUnit.SECONDS);
            assertEquals("Local draft", await(document.get(Source.SERVER), 10, TimeUnit.SECONDS).getString("note"));
        } finally {
            await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            auth.signOut();
        }
    }

    private static void waitForDialogAction(androidx.test.espresso.ViewInteraction action, int text) {
        boolean[] ready = {false};
        long limit = SystemClock.elapsedRealtime() + 8000;
        do {
            action.check((view, error) -> {
                if (error != null) throw error;
                ready[0] = view.isEnabled() && view.getResources().getString(text)
                        .contentEquals(((android.widget.TextView) view).getText());
            });
            if (ready[0]) return;
            SystemClock.sleep(80);
        } while (SystemClock.elapsedRealtime() < limit);
        fail("Memory action not available");
    }

    @Test public void profileNoteSavesReloadsAndClears() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        DocumentReference doc = FirebaseFirestore.getInstance(app).document("users/" + uid + "/private/context");
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_profile));
            waitFor(screen, activity -> activity.findViewById(R.id.memoryAction) != null);
            for (String value : new String[]{"Synthetic note", ""}) {
                screen.onActivity(activity -> activity.findViewById(R.id.memoryAction).performClick());
                var input = androidx.test.espresso.Espresso.onView(
                        androidx.test.espresso.matcher.ViewMatchers.withId(R.id.memoryNote))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog());
                boolean[] ready = {false};
                long deadline = SystemClock.uptimeMillis() + 6000;
                do {
                    input.check((view, error) -> {
                        if (error != null) throw error;
                        ready[0] = view.isEnabled() && view.getRootView().findViewById(android.R.id.button1).isEnabled();
                    });
                    if (!ready[0]) SystemClock.sleep(50);
                } while (!ready[0] && SystemClock.uptimeMillis() < deadline);
                assertTrue(ready[0]);
                input.check(androidx.test.espresso.assertion.ViewAssertions.matches(
                        androidx.test.espresso.matcher.ViewMatchers.withText(value.isEmpty() ? "Synthetic note" : "")));
                input.perform(androidx.test.espresso.action.ViewActions.replaceText(value),
                        androidx.test.espresso.action.ViewActions.closeSoftKeyboard());
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button1))
                        .perform(androidx.test.espresso.action.ViewActions.click());
                await(FirebaseFirestore.getInstance(app).waitForPendingWrites(), 10, TimeUnit.SECONDS);
                var result = await(doc.get(Source.SERVER), 10, TimeUnit.SECONDS);
                assertEquals(value.isEmpty() ? null : value, result.getString("note"));
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.memoryAction))
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isEnabled()));
            }
        } finally {
            auth.signOut();
        }
    }

    @Test public void audioDialogStartsOnCancelAfterCreditCheck() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnNewChat).performClick();
                activity.findViewById(R.id.btnAttach).performClick();
                activity.findViewById(R.id.menuAudio).performClick();
            });
            waitFor(screen, activity -> !activity.findViewById(R.id.creditProgress).isShown());
            androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button2))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check((view, error) -> {
                        if (error != null) throw error;
                        assertTrue("Audio confirmation starts on Cancel", view.isFocused());
                    }).perform(androidx.test.espresso.action.ViewActions.click());
        } finally {
            auth.signOut();
        }
    }

    @Test public void zeroCreditsBlockPickersButNotText() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        String scenario = UUID.randomUUID().toString();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            assertEquals("empty", fixture(scenario, "usage-empty"));
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnNewChat).performClick();
                activity.findViewById(R.id.btnAttach).performClick();
            });
            for (int button : new int[]{R.id.menuGallery, R.id.menuCamera, R.id.menuDocument, R.id.menuData, R.id.menuAudio}) {
                screen.onActivity(activity -> {
                    assertTrue(activity.findViewById(button).isShown());
                    assertTrue(activity.findViewById(button).performClick());
                });
                waitFor(screen, activity -> !activity.findViewById(R.id.creditProgress).isShown());
                screen.onActivity(activity -> {
                    assertTrue(activity.hasWindowFocus());
                    assertTrue(activity.findViewById(R.id.layoutAttachments).isShown());
                    assertTrue(activity.findViewById(R.id.creditNotice).isShown());
                    assertFalse(activity.findViewById(R.id.attachmentPreview).isShown());
                });
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers
                        .withText(R.string.crux_no_file_credit)).check(androidx.test.espresso.assertion.ViewAssertions
                        .matches(androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
            }
            DesignSystemTest.capture("empty-credit");
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnAttach).performClick();
                sendText(activity, "Merhaba");
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
        } finally {
            fixture(scenario, "usage-online");
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void historyShowsReplyFinishedWhileAway() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        String scenario = UUID.randomUUID().toString();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnNewChat).performClick();
                sendText(activity, "Delayed reply " + scenario);
            });
            awaitFixture(scenario, "awaiting");
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_history));
            waitFor(screen, activity -> activity.findViewById(R.id.startFromHistory) != null
                    && activity.findViewById(R.id.startFromHistory).isShown());
            assertEquals("released", fixture(scenario, "release"));
            waitFor(screen, activity -> activity.findViewById(R.id.tvHistoryTitle) != null);
            screen.onActivity(activity -> {
                assertEquals("Local answer", activity.<android.widget.TextView>findViewById(R.id.tvHistoryTitle)
                        .getText().toString());
                assertEquals(1, activity.<androidx.recyclerview.widget.RecyclerView>findViewById(R.id.rvHistory)
                        .getAdapter().getItemCount());
            });
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void animatedReplyKeepsOneCompleteRecordAcrossScreens() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled());
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnNewChat).performClick();
                sendText(activity, "Plan a day by the sea");
            });
            String id = sessionId(screen, session);
            waitFor(screen, activity -> activity.findViewById(R.id.typingDots).isShown());
            DesignSystemTest.capture("typing");
            waitFor(screen, activity -> session.getActiveMessages().size() == 2
                    && activity.findViewById(R.id.textBotMessage) != null);
            int[] length = {0};
            String full = session.getActiveMessages().get(1).getContent();
            screen.onActivity(activity -> {
                length[0] = activity.<com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView>findViewById(R.id.textBotMessage).visibleLength();
                assertTrue(length[0] > 0 && length[0] < full.length());
                navigateForOfflineProbe(activity, R.id.nav_history);
            });
            waitFor(screen, activity -> activity.findViewById(R.id.rvHistory) != null);
            screen.onActivity(activity -> activity.getOnBackPressedDispatcher().onBackPressed());
            waitFor(screen, activity -> activity.findViewById(R.id.textBotMessage) != null);
            screen.onActivity(activity -> assertTrue(activity.<com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView>findViewById(
                    R.id.textBotMessage).visibleLength() >= length[0]));
            DesignSystemTest.capture("reply-progress");
            screen.recreate();
            waitFor(screen, activity -> {
                android.widget.TextView reply = activity.findViewById(R.id.textBotMessage);
                return reply != null && full.contentEquals(reply.getText()) && activity.findViewById(R.id.copyReply).isShown();
            });
            DesignSystemTest.capture("reply-final");
            var messages = FirebaseFirestore.getInstance(app).collection("users/" + uid + "/chats/" + id + "/messages");
            var saved = await(messages.get(Source.SERVER), 10, TimeUnit.SECONDS);
            assertEquals(2, saved.size());
            assertEquals(1L, saved.getDocuments().stream().filter(doc -> full.equals(doc.getString("content"))).count());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void deletingActiveChatAlsoClearsComposerOnBack() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        SessionManager session = SessionManager.getInstance();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnNewChat).performClick();
                sendText(activity, "Merhaba");
            });
            waitFor(screen, activity -> session.getActiveMessages().size() == 2);
            String id = sessionId(screen, session);
            screen.onActivity(activity -> {
                ((EditText) activity.findViewById(R.id.etMessage)).setText("draft for removed chat");
                navigateForOfflineProbe(activity, R.id.nav_history);
            });
            waitFor(screen, activity -> {
                androidx.recyclerview.widget.RecyclerView history = activity.findViewById(R.id.rvHistory);
                return history != null && history.getChildCount() > 0;
            });
            screen.onActivity(activity -> ((androidx.recyclerview.widget.RecyclerView)
                    activity.findViewById(R.id.rvHistory)).getChildAt(0).performLongClick());
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button1))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            screen.onActivity(activity -> activity.getOnBackPressedDispatcher().onBackPressed());
            waitFor(screen, activity -> activity.findViewById(R.id.etMessage) != null);
            screen.onActivity(activity -> {
                assertFalse(id.equals(session.getActiveChatId()));
                assertTrue(session.getActiveMessages().isEmpty());
                assertEquals(0, ((EditText) activity.findViewById(R.id.etMessage)).length());
                assertTrue(activity.findViewById(R.id.chatTemplates).isShown());
            });
            DocumentReference chat = FirebaseFirestore.getInstance(app).document("users/" + uid + "/chats/" + id);
            assertTrue(Boolean.TRUE.equals(await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS).getBoolean("deleting")));
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    private static void confirmClearInOneFrame(ActivityScenario<HomeActivity> screen) {
        HomeActivity[] current = new HomeActivity[1];
        screen.onActivity(activity -> {
            current[0] = activity;
            activity.findViewById(R.id.btnDeleteAll).performClick();
        });
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button1))
                .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .check((view, error) -> {
                    if (error != null) throw error;
                    // No Firestore callback can run during this main-thread turn.
                    assertTrue(view.performClick());
                    HomeActivity activity = current[0];
                    androidx.recyclerview.widget.RecyclerView list = activity.findViewById(R.id.rvHistory);
                    assertEquals(0, list.getAdapter().getItemCount());
                    assertEquals(View.GONE, list.getVisibility());
                    assertEquals(View.VISIBLE, activity.findViewById(R.id.layoutEmptyHistory).getVisibility());
                });
    }

    @Test public void clearHistoryHidesEveryRowInConfirmationFrame() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        FirebaseFirestore db = FirebaseFirestore.getInstance(app);
        var chats = db.collection("users/" + uid + "/chats");
        var batch = db.batch();
        for (int i = 0; i < 8; i++) {
            batch.set(chats.document("row" + i), java.util.Map.of("timestamp", Timestamp.now(), "content", "Test " + i));
        }
        await(batch.commit(), 10, TimeUnit.SECONDS);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigateForOfflineProbe(activity, R.id.nav_history));
            waitFor(screen, activity -> {
                androidx.recyclerview.widget.RecyclerView list = activity.findViewById(R.id.rvHistory);
                return list != null && list.getAdapter() != null && list.getAdapter().getItemCount() == 8;
            });
            try {
                await(db.disableNetwork(), 10, TimeUnit.SECONDS);
                confirmClearInOneFrame(screen);
                waitFor(screen, activity -> {
                    androidx.recyclerview.widget.RecyclerView list = activity.findViewById(R.id.rvHistory);
                    return list.getAdapter().getItemCount() == 8 && list.isShown();
                });
            } finally {
                await(db.enableNetwork(), 10, TimeUnit.SECONDS);
            }
            confirmClearInOneFrame(screen);
            waitFor(screen, activity -> com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager
                    .getInstance().pendingClear(auth.getCurrentUser()) == null);
            assertTrue(await(chats.orderBy("timestamp").get(Source.SERVER), 15, TimeUnit.SECONDS).isEmpty());
        } finally { auth.signOut(); }
    }

    @Test public void historyDeleteDialogsStartOnCancel() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseApp app = configureLocalFirebase();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String uid = createDemoAccount(auth);
        DocumentReference chat = FirebaseFirestore.getInstance(app)
                .document("users/" + uid + "/chats/history-dialog");
        await(chat.set(java.util.Map.of("timestamp", Timestamp.now(), "content", "İki kişilik gezi bütçesi")),
                10, TimeUnit.SECONDS);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> ((androidx.navigation.fragment.NavHostFragment)
                    activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment))
                    .getNavController().navigate(R.id.nav_history));
            waitFor(screen, activity -> {
                androidx.recyclerview.widget.RecyclerView history = activity.findViewById(R.id.rvHistory);
                return history != null && history.getChildCount() > 0;
            });
            for (boolean all : new boolean[]{false, true}) {
                screen.onActivity(activity -> {
                    if (all) activity.findViewById(R.id.btnDeleteAll).performClick();
                    else ((androidx.recyclerview.widget.RecyclerView) activity.findViewById(R.id.rvHistory))
                            .getChildAt(0).performLongClick();
                });
                DesignSystemTest.capture(all ? "delete-all" : "delete-chat");
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.deleteTitle))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.withText(all
                                        ? R.string.dialog_delete_all_title : R.string.dialog_delete_chat_title)));
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button2))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .check((view, error) -> {
                            if (error != null) throw error;
                            assertTrue("History delete starts on Cancel", view.isFocused());
                        }).perform(androidx.test.espresso.action.ViewActions.click());
            }
            assertTrue(await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS).exists());
        } finally {
            auth.signOut();
        }
    }

    @Test public void passwordDeletionEndsSessionOnlyAfterConfirmation() throws Exception {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        FirebaseAuth auth = FirebaseAuth.getInstance(configureLocalFirebase());
        await(auth.createUserWithEmailAndPassword(UUID.randomUUID() + "@example.test", "synthetic-password"),
                15, TimeUnit.SECONDS);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> ((androidx.navigation.fragment.NavHostFragment)
                    activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment))
                    .getNavController().navigate(R.id.nav_profile));
            waitFor(screen, activity -> activity.findViewById(R.id.btnDeleteAccount) != null);
            for (int button : new int[]{android.content.DialogInterface.BUTTON_NEGATIVE,
                    android.content.DialogInterface.BUTTON_POSITIVE}) {
                screen.onActivity(activity -> {
                    activity.findViewById(R.id.btnDeleteAccount).performClick();
                    androidx.navigation.fragment.NavHostFragment host = (androidx.navigation.fragment.NavHostFragment)
                            activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
                    androidx.fragment.app.Fragment profile = host.getChildFragmentManager().getPrimaryNavigationFragment();
                    try {
                        java.lang.reflect.Field field = profile.getClass().getDeclaredField("confirmation");
                        field.setAccessible(true);
                        androidx.appcompat.app.AlertDialog dialog = (androidx.appcompat.app.AlertDialog) field.get(profile);
                        assertTrue(dialog.isShowing());
                        assertTrue("Account deletion starts on the safe action",
                                dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).isFocused());
                        EditText input = dialog.findViewById(android.R.id.edit);
                        assertTrue(input.getParent() instanceof android.widget.FrameLayout);
                        assertEquals(android.view.Gravity.CENTER,
                                ((android.widget.FrameLayout.LayoutParams) input.getLayoutParams()).gravity);
                        assertTrue(((View) input.getParent()).getPaddingLeft() > 0);
                        if (button == android.content.DialogInterface.BUTTON_POSITIVE)
                            ((EditText)dialog.findViewById(android.R.id.edit)).setText("synthetic-password");
                        dialog.getButton(button).performClick();
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                });
                InstrumentationRegistry.getInstrumentation().waitForIdleSync();
                if (button == android.content.DialogInterface.BUTTON_NEGATIVE) assertNotNull(auth.getCurrentUser());
            }
            long end = SystemClock.elapsedRealtime() + 25000;
            while (auth.getCurrentUser() != null && SystemClock.elapsedRealtime() < end) SystemClock.sleep(100);
            assertNull(auth.getCurrentUser());
            assertTrue(SessionManager.getInstance().getActiveMessages().isEmpty());
        } finally {
            auth.signOut();
        }
    }

    private static FirebaseApp configureLocalFirebase() {
        FirebaseApp app = DemoFirebase.get();
        return app;
    }

    private static String sessionId(ActivityScenario<HomeActivity> screen, SessionManager session) {
        String[] id = {null};
        screen.onActivity(activity -> id[0] = session.getActiveChatId());
        return id[0];
    }

    private static void waitForState(ActivityScenario<HomeActivity> screen,
            com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery.State target) {
        waitFor(screen, activity -> {
            SessionManager session = SessionManager.getInstance();
            com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery delivery =
                    session.delivery(session.getActiveChatId());
            return delivery != null && delivery.getState() == target;
        }, true);
    }

    private static void waitFor(ActivityScenario<HomeActivity> screen, Predicate<HomeActivity> condition) {
        waitFor(screen, condition, false);
    }

    private static void waitFor(ActivityScenario<HomeActivity> screen, Predicate<HomeActivity> condition,
                                boolean allowFailedState) {
        long end = SystemClock.elapsedRealtime() + 12_000;
        boolean[] ready = {false};
        do {
            screen.onActivity(activity -> {
                ready[0] = condition.test(activity);
                SessionManager session = SessionManager.getInstance();
                com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery sending =
                        session.delivery(session.getActiveChatId());
                if (!allowFailedState && sending != null && (sending.getState() ==
                        com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery.State.FAILED
                        || sending.getState() ==
                        com.furkanfidanoglu.cruxaisummarize.util.managers.ChatDelivery.State.SAVE_FAILED)) {
                    fail("Unexpected failed state: " + sending.getState() + " " + sending.getError());
                }
            });
            if (ready[0]) return;
            SystemClock.sleep(75);
        } while (SystemClock.elapsedRealtime() < end);
        fail("Timed out waiting for the local conversation");
    }
}
