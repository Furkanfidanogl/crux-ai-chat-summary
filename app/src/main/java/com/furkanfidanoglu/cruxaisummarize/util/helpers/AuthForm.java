package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.util.Patterns;
import androidx.credentials.exceptions.NoCredentialException;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.auth.FirebaseAuthUserCollisionException;

public final class AuthForm {
    private AuthForm() {}

    public static void exposeErrors(com.google.android.material.textfield.TextInputLayout layout) {
        layout.setErrorAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        layout.setTextInputAccessibilityDelegate(
                new com.google.android.material.textfield.TextInputLayout.AccessibilityDelegate(layout) {
                    @Override public void onInitializeAccessibilityNodeInfo(android.view.View host,
                            androidx.core.view.accessibility.AccessibilityNodeInfoCompat info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        CharSequence error = layout.getError();
                        if (!android.text.TextUtils.isEmpty(error)) {
                            info.setContentInvalid(true);
                            info.setError(error);
                        }
                    }
                });
    }

    public static String email(CharSequence value) {
        return value.toString().trim();
    }

    public static boolean validEmail(String email) {
        return Patterns.EMAIL_ADDRESS.matcher(email).matches();
    }

    public static int errorLabel(Exception error, int fallback) {
        if (error instanceof NoCredentialException) return R.string.crux_no_google_account;
        if (error instanceof FirebaseNetworkException) return R.string.crux_auth_network;
        if (error instanceof FirebaseAuthUserCollisionException) return R.string.crux_auth_collision;
        return fallback;
    }
}
