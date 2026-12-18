package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AttachmentStorageTest {
    private static final String BUCKET = "demo-crux.appspot.com";
    private static final String UID = "user-a";
    private static final String CHAT = "chat-a";
    private static final String MESSAGE = "11111111-1111-4111-8111-111111111111";

    @Test public void currentPathRequiresMatchingBucketAccountChatAndMessage() {
        assertEquals("uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".pdf",
                AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".pdf"),
                        BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download("other-bucket.appspot.com",
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".pdf"),
                BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/user-b/" + CHAT + "/" + MESSAGE + ".pdf"),
                BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/chat-b/" + MESSAGE + ".pdf"),
                BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/22222222-2222-4222-8222-222222222222.pdf"),
                BUCKET, UID, CHAT, MESSAGE));
    }

    @Test public void legacyOwnerScopedPathStaysCompatible() {
        assertEquals("uploads/" + UID + "/legacy.jpg",
                AttachmentStorage.resolveOwnedPath(download(BUCKET, "uploads/" + UID + "/legacy.jpg"),
                        BUCKET, UID, CHAT, MESSAGE));
    }

    @Test public void acceptsGsAndEncodedDownloadUrls() {
        assertEquals("uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".txt",
                AttachmentStorage.resolveOwnedPath("gs://" + BUCKET + "/uploads/" + UID + "/"
                                + CHAT + "/" + MESSAGE + ".txt",
                        BUCKET, UID, CHAT, MESSAGE));
        assertEquals("uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".txt",
                AttachmentStorage.resolveOwnedPath("https://firebasestorage.googleapis.com/v0/b/"
                                + BUCKET + "/o/uploads%2F" + UID + "%2F" + CHAT + "%2F" + MESSAGE
                                + ".txt?alt=media&token=synthetic",
                        BUCKET, UID, CHAT, MESSAGE));
    }

    @Test public void rejectsTraversalMalformedAndForeignShapes() {
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/../user-b/legacy.jpg"),
                BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + "/extra.pdf"),
                BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath("https://example.test/objects/"
                        + UID + "/legacy.jpg", BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(null, BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET, "uploads/" + UID + "/x.pdf"),
                "", UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".pdf"),
                BUCKET, UID, CHAT, ""));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".pdf"),
                BUCKET, "", CHAT, MESSAGE));
    }

    @Test public void extensionMustBelongToTheMessageId() {
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + "x.pdf"),
                BUCKET, UID, CHAT, MESSAGE));
        assertNull(AttachmentStorage.resolveOwnedPath(download(BUCKET,
                        "uploads/" + UID + "/" + CHAT + "/" + MESSAGE + ".pdf.exe"),
                BUCKET, UID, CHAT, MESSAGE));
        assertTrue(AttachmentStorage.attachmentPath(UID, CHAT, MESSAGE, "pdf")
                .startsWith("uploads/" + UID + "/" + CHAT + "/" + MESSAGE + "."));
        assertFalse(AttachmentStorage.attachmentPath(UID, CHAT, MESSAGE, "pdf").contains(".."));
    }

    @Test public void originAndRootAreRequiredEvenForLegacyObjects() {
        String url = download(BUCKET, "uploads/user-a/scan+1.pdf");
        assertEquals("uploads/user-a/scan+1.pdf",
                AttachmentStorage.resolveOwnedPath(url, BUCKET, UID, CHAT, MESSAGE));
        for (String other : new String[]{url.replace("firebasestorage.googleapis.com", "example.test"),
                url.replace("/v0/", "/archive/v0/"), url.replace("https:", "http:")}) {
            assertNull(AttachmentStorage.resolveOwnedPath(other, BUCKET, UID, CHAT, MESSAGE));
        }
    }

    @Test public void playbackAndImagesAreBoundToTheActiveConversation() {
        for (int i = 0; i < 64; i++) {
            String chat = "chat-" + i;
            String id = "item-" + i;
            String path = AttachmentStorage.attachmentPath(UID, chat, id, i % 2 == 0 ? "jpg" : "mp3");
            String url = download(BUCKET, path);
            assertEquals(url, AttachmentStorage.trustedDownload(url, BUCKET, UID, chat, id));
            assertNull(AttachmentStorage.trustedDownload(url, BUCKET, UID, chat + "x", id));
            assertNull(AttachmentStorage.trustedDownload(url, BUCKET, UID + "x", chat, id));
            assertNull(AttachmentStorage.trustedDownload(url, BUCKET, UID, chat, id + "x"));
            assertNull(AttachmentStorage.trustedDownload("gs://" + BUCKET + "/" + path, BUCKET, UID, chat, id));
        }
    }

    private static String download(String bucket, String path) {
        return "https://firebasestorage.googleapis.com/v0/b/" + bucket + "/o/"
                + path.replace("/", "%2F") + "?alt=media&token=synthetic";
    }
}
