package com.furkanfidanoglu.cruxaisummarize.util.managers;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import com.furkanfidanoglu.cruxaisummarize.data.model.FirebaseDB;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;
import com.furkanfidanoglu.cruxaisummarize.data.model.ConversationMemory;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentFormat;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.AttachmentStorage;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Query;
import com.google.firebase.firestore.Source;
import com.google.firebase.firestore.WriteBatch;
import com.google.firebase.storage.FirebaseStorage;
import com.google.firebase.storage.StorageReference;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Locale;

public class FirebaseDBManager {

    private static final String COLLECTION_USERS = "users";
    private final FirebaseFirestore db;
    private final FirebaseStorage storage;
    private static FirebaseDBManager instance;
    private final com.google.firebase.FirebaseApp app;

    public static synchronized FirebaseDBManager getInstance() {
        com.google.firebase.FirebaseApp app = com.google.firebase.FirebaseApp.getInstance();
        if (instance == null || instance.app != app) {
            instance = new FirebaseDBManager(app);
        }
        return instance;
    }

    private FirebaseDBManager(com.google.firebase.FirebaseApp app) {
        this.app = app;
        this.db = FirebaseFirestore.getInstance(app);
        this.storage = FirebaseStorage.getInstance(app);
    }

    com.google.firebase.storage.UploadTask uploadAttachment(FirebaseUser owner, String chatId, String messageId,
            AttachmentFormat format, byte[] bytes, java.io.File file, StorageCallback callback) {
        if (owner != FirebaseAuth.getInstance().getCurrentUser() || format == null
                || (bytes == null && (file == null || !file.isFile()))) {
            callback.onError(com.furkanfidanoglu.cruxaisummarize.R.string.crux_chat_upload_failed);
            return null;
        }
        long size = bytes == null ? file.length() : bytes.length;
        if (size <= 0 || size > AttachmentFormat.MAX_UPLOAD_BYTES) {
            callback.onError(com.furkanfidanoglu.cruxaisummarize.R.string.error_media_too_large);
            return null;
        }
        String path = AttachmentStorage.attachmentPath(owner.getUid(), chatId, messageId, format.extension);
        StorageReference reference = storage.getReference().child(path);
        com.google.firebase.storage.StorageMetadata metadata = new com.google.firebase.storage.StorageMetadata.Builder()
                .setContentType(format.mime).setCustomMetadata("chatId", chatId)
                .setCustomMetadata("messageId", messageId).build();
        com.google.firebase.storage.UploadTask upload = bytes == null
                ? reference.putFile(Uri.fromFile(file), metadata) : reference.putBytes(bytes, metadata);
        upload.addOnSuccessListener(snapshot -> reference.getDownloadUrl()
                .addOnSuccessListener(url -> callback.onSuccess(url.toString()))
                .addOnFailureListener(error -> callback.onError(com.furkanfidanoglu.cruxaisummarize.R.string.crux_chat_upload_failed)));
        upload.addOnFailureListener(error -> callback.onError(com.furkanfidanoglu.cruxaisummarize.R.string.crux_chat_upload_failed));
        return upload;
    }

    private String storageBucket() {
        return storage.getReference().getBucket();
    }

    private static boolean currentSession(FirebaseUser owner) {
        return owner != null && owner == FirebaseAuth.getInstance().getCurrentUser();
    }

    /** The transaction can be retried after reconnect or a partially completed sign-up. */
    public void createUserIfNotExist() {
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        if (owner == null || owner.isAnonymous()) return;
        DocumentReference profile = db.collection(COLLECTION_USERS).document(owner.getUid());
        FirebaseDB newUser = new FirebaseDB(owner.getUid(), owner.getEmail(), Timestamp.now());
        newUser.setUsage_date(getTodayDateString());
        long started = android.os.SystemClock.elapsedRealtime();
        db.runTransaction(transaction -> {
            if (!currentSession(owner)) return null;
            DocumentSnapshot existing = transaction.get(profile);
            if (!currentSession(owner)) return null;
            if (!existing.exists()) {
                transaction.set(profile, newUser);
            } else if (owner.isEmailVerified() && owner.getEmail() != null
                    && !owner.getEmail().equals(existing.getString("email"))) {
                transaction.update(profile, "email", owner.getEmail());
            }
            return null;
        }).addOnCompleteListener(result -> {
            if (com.furkanfidanoglu.cruxaisummarize.BuildConfig.DEBUG) {
                android.util.Log.d("CruxStartup", "profileTransactionMs="
                        + (android.os.SystemClock.elapsedRealtime() - started) + " success=" + result.isSuccessful());
            }
            if (!result.isSuccessful()) android.util.Log.w("CruxProfile", "Profile initialization incomplete");
        });
    }

