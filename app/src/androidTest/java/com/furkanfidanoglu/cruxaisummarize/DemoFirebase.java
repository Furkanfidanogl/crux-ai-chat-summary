package com.furkanfidanoglu.cruxaisummarize;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.Source;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.storage.FirebaseStorage;

/** One default app per test process. All Firestore traffic uses the local reconnect proxy. */
public final class DemoFirebase {
    private static FirebaseApp shared;
    public static synchronized FirebaseApp get() {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("localChat"))) {
            throw new IllegalStateException("Requires local chat fixture");
        }
        if (shared != null) return shared;
        FirebaseApp app = FirebaseApp.getInstance();
        if (!"demo-crux-p02".equals(app.getOptions().getProjectId())) throw new IllegalStateException();
        shared = app;
        return app;
    }

    static void initialize(android.content.Context context) {
        FirebaseOptions options = new FirebaseOptions.Builder()
                .setProjectId("demo-crux-p02")
                .setApplicationId("1:1234567890:android:localfixture")
                // Firebase Installations validates the key shape before the callable can run.
                .setApiKey("AIza" + new String(new char[35]).replace('\0', '0'))
                .setStorageBucket("demo-crux-p02.appspot.com")
                .build();
        FirebaseApp app = FirebaseApp.initializeApp(
                context, options);
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        auth.useEmulator("127.0.0.1", 9099);
        // The device can outlive a restarted demo server. Never carry a stale synthetic
        // user into the first activity and trigger a redirect during its initial layout.
        if (auth.getCurrentUser() != null) auth.signOut();
        FirebaseFirestore.getInstance(app).setFirestoreSettings(
                new com.google.firebase.firestore.FirebaseFirestoreSettings.Builder()
                        .setLocalCacheSettings(com.google.firebase.firestore.MemoryCacheSettings.newBuilder().build())
                        .build());
        FirebaseFirestore.getInstance(app).useEmulator("127.0.0.1", 18080);
        FirebaseFunctions.getInstance(app).useEmulator("127.0.0.1", 5001);
        FirebaseStorage.getInstance(app).useEmulator("127.0.0.1", 9199);
    }
}
