package com.furkanfidanoglu.cruxaisummarize;

import android.app.Application;

import com.google.firebase.FirebaseApp;
import com.google.firebase.appcheck.FirebaseAppCheck;

public class MyApp extends Application {
    public static boolean isLocalDemo() {
        return BuildConfig.DEBUG && "demo-crux-p02".equals(FirebaseApp.getInstance().getOptions().getProjectId());
    }

    @Override
    public void onCreate() {
        super.onCreate();
        com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.restore(this);

        FirebaseApp.initializeApp(this);
        if (!isLocalDemo()) {
            com.google.firebase.firestore.FirebaseFirestore.getInstance().setFirestoreSettings(
                    new com.google.firebase.firestore.FirebaseFirestoreSettings.Builder()
                            .setLocalCacheSettings(com.google.firebase.firestore.MemoryCacheSettings.newBuilder().build())
                            .build());
            AppCheckProviderInstaller.install(FirebaseAppCheck.getInstance());
        }
    }
}