    /**
     * Deletes a committed attachment only when it belongs to the pinned account and the exact
     * chat/message that produced the URL. A failed context check is reported to the caller instead
     * of being treated as a successful deletion.
     */
    Task<Void> deleteUploadedAttachment(FirebaseUser owner, String chatId, String messageId, String url) {
        if (!currentSession(owner)) {
            return Tasks.forException(new IllegalStateException("Account changed."));
        }
        String path = AttachmentStorage.resolveOwnedPath(url, storageBucket(), owner.getUid(),
                chatId, messageId);
        if (path == null) {
            return Tasks.forException(new IllegalArgumentException("Attachment context mismatch."));
        }
        return deleteStoragePath(path);
    }

    /** Removes the object reserved by a cancelled or failed upload. Missing is already the goal. */
    Task<Void> deleteUncommittedAttachment(FirebaseUser owner, String chatId, String messageId,
                                           AttachmentFormat format) {
        if (format == null) {
            return Tasks.forException(new IllegalArgumentException("Attachment format missing."));
        }
        if (!currentSession(owner)) {
            return Tasks.forException(new IllegalStateException("Account changed."));
        }
        String path = AttachmentStorage.attachmentPath(owner.getUid(), chatId, messageId,
                format.extension);
        return deleteStoragePath(path);
    }

    Task<Void> saveExchange(FirebaseUser owner, String chatId, boolean newChat,
                            MessageModel message, java.util.List<MessageModel> extras, MessageModel reply, ConversationMemory memory,
                            java.util.function.BooleanSupplier canceled) {
        if (owner != FirebaseAuth.getInstance().getCurrentUser()) {
            return Tasks.forException(new IllegalStateException("Account changed."));
        }
        DocumentReference chat = db.collection(COLLECTION_USERS).document(owner.getUid())
                .collection("chats").document(chatId);
        DocumentReference userDoc = chat.collection("messages").document(message.getId());
        DocumentReference replyDoc = chat.collection("messages").document(reply.getId());
        MessageModel preview = historyPreview(chatId, reply);
        return db.runTransaction(tx -> {
            DocumentSnapshot previous = tx.get(chat);
            boolean replyExists = previous.exists() && tx.get(replyDoc).exists();
            if (canceled.getAsBoolean() || owner != FirebaseAuth.getInstance().getCurrentUser()
                    || (!newChat && !previous.exists()) || Boolean.TRUE.equals(previous.getBoolean("deleting"))) {
                throw new com.google.firebase.firestore.FirebaseFirestoreException("Chat unavailable.",
                        com.google.firebase.firestore.FirebaseFirestoreException.Code.CANCELLED);
            }
            if (replyExists) return null;
            tx.set(userDoc, message);
            for (MessageModel extra : extras) tx.set(chat.collection("messages").document(extra.getId()), extra);
            tx.set(replyDoc, reply);
            Timestamp previousTime = previous.getTimestamp("timestamp");
            if (previousTime == null || reply.getTimestamp().compareTo(previousTime) >= 0) {
                tx.set(chat, preview, com.google.firebase.firestore.SetOptions.merge());
                if (memory != null) tx.set(chat, java.util.Collections.singletonMap("conversationMemory", memory),
                        com.google.firebase.firestore.SetOptions.merge());
            }
            return null;
        });
    }

    public static MessageModel historyPreview(String chatId, MessageModel reply) {
        String text = ChatContext.historyTitle(reply.getContent());
        String title = ChatContext.clip(text, 48);
        if (title.length() < text.length()) title += "…";
        return new MessageModel(chatId, "history", title, "TEXT", reply.getTimestamp());
    }

    private static final int HISTORY_PAGE_SIZE = 24;

