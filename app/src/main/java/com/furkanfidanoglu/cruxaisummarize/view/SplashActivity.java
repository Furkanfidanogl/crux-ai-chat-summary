package com.furkanfidanoglu.cruxaisummarize.view;

import android.content.Intent;
import android.os.Bundle;

import androidx.activity.EdgeToEdge;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.BaseActivity;
import com.google.firebase.auth.FirebaseAuth;

public class SplashActivity extends BaseActivity {
    static void revealWordmark(android.app.Activity activity, int id, Bundle savedState) {
        if (savedState != null || !activity.getIntent().getBooleanExtra("cruxLaunch", false)
                || !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        activity.getIntent().removeExtra("cruxLaunch");
        android.view.View logo = activity.findViewById(id);
        if (logo == null) return;
        logo.setScaleX(1.12f);
        logo.setScaleY(1.12f);
        logo.setAlpha(0.8f);
        logo.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }

    private static final long SPLASH_MS = 2_000L;
    private long endTime;
    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable open;

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putLong("endTime", endTime);
    }

    @Override protected void onResume() {
        super.onResume();
        timer.postDelayed(open, Math.max(0, endTime - android.os.SystemClock.elapsedRealtime()));
    }

    @Override protected void onPause() {
        timer.removeCallbacks(open);
        super.onPause();
    }

    private FirebaseAuth auth;
    Intent intent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        androidx.core.splashscreen.SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_splash);

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout() | WindowInsetsCompat.Type.ime());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });

        auth = FirebaseAuth.getInstance();

        long now = android.os.SystemClock.elapsedRealtime();
        endTime = savedInstanceState == null ? now + SPLASH_MS : Math.min(now + SPLASH_MS, savedInstanceState.getLong("endTime", now));
        open = () -> {
            if (isFinishing() || isDestroyed()) return;
            if (auth.getCurrentUser() != null) {
                intent = new Intent(SplashActivity.this, HomeActivity.class);
            } else {
                intent = new Intent(SplashActivity.this, MainActivity.class);
            }
            intent.putExtra("cruxLaunch", true);
            startActivity(intent);
            finish();
        };
        android.view.View brand = findViewById(R.id.cruxWordmark);
        if (savedInstanceState == null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            brand.setAlpha(0f);
            brand.setTranslationY(10 * getResources().getDisplayMetrics().density);
            brand.animate().alpha(1f).translationY(0).setDuration(360)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .start();
        }
    }
}