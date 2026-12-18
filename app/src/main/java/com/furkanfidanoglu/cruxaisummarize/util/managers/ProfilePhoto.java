package com.furkanfidanoglu.cruxaisummarize.util.managers;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.Uri;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.ImageUtil;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.Blob;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;

import java.io.IOException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ProfilePhoto {
    private static final int MAX_BYTES = 65_536;
    private static final ExecutorService ENCODER = Executors.newSingleThreadExecutor();

    // Accessed from the main thread. An upload can outlive a settings view.
    private static final Map<FirebaseUser, Task<?>> WRITES = Collections.synchronizedMap(new IdentityHashMap<>());

    private ProfilePhoto() {}

    public static Task<?> pendingWrite(FirebaseUser owner) {
        return WRITES.get(owner);
    }

    private static <T> Task<T> track(FirebaseUser owner, Task<T> write) {
        WRITES.put(owner, write);
        write.addOnCompleteListener(done -> {
            WRITES.remove(owner, done);
        });
        return write;
    }

    public static Task<byte[]> load(FirebaseUser owner) {
        if (!current(owner)) return Tasks.forResult(null);
        return document(owner).get(Source.SERVER).onSuccessTask(snapshot -> {
            if (!current(owner)) return Tasks.forResult(null);
            if (!snapshot.exists()) return Tasks.forResult(null);
            Object value = snapshot.get("jpeg");
            if (!(value instanceof Blob)) return Tasks.forException(new IOException("Invalid avatar"));
            byte[] bytes = ((Blob) value).toBytes();
            return Tasks.call(ENCODER, () -> {
                if (bytes.length == 0 || bytes.length > MAX_BYTES) throw new IOException("Invalid avatar size");
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
                if (!("image/jpeg".equals(bounds.outMimeType)
                        && bounds.outWidth > 0 && bounds.outWidth <= ImageUtil.PROFILE_EDGE
                        && bounds.outHeight > 0 && bounds.outHeight <= ImageUtil.PROFILE_EDGE
                )) throw new IOException("Invalid avatar dimensions");
                return bytes;
            });
        });
    }

    public static Task<byte[]> save(Context context, FirebaseUser owner, Uri source) {
        if (!current(owner) || !"content".equals(source.getScheme())) {
            return Tasks.forException(new IOException("Photo unavailable"));
        }
        Context app = context.getApplicationContext();
        return track(owner, Tasks.call(ENCODER, () -> {
            if (!current(owner)) throw new IOException("Account changed");
            byte[] jpeg = ImageUtil.processProfileImage(app, source);
            if (jpeg == null || jpeg.length > MAX_BYTES) throw new IOException("Photo could not be prepared");
            return jpeg;
        }).onSuccessTask(jpeg -> {
            if (!current(owner)) return Tasks.forException(new IOException("Account changed"));
            return document(owner).set(Collections.singletonMap("jpeg", Blob.fromBytes(jpeg)))
                    .onSuccessTask(unused -> Tasks.forResult(jpeg));
        }));
    }

    public static Task<Void> remove(FirebaseUser owner) {
        if (!current(owner)) return Tasks.forException(new IOException("Account changed"));
        return track(owner, document(owner).delete());
    }

    private static boolean current(FirebaseUser owner) {
        return owner != null && owner == FirebaseAuth.getInstance().getCurrentUser();
    }

    private static DocumentReference document(FirebaseUser owner) {
        return FirebaseFirestore.getInstance().collection("users").document(owner.getUid())
                .collection("private").document("avatar");
    }
}
