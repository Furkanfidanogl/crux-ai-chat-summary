package com.furkanfidanoglu.cruxaisummarize.util.managers;

import androidx.test.platform.app.InstrumentationRegistry;
import com.furkanfidanoglu.cruxaisummarize.DemoFirebase;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageException;
import com.google.firebase.storage.StorageMetadata;
import org.junit.Test;
import org.junit.Assume;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import static com.google.android.gms.tasks.Tasks.await;
import static org.junit.Assert.*;

/** Run twice with the same unique restartProbe UUID and -e phase seed/verify.
 * Force-stop the seed process at the CruxRestart checkpoint. Demo project only. */
public class HistoryRestartTest {
    @Test public void interruptedClear() throws Exception {
        var args = InstrumentationRegistry.getArguments();
        Assume.assumeNotNull(args.getString("restartProbe"));
        String email = java.util.UUID.fromString(args.getString("restartProbe")) + "@example.test";
        var app = DemoFirebase.get();
        var auth = FirebaseAuth.getInstance(app);
        var db = FirebaseFirestore.getInstance(app);
        boolean seed = "seed".equals(args.getString("phase"));
        String password = "synthetic-password";
        var result = await(seed ? auth.createUserWithEmailAndPassword(email, password)
                : auth.signInWithEmailAndPassword(email, password), 15, TimeUnit.SECONDS);
        var chats = db.collection("users").document(result.getUser().getUid()).collection("chats");
        String[] fields = {"imageUrl", "audioUrl", "docUrl"};
        String[] types = {"image/jpeg", "audio/mpeg", "application/pdf"};
        String[] extensions = {"jpg", "mp3", "pdf"};
        var files = FirebaseStorage.getInstance(app).getReference()
                .child("uploads/" + result.getUser().getUid() + "/row79");
        if (seed) {
            var batch = db.batch();
            for (int i = 0; i < 80; i++) {
                var chat = chats.document("row" + i);
                batch.set(chat, Map.of("timestamp", Timestamp.now(), "content", "synthetic"));
                batch.set(chat.collection("messages").document("one"), Map.of("content", "test"));
            }
            for (int i = 0; i < fields.length; i++) {
                String id = java.util.UUID.nameUUIDFromBytes(new byte[]{(byte) i}).toString();
                var file = files.child(id + "." + extensions[i]);
                var metadata = new StorageMetadata.Builder().setContentType(types[i])
                        .setCustomMetadata("chatId", "row79").setCustomMetadata("messageId", id).build();
                await(file.putBytes(new byte[]{1, 2, 3}, metadata), 10, TimeUnit.SECONDS);
                String url = await(file.getDownloadUrl(), 10, TimeUnit.SECONDS).toString();
                batch.set(chats.document("row79").collection("messages").document(id),
                        Map.of(fields[i], url, "content", "synthetic"));
            }
            await(batch.commit(), 15, TimeUnit.SECONDS);
            FirebaseDBManager.getInstance().deleteAllHistory(new FirebaseDBManager.DeleteCallback() {
                public void onSuccess() {}
                public void onError(String error) { throw new AssertionError(error); }
            });
            if ("true".equals(args.getString("earlyStop"))) {
                android.os.Process.killProcess(android.os.Process.myPid());
                return;
            }
            for (int i = 0; i < 80; i++) {
                if (Boolean.TRUE.equals(await(chats.document("row0").get(Source.SERVER),
                        10, TimeUnit.SECONDS).getBoolean("deleting"))) {
                    android.util.Log.i("CruxRestart", "checkpoint " + args.getString("restartProbe"));
                    Thread.sleep(30000);
                    fail("Expected process termination");
                }
                Thread.sleep(50);
            }
            fail("No checkpoint");
        }
        await(chats.document("new").set(Map.of("timestamp", Timestamp.now(), "content", "keep")),
                10, TimeUnit.SECONDS);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        var manager = FirebaseDBManager.getInstance();
        var pending = manager.pendingClear(auth.getCurrentUser());
        if (pending != null) await(pending, 45, TimeUnit.SECONDS);
        var rows = await(chats.orderBy("timestamp").get(Source.SERVER), 10, TimeUnit.SECONDS);
        assertEquals(1, rows.size());
        assertEquals("new", rows.getDocuments().get(0).getId());
        for (int i = 0; i < 80; i++) {
            var chat = chats.document("row" + i);
            assertEquals(Map.of("deleting", true), await(chat.get(Source.SERVER), 10, TimeUnit.SECONDS).getData());
            assertTrue(await(chat.collection("messages").get(Source.SERVER), 10, TimeUnit.SECONDS).isEmpty());
        }
        for (int i = 0; i < fields.length; i++) {
            String id = java.util.UUID.nameUUIDFromBytes(new byte[]{(byte) i}).toString();
            try {
                await(files.child(id + "." + extensions[i]).getMetadata(), 10, TimeUnit.SECONDS);
                fail("Leftover " + fields[i]);
            } catch (java.util.concurrent.ExecutionException expected) {
                assertEquals(StorageException.ERROR_OBJECT_NOT_FOUND,
                        ((StorageException) expected.getCause()).getErrorCode());
            }
        }
    }
}
