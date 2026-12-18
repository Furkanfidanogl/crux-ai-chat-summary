package com.furkanfidanoglu.cruxaisummarize.view;

import android.content.Intent;
import android.content.IntentSender;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckedTextView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.navigation.NavOptions;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.BaseActivity;
import com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager;
import com.google.firebase.auth.FirebaseAuth;

// 🔥 GÜNCELLEME İÇİN GEREKLİ IMPORTLAR
import com.google.android.play.core.appupdate.AppUpdateInfo;
import com.google.android.play.core.appupdate.AppUpdateManager;
import com.google.android.play.core.appupdate.AppUpdateManagerFactory;
import com.google.android.play.core.install.model.AppUpdateType;
import com.google.android.play.core.install.model.UpdateAvailability;
import com.google.android.gms.tasks.Task;

public class HomeActivity extends BaseActivity {

    @Override public boolean onKeyShortcut(int keyCode, android.view.KeyEvent event) {
        if (keyCode == android.view.KeyEvent.KEYCODE_N
                && event.hasModifiers(android.view.KeyEvent.META_CTRL_ON)
                && event.getRepeatCount() == 0 && drawer != null && !drawer.isDrawerVisible(drawerPanel)) {
            View newChat = findViewById(R.id.btnNewChat);
            if (newChat != null && newChat.isShown() && newChat.isEnabled()) {
                return newChat.performClick();
            }
        }
        return super.onKeyShortcut(keyCode, event);
    }

    private DrawerLayout drawer;
    private View drawerPanel;
    private boolean keyboardVisible;
    private com.google.firebase.auth.FirebaseUser sessionOwner;
    private FirebaseAuth.AuthStateListener sessionListener;
    private boolean leaving;
    private boolean validatingSession;
    private PopupWindow languagePopup;
    private PopupWindow preparedLanguages;
    private com.furkanfidanoglu.cruxaisummarize.databinding.FragmentPlansBinding preparedPlans;

    // Only build static views here. Account, price and credit reads start on actual navigation.
    public com.furkanfidanoglu.cruxaisummarize.databinding.FragmentPlansBinding takePreparedPlans() {
        var result = preparedPlans;
        preparedPlans = null;
        return result;
    }

