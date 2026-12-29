package com.furkanfidanoglu.cruxaisummarize;

import android.content.Context;
import android.os.SystemClock;

import androidx.fragment.app.Fragment;
import androidx.navigation.fragment.NavHostFragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.fragment.TextDoc;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Device fixture for the camera/cache ownership rules. It creates only app-private synthetic
 * files and never opens the system camera or a user document provider.
 */
@RunWith(AndroidJUnit4.class)
public class AttachmentCacheTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @After public void clearCameraPreference() {
        context.getSharedPreferences("CameraPrefs", Context.MODE_PRIVATE).edit().clear().commit();
    }

    @Test public void interruptedReaderPreviewIsSweptAfterExpiry() throws Exception {
        File preview = com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.newPreview(context);
        try {
            var now = System.currentTimeMillis();
            com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.cleanExpired(context);
            assertTrue(preview.exists());
            assertTrue(preview.setLastModified(now - 48L * 60 * 60 * 1000));
            com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.cleanExpired(context);
            assertFalse(preview.exists());
        } finally {
            preview.delete();
        }
    }

    @Test public void outsideCameraPathIsNeverOpenedOrDeleted() throws Exception {
        File userFile = new File(context.getFilesDir(), "crux-user-document.jpg");
        try (FileOutputStream output = new FileOutputStream(userFile)) {
            output.write(new byte[]{1, 2, 3});
        }
        setCameraPath(userFile.getAbsolutePath());
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            screen.onActivity(activity -> {
                assertNullRestore(fragment);
                assertTrue("A path outside the attachment cache must be preserved", userFile.isFile());
            });
        } finally {
            userFile.delete();
        }
    }

    @Test public void ownedCameraFileIsReusedAndRemovedForAnEmptyResult() throws Exception {
        File camera = newCameraFile();
        setCameraPath(camera.getAbsolutePath());
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            screen.onActivity(activity -> {
                File restored = restore(fragment);
                assertNotNull(restored);
                assertEquals(camera.getAbsolutePath(), restored.getAbsolutePath());
                assertTrue(camera.isFile());
                invoke(fragment, "processSelectedImage", new Class[]{android.net.Uri.class, File.class},
                        null, camera);
                assertFalse("An empty camera result must delete only its own temporary copy",
                        camera.exists());
            });
        }
    }

    @Test public void recreationKeepsAPendingCameraCaptureInsideTheCache() throws Exception {
        File camera = newCameraFile();
        setCameraPath(camera.getAbsolutePath());
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            awaitTextDoc(screen);
            screen.recreate();
            TextDoc recreated = awaitTextDoc(screen);
            screen.onActivity(activity -> {
                File restored = restore(recreated);
                assertNotNull("A pending capture must survive view recreation", restored);
                assertTrue(restored.isFile());
            });
        } finally {
            camera.delete();
        }
    }

    @Test public void chatChangeRemovesTheStagedCopyButNotTheSourceFile() throws Exception {
        File source = new File(SyntheticAttachmentProvider.directory(context), "user-source.txt");
        try (FileOutputStream output = new FileOutputStream(source)) {
            output.write("synthetic user content".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        File staged = new File(new File(context.getCacheDir(), "chat-attachments"), "crux-staged.txt");
        try (FileOutputStream output = new FileOutputStream(staged)) {
            output.write("staged copy".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            screen.onActivity(activity -> {
                setField(fragment, "selectedFile", staged);
                setField(fragment, "selectedFormat", AttachmentFormat.TEXT);
                setField(fragment, "selectedFileName", "user-source.txt");
                setField(fragment, "selectedMediaType", "DOC");
                activity.findViewById(R.id.btnNewChat).performClick();
                assertFalse("The staged copy is app-owned and must be cleaned", staged.exists());
                assertTrue("The synthetic user source must never be touched", source.isFile());
            });
        } finally {
            source.delete();
            staged.delete();
        }
    }

    @Test public void emptyCameraResultKeepsAnExistingAttachment() throws Exception {
        File camera = newCameraFile();
        File staged = new File(new File(context.getCacheDir(), "chat-attachments"), "crux-existing.txt");
        try (FileOutputStream output = new FileOutputStream(staged)) {
            output.write("existing".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            screen.onActivity(activity -> {
                setField(fragment, "selectedFile", staged);
                setField(fragment, "selectedFormat", AttachmentFormat.TEXT);
                setField(fragment, "selectedFileName", "existing.txt");
                invoke(fragment, "processSelectedImage", new Class[]{android.net.Uri.class, File.class},
                        null, camera);
                assertFalse(camera.exists());
                assertTrue("Cancelling the camera must not drop the previous attachment", staged.isFile());
                assertEquals("existing.txt", field(fragment, "selectedFileName"));
            });
        } finally {
            camera.delete();
            staged.delete();
        }
    }

    @Test public void cameraRestoresChatAndDraftAfterSessionLoss() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        var auth = com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get());
        com.google.android.gms.tasks.Tasks.await(auth.signInAnonymously(), 15, java.util.concurrent.TimeUnit.SECONDS);
        var session = com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager.getInstance();
        File camera = newCameraFile();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc original = awaitTextDoc(screen);
            String[] chat = {null};
            setCameraPath(camera.getAbsolutePath());
            screen.onActivity(a -> {
                chat[0] = (String) field(original, "currentChatId");
                assertTrue(chat[0] != null);
                setField(original, "pickerChat", chat[0]);
                ((android.widget.EditText) a.findViewById(R.id.etMessage)).setText("Draft 126");
                session.clearSession();
            });
            screen.recreate();
            TextDoc restored = awaitTextDoc(screen);
            screen.onActivity(a -> {
                assertEquals(chat[0], field(restored, "currentChatId"));
                assertEquals(chat[0], field(restored, "pickerChat"));
                assertEquals("Draft 126", ((android.widget.EditText) a.findViewById(R.id.etMessage)).getText().toString());
            });
        } finally {
            camera.delete();
            auth.signOut();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
        }
    }

    @Test public void completedCameraCopyIsDecodedAndRemovedBeforeThePreview() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        com.google.firebase.auth.FirebaseAuth auth = com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get());
        com.google.android.gms.tasks.Tasks.await(auth.createUserWithEmailAndPassword(
                java.util.UUID.randomUUID() + "@example.test", "synthetic-password"),
                15, java.util.concurrent.TimeUnit.SECONDS);
        File camera = newCameraFile();
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(80, 60,
                android.graphics.Bitmap.Config.ARGB_8888);
        try {
            bitmap.eraseColor(android.graphics.Color.BLUE);
            try (FileOutputStream output = new FileOutputStream(camera)) {
                assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, output));
            }
            try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
                TextDoc fragment = awaitTextDoc(screen);
                screen.onActivity(activity -> {
                    setField(fragment, "pickerChat", field(fragment, "currentChatId"));
                    android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                            context, BuildConfig.APPLICATION_ID + ".fileprovider", camera);
                    invoke(fragment, "processSelectedImage", new Class[]{android.net.Uri.class, File.class},
                            uri, camera);
                });
                awaitUi(screen, () -> field(fragment, "selectedImageBytes") != null);
                assertFalse(camera.exists());
                screen.onActivity(activity -> {
                    assertEquals("image.jpg", field(fragment, "selectedFileName"));
                    assertEquals(android.view.View.VISIBLE,
                            activity.findViewById(R.id.attachmentPreview).getVisibility());
                    var art = activity.findViewById(R.id.fileArt);
                    assertTrue(art.isFocusable());
                    assertEquals("image.jpg", art.getContentDescription());
                    assertTrue(art.performClick());
                });
                androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers
                                .withContentDescription(context.getString(R.string.crux_close)))
                        .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                        .perform(androidx.test.espresso.action.ViewActions.click());
                screen.onActivity(activity -> {
                    assertTrue(activity.findViewById(R.id.removeAttachment).performClick());
                    assertEquals(null, field(fragment, "selectedImageBytes"));
                    assertEquals(android.view.View.GONE, activity.findViewById(R.id.attachmentPreview).getVisibility());
                });
            }
        } finally {
            bitmap.recycle();
            camera.delete();
            auth.signOut();
        }
    }

    @Test public void providerPreviewRemoveAndSend() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        com.google.firebase.auth.FirebaseAuth auth = com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get());
        com.google.android.gms.tasks.Tasks.await(auth.createUserWithEmailAndPassword(
                java.util.UUID.randomUUID() + "@example.test", "synthetic-password"), 15, java.util.concurrent.TimeUnit.SECONDS);
        File source = new File(SyntheticAttachmentProvider.directory(context), "provider.txt");
        try (FileOutputStream output = new FileOutputStream(source)) {
            output.write("Synthetic document".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager session =
                com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager.getInstance();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            for (int i = 0; i < 2; i++) {
                screen.onActivity(activity -> {
                    setField(fragment, "pickerChat", field(fragment, "currentChatId"));
                    invoke(fragment, "prepareAttachment",
                            new Class[]{android.net.Uri.class, String.class, boolean.class, boolean.class},
                            SyntheticAttachmentProvider.fileUri("provider.txt", "provider.txt", "999999999"),
                            "provider.txt", false, false);
                });
                awaitUi(screen, () -> field(fragment, "selectedFile") != null);
                int action = i == 0 ? R.id.removeAttachment : R.id.btnSend;
                screen.onActivity(activity -> {
                    assertEquals(android.view.View.VISIBLE, activity.findViewById(R.id.attachmentPreview).getVisibility());
                    activity.findViewById(action).performClick();
                    assertEquals(null, field(fragment, "selectedFile"));
                });
            }
            awaitUi(screen, () -> session.getActiveMessages().size() == 2);
            assertTrue(source.exists());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
            source.delete();
        }
    }

    private boolean readerReady(android.view.View view, String sample) {
        if (view instanceof com.furkanfidanoglu.cruxaisummarize.util.helpers.TouchImageView)
            return sample.endsWith(".pdf") && ((android.widget.ImageView) view).getDrawable() != null;
        if (view instanceof android.widget.TextView) {
            var text = (android.widget.TextView) view;
            return sample.startsWith("47.") ? text.getText().toString().equals(context.getString(R.string.crux_audio_play))
                    : text.isTextSelectable() && text.getText().toString().contains(sample.substring(0,2));
        }
        if (view instanceof android.view.ViewGroup) {
            var group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                if (readerReady(group.getChildAt(i),sample)) return true;
        }
        return false;
    }

    @Test public void attachmentMatrix() throws Exception {
        var instrument = InstrumentationRegistry.getInstrumentation();
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("attachmentMatrix")));
        var auth = com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get());
        com.google.android.gms.tasks.Tasks.await(auth.createUserWithEmailAndPassword(
                java.util.UUID.randomUUID() + "@example.test", "synthetic-password"), 15, java.util.concurrent.TimeUnit.SECONDS);
        var session = com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager.getInstance();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            String[][] groups = {{"41.jpg", "59.jpg", "20.pdf"}, {"11.csv", "19.xlsx", "23.xls"},
                    {"17.docx", "13.txt"}, {"47.mp3"}, {"47.wav"}, {"47.aac"}, {"47.m4a"}, {"47.ogg"}, {"47.flac"}};
            for (String[] group : groups) {
                screen.onActivity(activity -> {
                    activity.findViewById(R.id.btnNewChat).performClick();
                    setField(fragment, "pickerChat", field(fragment, "currentChatId"));
                });
                for (String suffix : group) {
                    String name = "CruxQ" + suffix;
                    File source = new File(SyntheticAttachmentProvider.directory(context), name);
                    try (var input = instrument.getContext().getAssets().open("samples/" + name);
                         var output = new FileOutputStream(source)) {
                        byte[] buffer = new byte[8192];
                        int n;
                        while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
                    }
                    var uri = SyntheticAttachmentProvider.fileUri(name, name, Long.toString(source.length()));
                    screen.onActivity(activity -> {
                        boolean audio = suffix.startsWith("47.");
                        boolean table = suffix.matches(".*[.](csv|xls|xlsx)");
                        Runnable pick = () -> {
                            if (name.endsWith(".jpg")) invoke(fragment, "processSelectedImage",
                                    new Class[]{android.net.Uri.class, File.class}, uri, null);
                            else invoke(fragment, "prepareAttachment", new Class[]{android.net.Uri.class,
                                    String.class, boolean.class, boolean.class}, uri, name, audio, table);
                        };
                        invoke(fragment, "enqueueFile", new Class[]{boolean.class, Runnable.class}, audio, pick);
                    });
                    awaitUi(screen, () -> field(fragment, "mediaJob") == null);
                    assertTrue(source.delete());
                }
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    for (int i = 0; i < group.length; i++) {
                        if (group[i].endsWith(".jpg")) continue;
                        final int index = i;
                        screen.onActivity(activity -> {
                            var row = activity.<android.view.ViewGroup>findViewById(R.id.attachmentPreview);
                            var card = (android.view.View) row.getChildAt(index).findViewById(R.id.fileArt).getParent();
                            assertTrue(card.performClick());
                        });
                        awaitUi(screen, () -> android.view.inspector.WindowInspector.getGlobalWindowViews()
                                .stream().anyMatch(view -> readerReady(view, group[index])));
                        instrument.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                        instrument.waitForIdleSync();
                    }
                }
                screen.onActivity(activity -> {
                    var preview = activity.<android.view.ViewGroup>findViewById(R.id.attachmentPreview);
                    assertEquals(java.util.Arrays.toString(group), group.length, preview.getChildCount());
                    activity.<android.widget.EditText>findViewById(R.id.etMessage).setText("Attachment sample");
                    activity.findViewById(R.id.btnSend).performClick();
                });
                awaitUi(screen, () -> session.getActiveMessages().size() == group.length + 1);
            }
        } finally {
            instrument.runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void threeFilesUseOneRequestAndKeepSources() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        com.google.firebase.auth.FirebaseAuth auth = com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get());
        com.google.android.gms.tasks.Tasks.await(auth.createUserWithEmailAndPassword(
                java.util.UUID.randomUUID() + "@example.test", "synthetic-password"), 15, java.util.concurrent.TimeUnit.SECONDS);
        File source = new File(SyntheticAttachmentProvider.directory(context), "provider.txt");
        try (FileOutputStream output = new FileOutputStream(source)) {
            output.write("Synthetic document".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager session =
                com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager.getInstance();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            TextDoc fragment = awaitTextDoc(screen);
            screen.onActivity(activity -> activity.findViewById(R.id.btnNewChat).performClick());
            screen.onActivity(activity -> {
                setField(fragment, "pickerChat", field(fragment, "currentChatId"));
                for (int i = 0; i < 4; i++) {
                    String name = "doc" + i + ".txt";
                    Runnable pick = () -> invoke(fragment, "prepareAttachment",
                            new Class[]{android.net.Uri.class, String.class, boolean.class, boolean.class},
                            SyntheticAttachmentProvider.fileUri("provider.txt", name, "18"), name, false, false);
                    invoke(fragment, "enqueueFile", new Class[]{boolean.class, Runnable.class}, false, pick);
                }
            });
            awaitUi(screen, () -> field(fragment, "mediaJob") == null);
            screen.onActivity(activity -> {
                android.view.ViewGroup preview = activity.findViewById(R.id.attachmentPreview);
                assertEquals(3, preview.getChildCount());
                assertEquals("doc2.txt", field(fragment, "selectedFileName"));
                assertTrue(preview.getChildAt(1).findViewById(R.id.removeAttachment).performClick());
                assertEquals(2, preview.getChildCount());
                assertEquals("doc0.txt", preview.getChildAt(0).<android.widget.TextView>findViewById(R.id.attachmentName).getText().toString());
                assertEquals("doc2.txt", preview.getChildAt(1).<android.widget.TextView>findViewById(R.id.attachmentName).getText().toString());
                invoke(fragment, "prepareAttachment",
                        new Class[]{android.net.Uri.class, String.class, boolean.class, boolean.class},
                        SyntheticAttachmentProvider.fileUri("provider.txt", "last.txt", "18"), "last.txt", false, false);
            });
            awaitUi(screen, () -> field(fragment, "mediaJob") == null);
            screen.onActivity(activity -> {
                android.view.ViewGroup preview = activity.findViewById(R.id.attachmentPreview);
                assertEquals(3, preview.getChildCount());
                activity.<android.widget.EditText>findViewById(R.id.etMessage).setText("Three documents");
                activity.findViewById(R.id.btnSend).performClick();
                assertEquals(0, preview.getChildCount());
            });
            awaitUi(screen, () -> session.getActiveMessages().size() == 4);
            assertTrue(source.exists());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(session::clearSession);
            auth.signOut();
            source.delete();
        }
    }

    @Test public void pdfStagingHonorsTheTotalCacheCapAndRemovesPartialCopies() throws Exception {
        File cache = new File(context.getCacheDir(), "chat-attachments");
        assertTrue(cache.isDirectory() || cache.mkdirs());
        File source = new File(SyntheticAttachmentProvider.directory(context), "budget-test.pdf");
        File filler = File.createTempFile("crux-pdf-budget-", ".pdf", cache);
        var input = SyntheticAttachmentProvider.fileUri("budget-test.pdf", "budget-test.pdf", "1");
        File staged = null;
        try {
            byte[] pdf = "%PDF-1.7\n% synthetic cache fixture\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            try (FileOutputStream out = new FileOutputStream(source)) {
                out.write(pdf);
            }
            try (java.io.RandomAccessFile out = new java.io.RandomAccessFile(filler, "rw")) {
                out.setLength(32L * 1024 * 1024 - 8);
            }
            var before = java.util.Objects.requireNonNull(cache.list()).length;
            try {
                com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.stage(context, input,
                        AttachmentFormat.PDF, 8L * 1024 * 1024);
                fail("A PDF must not exceed the remaining cache budget");
            } catch (com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.TooLarge expected) {
                assertEquals(before, java.util.Objects.requireNonNull(cache.list()).length);
            }
            assertTrue(filler.delete());
            staged = com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.stage(context, input,
                    AttachmentFormat.PDF, 8L * 1024 * 1024);
            assertEquals(pdf.length, staged.length());
            assertTrue(source.isFile());
        } finally {
            filler.delete();
            if (staged != null) staged.delete();
            source.delete();
        }
    }

    @Test public void measureNearLimitPdfStagingCost() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(
                InstrumentationRegistry.getArguments().getString("frameProbe")));
        File source = new File(SyntheticAttachmentProvider.directory(context), "perf-test.pdf");
        long bytes = 8L * 1024 * 1024;
        long[] samples = new long[20];
        try {
            var pdf = new android.graphics.pdf.PdfDocument();
            try {
                for (int i = 1; i <= 12; i++) {
                    var page = pdf.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(612, 792, i).create());
                    page.getCanvas().drawText("Synthetic PDF page " + i, 30, 60, new android.graphics.Paint());
                    pdf.finishPage(page);
                }
                try (FileOutputStream out = new FileOutputStream(source)) { pdf.writeTo(out); }
            } finally {
                pdf.close();
            }
            try (var out = new java.io.RandomAccessFile(source, "rw")) {
                out.seek(out.length());
                byte[] comment = ("% " + "x".repeat(510) + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                while (out.getFilePointer() + comment.length < bytes) out.write(comment);
                out.write("\n%%EOF\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            }
            var uri = SyntheticAttachmentProvider.fileUri("perf-test.pdf", "perf-test.pdf", null);
            for (int i = 0; i < samples.length; i++) {
                long started = SystemClock.elapsedRealtimeNanos();
                File staged = com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentInput.stage(
                        context, uri, AttachmentFormat.PDF, bytes);
                samples[i] = SystemClock.elapsedRealtimeNanos() - started;
                try {
                    assertEquals(source.length(), staged.length());
                } finally {
                    staged.delete();
                }
            }
            java.util.Arrays.sort(samples);
            android.util.Log.i("CruxFrameProbe", String.format(java.util.Locale.ROOT,
                    "pdfStage bytes=%d samples=%d p50Ms=%.3f p95Ms=%.3f", source.length(),
                    samples.length, samples[9] / 1e6, samples[18] / 1e6));
        } finally {
            source.delete();
        }
    }

    private void awaitUi(ActivityScenario<HomeActivity> screen, java.util.function.BooleanSupplier ready) {
        long deadline = SystemClock.elapsedRealtime() + 20000;
        boolean[] done = {false};
        while (SystemClock.elapsedRealtime() < deadline) {
            screen.onActivity(activity -> done[0] = ready.getAsBoolean());
            if (done[0]) return;
            SystemClock.sleep(80);
        }
        fail("No attachment UI transition");
    }

    private TextDoc awaitTextDoc(ActivityScenario<HomeActivity> screen) {
        long deadline = SystemClock.elapsedRealtime() + 10_000;
        do {
            final TextDoc[] found = {null};
            screen.onActivity(activity -> {
                NavHostFragment nav = (NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host_fragment);
                if (nav == null) return;
                List<Fragment> children = nav.getChildFragmentManager().getFragments();
                if (!children.isEmpty() && children.get(0) instanceof TextDoc) {
                    found[0] = (TextDoc) children.get(0);
                }
            });
            if (found[0] != null) return found[0];
            SystemClock.sleep(75);
        } while (SystemClock.elapsedRealtime() < deadline);
        fail("TextDoc did not become available");
        return null;
    }

    private File newCameraFile() throws Exception {
        File directory = new File(context.getCacheDir(), "chat-attachments");
        if (!directory.isDirectory()) directory.mkdirs();
        return File.createTempFile("crux-camera-", ".jpg", directory);
    }

    private void setCameraPath(String path) {
        context.getSharedPreferences("CameraPrefs", Context.MODE_PRIVATE)
                .edit().putString("currentPhotoPath", path).commit();
    }

    private static File restore(TextDoc fragment) {
        return (File) invoke(fragment, "restoreCameraFile", new Class[]{});
    }

    private static void assertNullRestore(TextDoc fragment) {
        assertEquals(null, restore(fragment));
    }

    private static Object invoke(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Method method = TextDoc.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(target, args);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static Object field(Object target, String name) {
        try {
            Field field = TextDoc.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field field = TextDoc.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
    @Test public void captureWaitsForLateWriteAndRejectsUnownedFiles() throws Exception {
        File photo = newCameraFile();
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(80, 60, android.graphics.Bitmap.Config.ARGB_8888);
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            java.util.concurrent.Future<byte[]> result = executor.submit(() ->
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.ImageUtil.processCapture(context, photo));
            SystemClock.sleep(180);
            try (FileOutputStream out = new FileOutputStream(photo)) {
                assertTrue(b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out));
            }
            assertNotNull(result.get(4, java.util.concurrent.TimeUnit.SECONDS));
            assertTrue(photo.isFile());
            assertEquals(null, com.furkanfidanoglu.cruxaisummarize.util.helpers.ImageUtil.processCapture(
                    context, new File(context.getCacheDir(), "outside.jpg")));
        } finally {
            executor.shutdownNow();
            photo.delete();
            b.recycle();
        }
    }
}