    public void getUserChats(DocumentSnapshot cursor, ChatListCallback callback) {
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        if (owner == null) {
            callback.onError("Authentication required");
            return;
        }

        com.google.firebase.firestore.Query page = db.collection(COLLECTION_USERS)
                .document(owner.getUid()).collection("chats")
                .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(HISTORY_PAGE_SIZE);
        if (cursor != null) page = page.startAfter(cursor);
        page.get().addOnSuccessListener(snapshot -> {
            if (!currentSession(owner)) return;
            if (snapshot.getMetadata().isFromCache() && snapshot.isEmpty()) {
                callback.onError("History unavailable");
                return;
            }
            List<MessageModel> entries = new ArrayList<>();
            for (DocumentSnapshot doc : snapshot) {
                if (Boolean.TRUE.equals(doc.getBoolean("deleting"))) continue;
                MessageModel item = doc.toObject(MessageModel.class);
                if (item == null) continue;
                item.setId(doc.getId());
                entries.add(item);
            }
            DocumentSnapshot next = snapshot.size() == HISTORY_PAGE_SIZE
                    ? snapshot.getDocuments().get(snapshot.size() - 1) : null;
            callback.onSuccess(entries, next);
        }).addOnFailureListener(error -> {
            if (currentSession(owner)) callback.onError("History unavailable");
        });
    }

    // 🔥🔥🔥 TEKLİ SİLME (GÜVENLİ) 🔥🔥🔥
    public void deleteChat(String chatId, DeleteCallback callback) {
        FirebaseUser firebaseUser = FirebaseAuth.getInstance().getCurrentUser();
        if (firebaseUser == null) {
            callback.onError("User not authenticated");
            return;
        }

        // SADECE CHAT REFERANSI
        DocumentReference chatRef = db.collection(COLLECTION_USERS)
                .document(firebaseUser.getUid())
                .collection("chats")
                .document(chatId);

        chatRef.update("deleting", true)
                .onSuccessTask(unused -> deleteChatPage(firebaseUser, chatRef))
                .addOnSuccessListener(unused -> callback.onSuccess())
                .addOnFailureListener(error -> callback.onError(error.getMessage()));
    }

    private Task<Void> deleteChatPage(FirebaseUser owner, DocumentReference chat) {
        if (!currentSession(owner)) {
            return Tasks.forException(new IllegalStateException("Account changed."));
        }
        return chat.collection("messages").limit(400)
                .get(com.google.firebase.firestore.Source.SERVER).onSuccessTask(page -> {
                    if (!currentSession(owner)) {
                        return Tasks.forException(new IllegalStateException("Account changed."));
                    }
                    if (page.isEmpty()) return chat.set(java.util.Collections.singletonMap("deleting", true));
                    WriteBatch batch = db.batch();
                    List<Task<Void>> attachments = new ArrayList<>();
                    for (DocumentSnapshot doc : page) {
                        // A malformed legacy text field must not block removal of valid attachments.
                        for (String field : new String[]{"imageUrl", "audioUrl", "docUrl"}) {
                            Object url = doc.get(field);
                            if (url instanceof String) {
                                attachments.add(deleteFileTask(owner, chat.getId(), doc.getId(), (String) url));
                            }
                        }
                        batch.delete(doc.getReference());
                    }
                    return Tasks.whenAll(attachments).onSuccessTask(unused -> {
                        if (!currentSession(owner)) {
                            return Tasks.forException(new IllegalStateException("Account changed."));
                        }
                        return batch.commit();
                    }).onSuccessTask(unused -> deleteChatPage(owner, chat));
                });
    }

    private static final class ClearNotStarted extends Exception {}

    private FirebaseUser clearingOwner;
    private Task<Void> clearing;

    // A request belongs to one account. Freeze the exact IDs before the first
    // destructive write. A restart must never clear newer conversations.
    private SharedPreferences clearJournal() {
        return app.getApplicationContext().getSharedPreferences("history-clear", Context.MODE_PRIVATE);
    }

    public synchronized Task<Void> pendingClear(FirebaseUser owner) {
        return owner != null && owner == clearingOwner ? clearing : null;
    }

