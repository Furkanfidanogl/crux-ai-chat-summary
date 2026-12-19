package com.furkanfidanoglu.cruxaisummarize.util.managers;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageMetadata;
import com.google.firebase.storage.StorageReference;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.google.android.gms.tasks.Tasks.await;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Local-only proof that storage deletion is scoped to the pinned account, bucket, chat and
 * message. Requires the demo Emulator Suite on loopback ports 8080/9099/9199 and adb reverse.
 */
@RunWith(AndroidJUnit4.class)
public class StorageDeletionTest {
    private static final String PROJECT = "demo-crux-p02";
    private static final String BUCKET = PROJECT + ".appspot.com";
    private FirebaseApp app;
    private FirebaseAuth auth;
    private FirebaseFirestore db;
    private FirebaseStorage storage;
    private String userA;
    private String userB;
    private final java.util.Map<String, String> emails = new HashMap<>();
    private final String chatA = "chat-a-" + UUID.randomUUID();
    private final String chatB = "chat-b-" + UUID.randomUUID();
    private final String m1 = UUID.randomUUID().toString();
    private final String m2 = UUID.randomUUID().toString();
    private final String m3 = UUID.randomUUID().toString();
    private final String m4 = UUID.randomUUID().toString();
    private final String m5 = UUID.randomUUID().toString();
    private final String m6 = UUID.randomUUID().toString();
    private final String m7 = UUID.randomUUID().toString();
    private final String m8 = UUID.randomUUID().toString();
    private final String legacy = "legacy-" + UUID.randomUUID() + ".jpg";