    private void prepareDrawerActions() {
        if (isFinishing() || isDestroyed() || !drawer.isDrawerOpen(drawerPanel)) return;
        View anchor = findViewById(R.id.drawerLanguage);
        if (languagePopup == null && preparedLanguages == null && anchor.getWidth() > 0)
            preparedLanguages = makeLanguageMenu(anchor);
        drawer.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && drawer.isDrawerOpen(drawerPanel)
                    && preparedPlans == null && languagePopup == null) {
                preparedPlans = com.furkanfidanoglu.cruxaisummarize.databinding.FragmentPlansBinding.inflate(
                        getLayoutInflater(), findViewById(R.id.nav_host_fragment), false);
            }
        }, 90);
    }
    private AppUpdateManager appUpdateManager;
    private static final int UPDATE_REQUEST_CODE = 100;

    private boolean closingAttachments;

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            closingAttachments = false;
            var host = getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
            if (host != null && host.isAdded()) {
                var active = host.getChildFragmentManager().getPrimaryNavigationFragment();
                if (active instanceof com.furkanfidanoglu.cruxaisummarize.fragment.TextDoc) {
                    closingAttachments = ((com.furkanfidanoglu.cruxaisummarize.fragment.TextDoc) active)
                            .dismissAttachmentsOutside(event.getX(), event.getY());
                }
            }
        }
        if (closingAttachments) {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP
                    || event.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) closingAttachments = false;
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        EdgeToEdge.enable(this);

        FirebaseAuth auth = FirebaseAuth.getInstance();
        sessionOwner = auth.getCurrentUser();
        boolean demo = "demo-crux-p02".equals(
                com.google.firebase.FirebaseApp.getInstance().getOptions().getProjectId());
        if (sessionOwner == null && !demo) {
            leaveHome(true);
            return;
        }
        setContentView(R.layout.activity_home);
        SplashActivity.revealWordmark(this, R.id.chatTitle, savedInstanceState);

        if (!demo) {
            appUpdateManager = AppUpdateManagerFactory.create(this);
            checkUpdate();
        }

        configureNavigation();
        if (sessionOwner != null) {
            sessionListener = active -> {
                if (active.getCurrentUser() != sessionOwner) leaveHome(active.getCurrentUser() == null);
            };
            auth.addAuthStateListener(sessionListener);
        }

        if (FirebaseAuth.getInstance().getCurrentUser() != null) {
            FirebaseDBManager.getInstance().createUserIfNotExist();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (leaving || sessionOwner == null || validatingSession) return;
        FirebaseAuth auth = FirebaseAuth.getInstance();
        com.google.firebase.auth.FirebaseUser owner = sessionOwner;
        if (auth.getCurrentUser() != owner) {
            leaveHome(auth.getCurrentUser() == null);
            return;
        }
        validatingSession = true;
        long started = android.os.SystemClock.elapsedRealtime();
        String previousEmail = owner.getEmail();
        owner.reload().addOnCompleteListener(result -> {
            if (com.furkanfidanoglu.cruxaisummarize.BuildConfig.DEBUG) {
                Log.d("CruxStartup", "authReloadMs=" + (android.os.SystemClock.elapsedRealtime() - started)
                        + " success=" + result.isSuccessful());
            }
            validatingSession = false;
            if (isDestroyed() || leaving || auth.getCurrentUser() != owner) return;
            if (result.isSuccessful()) {
                android.widget.TextView email = findViewById(R.id.emailText);
                if (email != null && owner.getEmail() != null) email.setText(owner.getEmail());
                if (owner.isEmailVerified() && !java.util.Objects.equals(previousEmail, owner.getEmail())) {
                    owner.getIdToken(true).addOnSuccessListener(token -> {
                        if (auth.getCurrentUser() == owner && !leaving && !isDestroyed()) {
                            FirebaseDBManager.getInstance().createUserIfNotExist();
                        }
                    });
                }
            }
            if (result.getException() instanceof com.google.firebase.auth.FirebaseAuthInvalidUserException) {
                auth.signOut();
                leaveHome(true);
            }
        });
    }

    private void leaveHome(boolean signedOut) {
        if (leaving || isFinishing() || isDestroyed()) return;
        leaving = true;
        if (languagePopup != null) languagePopup.dismiss();
        if (drawer != null) drawer.setVisibility(View.INVISIBLE);
        com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager.getInstance().clearSession();
        Intent next = new Intent(this, signedOut ? MainActivity.class : HomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(next);
        finish();
    }

    @Override protected void onDestroy() {
        if (languagePopup != null) languagePopup.dismiss();
        if (sessionListener != null) FirebaseAuth.getInstance().removeAuthStateListener(sessionListener);
        super.onDestroy();
    }

    // DrawerLayout already slides on scrim dismissal and hardware Back. Use its own
    // slide for the matching open action too, including on the first frame after launch.
    private boolean slideDrawer() {
        var accessibility = getSystemService(android.view.accessibility.AccessibilityManager.class);
        return android.animation.ValueAnimator.areAnimatorsEnabled()
                || (!accessibility.isEnabled() && !getSystemService(android.os.PowerManager.class).isPowerSaveMode());
    }

    private void configureNavigation() {
        drawer = findViewById(R.id.main);
        drawerPanel = findViewById(R.id.navigationDrawer);
        View content = findViewById(R.id.homeContent);
        View open = findViewById(R.id.openNavigation);
        View close = findViewById(R.id.closeNavigation);
        drawer.setScrimColor(androidx.core.content.ContextCompat.getColor(this, R.color.crux_scrim));
        drawer.setDrawerElevation(0);
        drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawerPanel);
        drawer.setDrawerTitle(GravityCompat.START, getString(R.string.crux_open_navigation));
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
        }
        ViewCompat.setOnApplyWindowInsetsListener(drawer, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            keyboardVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            content.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime));
            drawerPanel.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        OnBackPressedCallback drawerBack = new OnBackPressedCallback(false) {
            @Override public void handleOnBackPressed() {
                drawer.closeDrawer(drawerPanel, slideDrawer());
            }
        };
        // Keep the native panel, scrim and Back gesture in sync with one slide offset.
        View menu = ((android.view.ViewGroup) drawerPanel).getChildAt(0);
        float travel = 16f * getResources().getDisplayMetrics().density;
        drawer.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override public void onDrawerSlide(View view, float offset) {
                float remaining = 1f - offset;
                float direction = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? 1f : -1f;
                menu.setTranslationX(direction * travel * remaining * remaining);
            }
            @Override public void onDrawerOpened(View view) {
                drawerBack.setEnabled(true);
                // Register after the visible Fragment's callbacks so Back dismisses the drawer first.
                drawerBack.remove();
                getOnBackPressedDispatcher().addCallback(HomeActivity.this, drawerBack);
                // A locked drawer consumes hardware Back without dismissing itself.
                drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, drawerPanel);
                close.post(() -> {
                    if (drawer.isDrawerOpen(drawerPanel)) close.requestFocus();
                });
                drawer.postDelayed(HomeActivity.this::prepareDrawerActions, 64);
            }
            @Override public void onDrawerClosed(View view) {
                if (languagePopup != null) languagePopup.dismiss();
                drawerBack.setEnabled(false);
                drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED, drawerPanel);
                // DrawerLayout updates focus eligibility after notifying listeners.
                open.post(() -> {
                    if (!drawer.isDrawerVisible(drawerPanel)) open.requestFocus();
                });
            }
        });
        open.setOnClickListener(v -> {
            if (keyboardVisible) {
                var controller = ViewCompat.getWindowInsetsController(v);
                if (controller != null) controller.hide(WindowInsetsCompat.Type.ime());
            }
            drawer.openDrawer(drawerPanel, slideDrawer());
        });
        close.setOnClickListener(v -> drawer.closeDrawer(drawerPanel,
                slideDrawer()));

        android.widget.TextView language = findViewById(R.id.drawerLanguage);
        language.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.crux_icon_expand, 0);
        language.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(this, R.color.crux_accent)));
        language.setOnClickListener(this::showLanguageMenu);

        NavHostFragment host = (NavHostFragment) getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment);
        if (host == null) return;
        NavController controller = host.getNavController();
        int[] buttons = {R.id.drawerChat, R.id.drawerHistory, R.id.drawerPlans, R.id.drawerSettings};
        int[] destinations = {R.id.nav_text, R.id.nav_history, R.id.plans, R.id.nav_profile};
        for (int i = 0; i < buttons.length; i++) {
            int destination = destinations[i];
            com.google.android.material.button.MaterialButton item = findViewById(buttons[i]);
            item.setToggleCheckedStateOnClick(false);
            item.setOnClickListener(v -> {
                drawer.closeDrawer(drawerPanel, slideDrawer());
                if (controller.getCurrentDestination() != null
                        && controller.getCurrentDestination().getId() == destination) return;
                if (destination == R.id.nav_text) {
                    controller.popBackStack(R.id.nav_text, false);
                } else {
                    controller.navigate(destination, null, new NavOptions.Builder()
                            .setLaunchSingleTop(true)
                            .setPopUpTo(R.id.nav_text, false)
                            .build());
                }
            });
        }
        controller.addOnDestinationChangedListener((nav, destination, arguments) -> {
            for (int i = 0; i < buttons.length; i++) {
                com.google.android.material.button.MaterialButton item = findViewById(buttons[i]);
                item.setChecked(destination.getId() == destinations[i]);
                item.setSelected(item.isChecked());
            }
        });
    }

    private void showLanguageMenu(View anchor) {
        if (languagePopup != null) {
            languagePopup.dismiss();
            return;
        }

        var popup = preparedLanguages == null ? makeLanguageMenu(anchor) : preparedLanguages;
        preparedLanguages = null;
        languagePopup = popup;
        popup.setOnDismissListener(() -> {
            languagePopup = null;
            if (!isFinishing() && drawer.isDrawerOpen(drawerPanel)) anchor.requestFocus();
        });
        popup.showAsDropDown(anchor, 0, dp(6), GravityCompat.START);
    }

    private PopupWindow makeLanguageMenu(View anchor) {
        int padding = dp(6);
        int gap = dp(6);
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(padding, padding, padding, padding);

        ScrollView panel = new ScrollView(this);
        panel.setVerticalScrollBarEnabled(false);
        panel.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        panel.setLayoutDirection(anchor.getLayoutDirection());
        panel.addView(rows, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        PopupWindow popup = new PopupWindow(panel, Math.min(anchor.getWidth(), dp(196)),
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(androidx.core.content.ContextCompat.getDrawable(this, R.drawable.crux_language_popup));
        popup.setElevation(dp(4));
        popup.setOutsideTouchable(true);
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        // Prevent the window from playing its default enter/exit motion when animations are disabled.
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) popup.setAnimationStyle(0);

        String[] languages = {"tr", "en", "de", "es", "fr", "ko"};
        java.util.Locale display = getResources().getConfiguration().getLocales().get(0);
        String selected = display.getLanguage();
        for (String language : languages) {
            java.util.Locale locale = java.util.Locale.forLanguageTag(language);
            String label = locale.getDisplayLanguage(display);
            CheckedTextView option = (CheckedTextView) getLayoutInflater()
                    .inflate(R.layout.item_language_option, rows, false);
            option.setText(label.substring(0, 1).toUpperCase(display) + label.substring(1));
            option.setChecked(language.equals(selected));
            option.setOnClickListener(v -> {
                popup.dismiss();
                if (language.equals(selected)) return;
                drawer.closeDrawer(drawerPanel, false);
                View progress = findViewById(R.id.languageProgress);
                if (progress.isShown()) return;
                progress.setVisibility(View.VISIBLE);
                // Allow the progress indicator to draw before recreating the current screen.
                progress.postOnAnimation(() -> progress.postOnAnimation(() -> {
                    if (!isFinishing() && !isDestroyed()) changeAppLanguage(language);
                }));
            });
            rows.addView(option);
        }

        int width = View.MeasureSpec.makeMeasureSpec(popup.getWidth(), View.MeasureSpec.EXACTLY);
        rows.measure(width, View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int available = popup.getMaxAvailableHeight(anchor, gap);
        popup.setHeight(Math.min(rows.getMeasuredHeight(), available));
        return popup;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void checkUpdate() {
        Task<AppUpdateInfo> appUpdateInfoTask = appUpdateManager.getAppUpdateInfo();

        appUpdateInfoTask.addOnSuccessListener(appUpdateInfo -> {
            if (appUpdateInfo.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && appUpdateInfo.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)) {
                try {
                    appUpdateManager.startUpdateFlowForResult(
                            appUpdateInfo,
                            AppUpdateType.IMMEDIATE,
                            this,
                            UPDATE_REQUEST_CODE);
                } catch (IntentSender.SendIntentException e) {
                    Log.w("CruxUpdate", "Could not start update flow");
                }
            }
        });
    }

    // 🔥 KULLANICI UYGULAMADAN ÇIKIP GERİ GELİRSE (YENİ EKLENDİ)
    @Override
    protected void onResume() {
        super.onResume();

        if (appUpdateManager == null) return;
        appUpdateManager.getAppUpdateInfo().addOnSuccessListener(appUpdateInfo -> {
            // Güncelleme yarıda kaldıysa devam ettir
            if (appUpdateInfo.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS) {
                try {
                    appUpdateManager.startUpdateFlowForResult(
                            appUpdateInfo,
                            AppUpdateType.IMMEDIATE,
                            this,
                            UPDATE_REQUEST_CODE);
                } catch (IntentSender.SendIntentException e) {
                    Log.w("CruxUpdate", "Could not start update flow");
                }
            }
        });
    }

    // 🔥 KULLANICI GÜNCELLEMEYİ REDDEDERSE (YENİ EKLENDİ)
    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == UPDATE_REQUEST_CODE) {
            if (resultCode != RESULT_OK) {
                Log.w("CruxUpdate", "Update canceled or unavailable");
            }
        }
    }
}