    public synchronized Task<Void> resumeClear(FirebaseUser owner) {
        if (!currentSession(owner)) return null;
        if (pendingClear(owner) != null) return clearing;
        String uid = owner.getUid();
        long cutoff = clearJournal().getLong("start:" + uid, 0);
        if (cutoff == 0) return null;
        return startClear(owner, cutoff, true);
    }

    public synchronized void deleteAllHistory(DeleteCallback callback) {
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        if (owner == null) {
            callback.onError("User not authenticated.");
            return;
        }
        if (pendingClear(owner) == null) {
            startClear(owner, System.currentTimeMillis(), false);
        }
        clearing.addOnSuccessListener(unused -> callback.onSuccess())
                .addOnFailureListener(error -> {
                    if (error instanceof ClearNotStarted) callback.onNotStarted();
                    else callback.onError("History cleanup incomplete.");
                });
    }

    private Task<Void> startClear(FirebaseUser owner, long cutoff, boolean resume) {
        String uid = owner.getUid();
        String start = "start:" + uid;
        String targets = "targets:" + uid;
        SharedPreferences journal = clearJournal();
        clearingOwner = owner;
        Set<String> saved = resume ? journal.getStringSet(targets, null) : null;
        Task<Void> work;
        if (saved != null) {
            work = purgeHistory(owner, new ArrayList<>(saved), 0);
        } else {
            // Keep the previous request intact if a second attempt starts offline.
            boolean fresh = !resume && !journal.contains(start);
            if (fresh && !journal.edit().putLong(start, cutoff).commit()) {
                journal.edit().remove(start).apply();
                work = Tasks.forException(new ClearNotStarted());
            } else {
                ArrayList<String> ids = new ArrayList<>();
                work = collectHistory(owner, null, cutoff, ids)
                        .continueWithTask(result -> {
                            if (!result.isSuccessful()) {
                                if (fresh && currentSession(owner)) journal.edit().remove(start).apply();
                                throw new ClearNotStarted();
                            }
                            // Large histories can have thousands of IDs. Flush them off the UI thread.
                            return Tasks.call(java.util.concurrent.ForkJoinPool.commonPool(), () -> {
                                if (!currentSession(owner) || !journal.edit().putLong(start, cutoff)
                                        .putStringSet(targets, new HashSet<>(ids)).commit()) {
                                    throw new IllegalStateException("Cannot persist history cleanup.");
                                }
                                return true;
                            }).onSuccessTask(ready -> purgeHistory(owner, ids, 0));
                        });
            }
        }
        clearing = work.onSuccessTask(unused -> {
            if (currentSession(owner) && journal.getLong(start, 0) == cutoff) {
                journal.edit().remove(start).remove(targets).apply();
            }
            return Tasks.forResult(null);
        });
        clearing.addOnCompleteListener(done -> {
            synchronized (FirebaseDBManager.this) {
                if (clearing == done) {
                    clearing = null;
                    clearingOwner = null;
                }
            }
        });
        return clearing;
    }

    private Task<Void> collectHistory(FirebaseUser owner, DocumentSnapshot cursor, long cutoff,
                                      List<String> ids) {
        if (!currentSession(owner)) return Tasks.forException(new IllegalStateException("Account changed."));
        Query query = db.collection(COLLECTION_USERS).document(owner.getUid()).collection("chats")
                .orderBy(com.google.firebase.firestore.FieldPath.documentId()).limit(50);
        if (cursor != null) query = query.startAfter(cursor);
        return query.get(Source.SERVER).onSuccessTask(page -> {
            for (DocumentSnapshot chat : page) {
                // Completed tombstones block delayed writes and hold no user content.
                if (Boolean.TRUE.equals(chat.get("deleting")) && chat.getData().size() == 1) continue;
                Object stamp = chat.get("timestamp");
                if (stamp instanceof Timestamp && ((Timestamp) stamp).toDate().getTime() > cutoff) continue;
                ids.add(chat.getId());
            }
            return page.size() < 50 ? Tasks.forResult(null)
                    : collectHistory(owner, page.getDocuments().get(page.size() - 1), cutoff, ids);
        });
    }