    @Before public void setUp() throws Exception {
        Assume.assumeTrue("Run only with the local demo emulator suite",
                "true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        app = com.furkanfidanoglu.cruxaisummarize.DemoFirebase.get();
        auth = FirebaseAuth.getInstance(app);
        db = FirebaseFirestore.getInstance(app);
        storage = FirebaseStorage.getInstance(app);
        userA = createAccount();
        userB = createAccount();
        auth.signOut();
        await(auth.signInWithEmailAndPassword(accountEmail(userA), password()), 15, TimeUnit.SECONDS);
    }

    @After public void tearDown() throws Exception {
        if (app == null) return;
        try {
            if (auth.getCurrentUser() == null) {
                await(auth.signInWithEmailAndPassword(accountEmail(userA), password()), 10, TimeUnit.SECONDS);
            }
            for (String path : new String[]{pathA(m1, "pdf"), pathOtherChat(m2), pathA(m3, "pdf"),
                    pathB(m4), pathA(m6, "pdf"), pathA(m7, "pdf"), pathA(m8, "pdf"),
                    "uploads/" + userA + "/" + legacy}) {
                adminDelete(path);
            }
            await(db.collection("users").document(userA).collection("chats").document(chatA)
                    .delete(), 10, TimeUnit.SECONDS);
            await(db.collection("users").document(userA).collection("chats").document(chatB)
                    .delete(), 10, TimeUnit.SECONDS);
            await(db.collection("users").document(userB).collection("chats").document(chatA)
                    .delete(), 10, TimeUnit.SECONDS);
            await(db.collection("users").document(userB).collection("chats").document(chatB)
                    .delete(), 10, TimeUnit.SECONDS);
            await(db.collection("users").document(userA).delete(), 10, TimeUnit.SECONDS);
            await(db.collection("users").document(userB).delete(), 10, TimeUnit.SECONDS);
        } catch (Exception cleanup) {
            // The demo project is disposable; a failed cleanup must not hide the assertion result.
        } finally {
            auth.signOut();
        }
    }

    @Test public void profilePhotoIsBoundedPrivateAndPersistent() throws Exception {
        FirebaseUser owner = auth.getCurrentUser();
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        java.io.File source = new java.io.File(
                com.furkanfidanoglu.cruxaisummarize.SyntheticAttachmentProvider.directory(context), "avatar.jpg");
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(640, 420,
                android.graphics.Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(0xff7854ac);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(source)) {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out));
            }
            android.net.Uri uri = com.furkanfidanoglu.cruxaisummarize.SyntheticAttachmentProvider.fileUri(
                    "avatar.jpg", "avatar.jpg", null);
            byte[] jpeg = await(ProfilePhoto.save(context, owner, uri), 10, TimeUnit.SECONDS);
            assertTrue(jpeg.length > 0 && jpeg.length <= 65536);
            android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
            assertEquals(384, bounds.outWidth);
            assertEquals(384, bounds.outHeight);
            org.junit.Assert.assertArrayEquals(jpeg, await(ProfilePhoto.load(owner), 10, TimeUnit.SECONDS));
            DocumentReference photo = db.collection("users").document(userA).collection("private").document("avatar");
            try {
                await(photo.set(java.util.Collections.singletonMap("jpeg",
                        com.google.firebase.firestore.Blob.fromBytes(new byte[65537]))), 10, TimeUnit.SECONDS);
                org.junit.Assert.fail("Oversized photo accepted");
            } catch (java.util.concurrent.ExecutionException denied) {
                assertEquals(com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED,
                        ((com.google.firebase.firestore.FirebaseFirestoreException) denied.getCause()).getCode());
            }
            auth.signOut();
            await(auth.signInWithEmailAndPassword(accountEmail(userB), password()), 10, TimeUnit.SECONDS);
            try {
                await(photo.get(Source.SERVER), 10, TimeUnit.SECONDS);
                org.junit.Assert.fail("Other account photo read");
            } catch (java.util.concurrent.ExecutionException denied) {
                assertEquals(com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED,
                        ((com.google.firebase.firestore.FirebaseFirestoreException) denied.getCause()).getCode());
            }
            auth.signOut();
            FirebaseUser restored = await(auth.signInWithEmailAndPassword(accountEmail(userA), password()),
                    10, TimeUnit.SECONDS).getUser();
            org.junit.Assert.assertArrayEquals(jpeg, await(ProfilePhoto.load(restored), 10, TimeUnit.SECONDS));
            verifyRenderedProfilePhoto();
            await(ProfilePhoto.remove(restored), 10, TimeUnit.SECONDS);
            assertNull(await(ProfilePhoto.load(restored), 10, TimeUnit.SECONDS));
        } finally {
            bitmap.recycle();
            source.delete();
        }
    }

    private static void verifyRenderedProfilePhoto() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        try (var scenario = androidx.test.core.app.ActivityScenario.launch(
                com.furkanfidanoglu.cruxaisummarize.view.HomeActivity.class)) {
            scenario.onActivity(activity -> {
                var host = (androidx.navigation.fragment.NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(com.furkanfidanoglu.cruxaisummarize.R.id.nav_host_fragment);
                host.getNavController().navigate(com.furkanfidanoglu.cruxaisummarize.R.id.nav_profile);
            });
            java.util.concurrent.atomic.AtomicBoolean rendered = new java.util.concurrent.atomic.AtomicBoolean();
            long until = android.os.SystemClock.elapsedRealtime() + 6000;
            do {
                scenario.onActivity(activity -> {
                    android.widget.ImageView view =
                            activity.findViewById(com.furkanfidanoglu.cruxaisummarize.R.id.imgProfile);
                    if (view != null && view.getDrawable() instanceof android.graphics.drawable.BitmapDrawable) {
                        rendered.set(true);
                    }
                });
                if (!rendered.get()) android.os.SystemClock.sleep(100);
            } while (!rendered.get() && android.os.SystemClock.elapsedRealtime() < until);
            assertTrue("The saved avatar is rendered in Settings", rendered.get());
            if ("true".equals(InstrumentationRegistry.getArguments().getString("captureDesign"))) {
                android.graphics.Bitmap picture = instrumentation.getUiAutomation().takeScreenshot();
                assertNotNull(picture);
                try (var output = new java.io.FileOutputStream(new java.io.File(
                        instrumentation.getTargetContext().getCacheDir(), "design-avatar.png"))) {
                    assertTrue(picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, output));
                } finally {
                    picture.recycle();
                }
            }
        }
    }

    @Test public void deletionProtectsOtherChatsAccountsMessagesAndBuckets() throws Exception {
        DocumentReference chat = db.collection("users").document(userA)
                .collection("chats").document(chatA);
        await(chat.set(preview()), 10, TimeUnit.SECONDS);

        String url1 = uploadNew(chatA, m1);
        String url2 = uploadNew(chatB, m2);
        String url3 = uploadNew(chatA, m8);
        String url4 = uploadAsB(chatA, m4);
        String legacyPath = "uploads/" + userA + "/" + legacy;
        uploadLegacy(legacyPath);
        String url5 = downloadUrl(legacyPath);
        String url6 = uploadNew(chatA, m6);
        String foreignBucket = url6.replace("/b/" + BUCKET + "/", "/b/attacker-bucket/");
        String url7 = "http://127.0.0.1:9199/v0/b/" + BUCKET + "/o/"
                + encode(pathA(m7, "pdf")) + "?alt=media";

        message(chat, m1, url1);
        message(chat, m2, url2);
        message(chat, m3, url3);
        message(chat, m4, url4);
        message(chat, m5, url5);
        message(chat, m6, foreignBucket);
        message(chat, m7, url7);

        // Sign back in as A: the object upload for B was done through the admin bypass.
        FirebaseUser ownerA = auth.getCurrentUser();
        assertNotNull(ownerA);
        assertEquals(userA, ownerA.getUid());

        CountDownLatch done = new CountDownLatch(1);
        String[] failure = {null};
        FirebaseDBManager.getInstance().deleteChat(chatA, new FirebaseDBManager.DeleteCallback() {
            @Override public void onSuccess() { done.countDown(); }
            @Override public void onError(String message) { failure[0] = message; done.countDown(); }
        });
        assertTrue("Chat deletion did not finish", done.await(25, TimeUnit.SECONDS));
        assertNull(failure[0], failure[0]);

        assertFalse("The current chat's own attachment must be deleted", adminExists(pathA(m1, "pdf")));
        assertTrue("Another chat's attachment must survive", adminExists(pathOtherChat(m2)));
        assertTrue("A message id that does not match the document must survive",
                adminExists(pathA(m8, "pdf")));
        assertTrue("Another account's attachment must survive", adminExists(pathB(m4)));
        assertFalse("A legacy owner-scoped attachment must still be deleted",
                adminExists("uploads/" + userA + "/" + legacy));
        assertTrue("A foreign bucket must never be a deletion source", adminExists(pathA(m6, "pdf")));
        assertEquals("All message documents are still removed",
                0, await(chat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).size());
    }

    @Test public void changedAccountCannotDeleteThePinnedUsersAttachment() throws Exception {
        String path = pathOtherChat(m2);
        String url = uploadNew(chatB, m2);
        FirebaseUser ownerA = auth.getCurrentUser();
        assertNotNull(ownerA);

        auth.signOut();
        await(auth.signInWithEmailAndPassword(accountEmail(userB), password()), 15, TimeUnit.SECONDS);

        boolean rejected = false;
        try {
            await(FirebaseDBManager.getInstance().deleteUploadedAttachment(
                    ownerA, chatB, m2, url), 10, TimeUnit.SECONDS);
        } catch (Exception expected) {
            rejected = true;
        }
        assertTrue("A changed session must be reported, not shown as a successful deletion", rejected);
        assertTrue(adminExists(path));
    }

    @Test public void historyPagesAreBoundedAndDoNotRepeatEqualTimestamps() throws Exception {
        var chats = db.collection("users").document(userA).collection("chats");
        var batch = db.batch();
        Timestamp sameTime = Timestamp.now();
        for (int index = 0; index < 27; index++) {
            batch.set(chats.document("fixture-" + index),
                    java.util.Map.of("content", "Synthetic history", "timestamp", sameTime));
        }
        await(batch.commit(), 10, TimeUnit.SECONDS);
        var first = readHistoryPage(null);
        assertEquals(24, first.first.size());
        assertNotNull(first.second);
        var second = readHistoryPage(first.second);
        assertEquals(3, second.first.size());
        assertNull(second.second);
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (var entry : first.first) assertTrue(ids.add(entry.getId()));
        for (var entry : second.first) assertTrue(ids.add(entry.getId()));
        assertEquals(27, ids.size());
    }

    private android.util.Pair<java.util.List<com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel>,
            com.google.firebase.firestore.DocumentSnapshot> readHistoryPage(
            com.google.firebase.firestore.DocumentSnapshot cursor) throws Exception {
        var result = new com.google.android.gms.tasks.TaskCompletionSource<android.util.Pair<
                java.util.List<com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel>,
                com.google.firebase.firestore.DocumentSnapshot>>();
        FirebaseDBManager.getInstance().getUserChats(cursor, new FirebaseDBManager.ChatListCallback() {
            public void onSuccess(java.util.List<com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel> items,
                    com.google.firebase.firestore.DocumentSnapshot next) {
                result.setResult(android.util.Pair.create(items, next));
            }
            public void onError(String error) {
                result.setException(new IllegalStateException(error));
            }
        });
        return await(result.getTask(), 10, TimeUnit.SECONDS);
    }

    @Test public void switchedAccountNeverSeesPreviousChatList() throws Exception {
        DocumentReference chat = db.collection("users").document(userA).collection("chats").document(chatA);
        await(chat.set(preview()), 10, TimeUnit.SECONDS);
        // The memory cache eagerly evicts unobserved snapshots. Pin a real listener while warming it.
        java.util.concurrent.CountDownLatch loaded = new java.util.concurrent.CountDownLatch(1);
        com.google.firebase.firestore.ListenerRegistration listener = chat.addSnapshotListener((snapshot, error) -> {
            if (snapshot != null && snapshot.exists()) loaded.countDown();
        });
        try {
            assertTrue(loaded.await(10, TimeUnit.SECONDS));
            assertTrue(await(chat.get(com.google.firebase.firestore.Source.CACHE), 10, TimeUnit.SECONDS).exists());
        } finally { listener.remove(); }
        auth.signOut();
        await(auth.signInWithEmailAndPassword(accountEmail(userB), password()), 10, TimeUnit.SECONDS);
        try {
            assertTrue(await(db.collection("users").document(userB).collection("chats")
                    .get(com.google.firebase.firestore.Source.CACHE), 10, TimeUnit.SECONDS).isEmpty());
            try {
                await(chat.get(com.google.firebase.firestore.Source.SERVER), 10, TimeUnit.SECONDS);
                org.junit.Assert.fail("Other account read");
            } catch (java.util.concurrent.ExecutionException denied) {
                assertEquals(com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED,
                        ((com.google.firebase.firestore.FirebaseFirestoreException) denied.getCause()).getCode());
            }
        } finally {
            auth.signOut();
            await(auth.signInWithEmailAndPassword(accountEmail(userA), password()), 10, TimeUnit.SECONDS);
        }
    }

    @Test public void deleteHistoryAcrossPagesWithLegacyChat() throws Exception {
        DocumentReference chat = db.collection("users").document(userA).collection("chats").document(chatA);
        await(chat.set(java.util.Collections.singletonMap("content", "legacy")), 10, TimeUnit.SECONDS);
        for (int n : new int[]{0, 250, 500}) {
            com.google.firebase.firestore.WriteBatch batch = db.batch();
            for (int i = n; i < Math.min(n + 250, 501); i++) {
                batch.set(chat.collection("messages").document("item" + i),
                        java.util.Collections.singletonMap("content", "synthetic"));
            }
            await(batch.commit(), 20, TimeUnit.SECONDS);
        }
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        String[] failure = {null};
        FirebaseDBManager.getInstance().deleteAllHistory(new FirebaseDBManager.DeleteCallback() {
            public void onSuccess() { done.countDown(); }
            public void onError(String message) { failure[0] = message; done.countDown(); }
        });
        assertTrue(done.await(45, TimeUnit.SECONDS));
        assertEquals(null, failure[0]);
        assertTrue(await(chat.collection("messages").get(com.google.firebase.firestore.Source.SERVER),
                10, TimeUnit.SECONDS).isEmpty());
    }

    @Test public void uploadPolicyAndAccountIsolation() throws Exception {
        String[] types = {"application/pdf","text/plain","image/jpeg","audio/mpeg","audio/wav",
                "audio/m4a","audio/aac","audio/flac","audio/ogg"};
        String[] extensions = {"pdf","txt","jpg","mp3","wav","m4a","aac","flac","ogg"};
        for (int i = 0; i < types.length; i++) {
            StorageReference file = storage.getReference().child(pathA(m1, extensions[i]));
            StorageMetadata metadata = new StorageMetadata.Builder().setContentType(types[i])
                    .setCustomMetadata("chatId", chatA).setCustomMetadata("messageId", m1).build();
            await(file.putBytes(new byte[]{1}, metadata), 15, TimeUnit.SECONDS);
            await(file.delete(), 10, TimeUnit.SECONDS);
        }
        StorageMetadata pdf = new StorageMetadata.Builder().setContentType("application/pdf")
                .setCustomMetadata("chatId", chatA).setCustomMetadata("messageId", m1).build();
        for (String path : new String[]{pathA(m1, "txt"), pathA(m2, "pdf"),
                "uploads/" + userB + "/" + chatA + "/" + m1 + ".pdf"}) {
            try {
                await(storage.getReference().child(path).putBytes(new byte[]{1}, pdf), 10, TimeUnit.SECONDS);
                org.junit.Assert.fail("Expected permission denial");
            } catch (java.util.concurrent.ExecutionException denied) {
                assertEquals(com.google.firebase.storage.StorageException.ERROR_NOT_AUTHORIZED,
                        ((com.google.firebase.storage.StorageException) denied.getCause()).getErrorCode());
            }
        }
    }

    @Test public void missingUncommittedObjectIsIdempotent() throws Exception {
        FirebaseUser owner = auth.getCurrentUser();
        assertNotNull(owner);
        await(FirebaseDBManager.getInstance().deleteUncommittedAttachment(
                owner, "chat-c-" + UUID.randomUUID(), UUID.randomUUID().toString(),
                AttachmentFormat.TEXT), 10, TimeUnit.SECONDS);
    }

    @Test public void committedDeletionRejectsMismatchedContext() throws Exception {
        String url = uploadNew(chatB, m2);
        FirebaseUser owner = auth.getCurrentUser();
        assertNotNull(owner);
        boolean rejected = false;
        try {
            await(FirebaseDBManager.getInstance().deleteUploadedAttachment(
                    owner, chatA, m2, url), 10, TimeUnit.SECONDS);
        } catch (Exception expected) {
            rejected = true;
        }
        assertTrue(rejected);
        assertTrue("A mismatched chat must not delete the object", adminExists(pathOtherChat(m2)));
    }

    private String uploadNew(String chat, String message) throws Exception {
        String path = "uploads/" + userA + "/" + chat + "/" + message + ".pdf";
        StorageMetadata metadata = new StorageMetadata.Builder()
                .setContentType("application/pdf")
                .setCustomMetadata("chatId", chat)
                .setCustomMetadata("messageId", message)
                .build();
        StorageReference reference = storage.getReference().child(path);
        await(reference.putBytes("%PDF-1.4 synthetic".getBytes(StandardCharsets.US_ASCII), metadata),
                15, TimeUnit.SECONDS);
        return await(reference.getDownloadUrl(), 10, TimeUnit.SECONDS).toString();
    }

    private String uploadAsB(String chat, String message) throws Exception {
        StorageReference reference = storage.getReference()
                .child("uploads/" + userB + "/" + chat + "/" + message + ".pdf");
        String path = reference.getPath();
        uploadLegacy(path);
        return downloadUrl(path);
    }

    private void uploadLegacy(String path) throws Exception {
        URL url = new URL("http://127.0.0.1:9199/v0/b/" + BUCKET
                + "/o?uploadType=media&name=" + encode(path));
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Authorization", "Bearer owner");
        connection.setRequestProperty("Content-Type", "application/pdf");
        connection.setDoOutput(true);
        try (OutputStream output = connection.getOutputStream()) {
            output.write("%PDF-1.4 synthetic".getBytes(StandardCharsets.US_ASCII));
        }
        int status = connection.getResponseCode();
        assertEquals("Synthetic admin upload failed with " + status, 200, status);
        connection.disconnect();
    }

    private void message(DocumentReference chat, String id, String url) throws Exception {
        Map<String, Object> data = new HashMap<>();
        data.put("role", "user");
        data.put("content", "Synthetic attachment");
        data.put("type", "DOC");
        data.put("docUrl", url);
        data.put("timestamp", Timestamp.now());
        await(chat.collection("messages").document(id).set(data), 10, TimeUnit.SECONDS);
    }

    private Map<String, Object> preview() {
        Map<String, Object> data = new HashMap<>();
        data.put("role", "history");
        data.put("content", "Synthetic chat");
        data.put("timestamp", Timestamp.now());
        return data;
    }

    private String createAccount() throws Exception {
        String email = UUID.randomUUID() + "@example.test";
        String uid = await(auth.createUserWithEmailAndPassword(email, password()),
                15, TimeUnit.SECONDS).getUser().getUid();
        emails.put(uid, email);
        auth.signOut();
        return uid;
    }

    private String accountEmail(String uid) {
        return emails.get(uid);
    }

    private static String password() {
        return "synthetic-password";
    }

    private boolean adminExists(String path) throws Exception {
        URL url = new URL("http://127.0.0.1:9199/v0/b/" + BUCKET + "/o/" + encode(path) + "?alt=media");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Authorization", "Bearer owner");
        int status = connection.getResponseCode();
        connection.disconnect();
        return status == 200;
    }

    private void adminDelete(String path) {
        try {
            URL url = new URL("http://127.0.0.1:9199/v0/b/" + BUCKET + "/o/" + encode(path));
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("DELETE");
            connection.setRequestProperty("Authorization", "Bearer owner");
            connection.getResponseCode();
            connection.disconnect();
        } catch (Exception ignored) {
        }
    }

    private String pathA(String message, String extension) {
        return "uploads/" + userA + "/" + chatA + "/" + message + "." + extension;
    }

    private String pathOtherChat(String message) {
        return "uploads/" + userA + "/" + chatB + "/" + message + ".pdf";
    }

    private String pathB(String message) {
        return "uploads/" + userB + "/" + chatA + "/" + message + ".pdf";
    }

    private static String downloadUrl(String path) {
        return "http://127.0.0.1:9199/v0/b/" + BUCKET + "/o/" + encode(path) + "?alt=media";
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

}
