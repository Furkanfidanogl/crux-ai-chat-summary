package com.furkanfidanoglu.cruxaisummarize.network;

import com.furkanfidanoglu.cruxaisummarize.MyApp;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.appcheck.FirebaseAppCheck;

import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class AppVerification {
    private AppVerification() {}

    // Avoid sending a callable with a placeholder token. The server still verifies every call.
    static Task<Void> check() {
        if (MyApp.isLocalDemo()) return Tasks.forResult(null);
        return awaitVerification(FirebaseAppCheck.getInstance().getAppCheckToken(false));
    }

    static Task<Void> awaitVerification(Task<?> token) {
        return Tasks.withTimeout(token, 15, TimeUnit.SECONDS).continueWith(task -> {
            if (!task.isSuccessful()) throw new Failure(task.getException());
            return null;
        });
    }

    static final class Failure extends Exception {
        Failure(Exception cause) { super(cause); }
    }

    public static int message(Exception error, int fallback) {
        if (!(error instanceof Failure)) return fallback;
        Throwable cause = error.getCause();
        for (int depth = 0; cause != null && depth < 5; depth++, cause = cause.getCause()) {
            if (cause instanceof TimeoutException || cause instanceof SocketTimeoutException)
                return R.string.error_timeout;
            if (cause instanceof FirebaseNetworkException || cause instanceof UnknownHostException)
                return R.string.error_internet;
        }
        return R.string.crux_app_verification;
    }
}