    private Task<Void> purgeHistory(FirebaseUser owner, List<String> ids, int offset) {
        if (!currentSession(owner)) return Tasks.forException(new IllegalStateException("Account changed."));
        if (offset >= ids.size()) return Tasks.forResult(null);
        var chats = db.collection(COLLECTION_USERS).document(owner.getUid()).collection("chats");
        WriteBatch batch = db.batch();
        Map<String, Object> marker = new HashMap<>();
        marker.put("deleting", true);
        marker.put("cleanupPending", true);
        int end = Math.min(offset + 400, ids.size());
        for (int i = offset; i < end; i++) {
            batch.set(chats.document(ids.get(i)), marker);
        }
        // Remove all previews and conversation memory before the slower media deletes.
        return batch.commit().onSuccessTask(unused -> end < ids.size()
                ? purgeHistory(owner, ids, end) : deleteContents(owner, ids, 0));
    }

    private Task<Void> deleteContents(FirebaseUser owner, List<String> ids, int offset) {
        var chats = db.collection(COLLECTION_USERS).document(owner.getUid()).collection("chats");
        List<Task<Void>> tasks = new ArrayList<>();
        int end = Math.min(offset + 4, ids.size());
        for (int i = offset; i < end; i++) {
            tasks.add(deleteChatPage(owner, chats.document(ids.get(i))));
        }
        return Tasks.whenAll(tasks).onSuccessTask(unused -> end < ids.size()
                ? deleteContents(owner, ids, end) : Tasks.forResult(null));
    }

    // Storage deletion always uses a canonical path rooted at the app's own bucket. A URL can only
    // contribute a path after the account, bucket and chat/message context have been verified.
    private Task<Void> deleteStoragePath(String path) {
        StorageReference ref = storage.getReference().child(path);
        return ref.delete().continueWithTask(task -> task.isSuccessful() || objectMissing(task.getException())
                ? Tasks.forResult(null) : task);
    }

    private Task<Void> deleteFileTask(FirebaseUser owner, String chatId, String messageId, String url) {
        if (!currentSession(owner)) {
            return Tasks.forException(new IllegalStateException("Account changed."));
        }
        String path = AttachmentStorage.resolveOwnedPath(url, storageBucket(), owner.getUid(),
                chatId, messageId);
        if (path == null) {
            // A foreign or mismatched URL is not ours to delete. Skipping it keeps a malicious or
            // corrupt message document from deleting another chat's object, while the message
            // document itself can still be removed.
            Log.w("CruxStorage", "Skipped attachment outside the expected account, chat or message.");
            return Tasks.forResult(null);
        }
        return deleteStoragePath(path);
    }

    private static boolean objectMissing(Exception error) {
        return error instanceof com.google.firebase.storage.StorageException
                && ((com.google.firebase.storage.StorageException) error).getErrorCode()
                == com.google.firebase.storage.StorageException.ERROR_OBJECT_NOT_FOUND;
    }

    private static final int MESSAGE_PAGE_SIZE = 96;

    public static final class MessageCursor {
        private final DocumentSnapshot after;
        private final boolean undated;

        private MessageCursor(DocumentSnapshot after, boolean undated) {
            this.after = after;
            this.undated = undated;
        }
    }

    public void getMessages(String chatId, MessageCursor cursor, MessagesCallback callback) {
        FirebaseUser owner = FirebaseAuth.getInstance().getCurrentUser();
        if (owner == null) {
            callback.onError("Authentication required.");
            return;
        }
        DocumentReference chat = db.collection(COLLECTION_USERS).document(owner.getUid())
                .collection("chats").document(chatId);
        Query history = chat.collection("messages");
        if (cursor != null) {
            readMessagePage(owner, history, cursor, null, callback);
            return;
        }
        chat.get().addOnSuccessListener(parent -> {
            if (!currentSession(owner)) return;
            if (!parent.exists() || Boolean.TRUE.equals(parent.getBoolean("deleting"))) {
                callback.onError("Chat unavailable.");
                return;
            }
            readMessagePage(owner, history, null, readConversationMemory(parent), callback);
        }).addOnFailureListener(error -> messageReadFailed(owner, callback));
    }

    private ConversationMemory readConversationMemory(DocumentSnapshot parent) {
        try {
            return parent.get("conversationMemory", ConversationMemory.class);
        } catch (RuntimeException malformed) {
            Log.w("CruxChat", "Older context unavailable.");
            return null;
        }
    }

