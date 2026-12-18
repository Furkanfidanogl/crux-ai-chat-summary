package com.furkanfidanoglu.cruxaisummarize;

import android.app.Application;
import androidx.test.runner.AndroidJUnitRunner;

/** Install demo options before MyApp runs (debug disables FirebaseInitProvider). Never replace a live default app. */
public final class LocalRunner extends AndroidJUnitRunner {
    @Override public void callApplicationOnCreate(Application app) {
        DemoFirebase.initialize(app);
        super.callApplicationOnCreate(app);

    }
}