    private void readMessagePage(FirebaseUser owner, Query history, MessageCursor cursor,
                                 ConversationMemory memory, MessagesCallback callback) {
        boolean undated = cursor != null && cursor.undated;
        // Legacy fallback scans by ascending document ID, which Firestore supports without a field sort.
        Query query = undated ? history.orderBy(com.google.firebase.firestore.FieldPath.documentId())
                : history.orderBy("timestamp", Query.Direction.DESCENDING);
        if (cursor != null && cursor.after != null) query = query.startAfter(cursor.after);
        query.limit(MESSAGE_PAGE_SIZE + 1).get(cursor == null ? Source.DEFAULT : Source.SERVER)
                .addOnSuccessListener(result -> {
                    if (!currentSession(owner)) return;
                    var docs = result.getDocuments();
                    boolean more = docs.size() > MESSAGE_PAGE_SIZE;
                    if (result.getMetadata().isFromCache()) {
                        if (docs.isEmpty()) {
                            messageReadFailed(owner, callback);
                        } else {
                            int size = Math.min(docs.size(), MESSAGE_PAGE_SIZE);
                            deliverMessages(docs.subList(0, size), false, memory,
                                    new MessageCursor(docs.get(size - 1), false), callback);
                        }
                        return;
                    }
                    if (cursor == null && !more) {
                        // Preserve legacy undated messages in small histories without unbounded reads.
                        history.limit(MESSAGE_PAGE_SIZE + 1).get().addOnSuccessListener(probe -> {
                            if (!currentSession(owner)) return;
                            if (probe.size() <= MESSAGE_PAGE_SIZE) {
                                deliverMessages(probe.getDocuments(), false, memory, null, callback);
                            } else {
                                deliverMessages(docs, false, memory, new MessageCursor(null, true), callback);
                            }
                        }).addOnFailureListener(error -> messageReadFailed(owner, callback));
                        return;
                    }
                    int size = Math.min(docs.size(), MESSAGE_PAGE_SIZE);
                    MessageCursor next = more ? new MessageCursor(docs.get(size - 1), undated)
                            : undated ? null : new MessageCursor(null, true);
                    List<DocumentSnapshot> page = docs.subList(0, size);
                    deliverMessages(page, undated, memory, next, callback);
                }).addOnFailureListener(error -> {
                    if (error instanceof com.google.firebase.firestore.FirebaseFirestoreException) {
                        Log.w("CruxChat", "Message page unavailable: "
                                + ((com.google.firebase.firestore.FirebaseFirestoreException) error).getCode());
                    }
                    messageReadFailed(owner, callback);
                });
    }

    private void deliverMessages(List<DocumentSnapshot> docs, boolean undated, ConversationMemory memory,
                                 MessageCursor next, MessagesCallback callback) {
        List<MessageModel> list = new ArrayList<>();
        for (DocumentSnapshot doc : docs) {
            if (undated && doc.contains("timestamp")) continue;
            MessageModel item = doc.toObject(MessageModel.class);
            if (item == null) continue;
            item.normalizeLegacy(doc.getId());
            list.add(item);
        }
        list.sort(java.util.Comparator.comparing(MessageModel::getTimestamp,
                java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()))
                .thenComparing(MessageModel::getId));
        // The scan moves forward by ID, while older pages are prepended.
        if (undated) java.util.Collections.reverse(list);
        callback.onSuccess(list, memory, next);
    }

    private void messageReadFailed(FirebaseUser owner, MessagesCallback callback) {
        if (currentSession(owner)) callback.onError("Conversation unavailable.");
    }

    private String getTodayDateString() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public interface MessagesCallback {
        void onSuccess(List<MessageModel> messages, ConversationMemory memory, MessageCursor cursor);

        void onError(String error);
    }

    public interface ChatListCallback {
        void onSuccess(List<MessageModel> chatList, DocumentSnapshot cursor);

        void onError(String error);
    }

    public interface DeleteCallback {
        default void onNotStarted() { onError("History cleanup did not start."); }
        void onSuccess();

        void onError(String error);
    }

    public interface StorageCallback {
        void onSuccess(String mediaUrl);

        void onError(@androidx.annotation.StringRes int label);
    }
}
