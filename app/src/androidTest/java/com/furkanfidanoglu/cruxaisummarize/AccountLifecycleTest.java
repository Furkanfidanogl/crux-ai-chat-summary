package com.furkanfidanoglu.cruxaisummarize;

import android.app.Instrumentation;
import android.content.Context;
import android.content.res.Configuration;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.widget.EditText;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.lifecycle.Lifecycle;
import androidx.navigation.fragment.NavHostFragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.furkanfidanoglu.cruxaisummarize.view.MainActivity;
import com.google.firebase.FirebaseApp;
import com.google.firebase.Timestamp;
import com.google.firebase.auth.FirebaseAuth;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static com.google.android.gms.tasks.Tasks.await;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class AccountLifecycleTest {
    private static final String PASSWORD = "Synthetic-test-password";

    @Test public void googlePickerCancelAllowsRetryAndRecreation() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("pickerProbe")));
        FirebaseAuth auth = FirebaseAuth.getInstance(DemoFirebase.get());
        auth.signOut();
        var automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        try (var screen = ActivityScenario.launch(MainActivity.class)) {
            for (boolean recreate : new boolean[]{false, true}) {
                MainActivity[] original = new MainActivity[1];
                screen.onActivity(activity -> {
                    original[0] = activity;
                    assertTrue(activity.findViewById(R.id.btnGoogleLogin).performClick());
                });
                long end = android.os.SystemClock.elapsedRealtime() + 8000;
                while (!pickerFocused(automation) && android.os.SystemClock.elapsedRealtime() < end)
                    android.os.SystemClock.sleep(100);
                assertTrue("Google picker unavailable", pickerFocused(automation));
                if (recreate) {
                    InstrumentationRegistry.getInstrumentation().runOnMainSync(original[0]::recreate);
                    android.os.SystemClock.sleep(1100);
                }
                // With no Google account the chooser opens a nested add-account flow.
                // Only back out of Google windows and wait for the cancellation callback.
                long deadline = android.os.SystemClock.elapsedRealtime() + 15000;
                // Google can replace its chooser while the previous Back is still in flight.
                // Never send another Back to a transient window over the login screen.
                long nextBack = 0;
                int window = -1;
                long stableSince = 0;
                boolean[] ready = {false};
                while (android.os.SystemClock.elapsedRealtime() < deadline) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    var focused = automation.getRootInActiveWindow();
                    int id = focused != null && "com.google.android.gms".equals(focused.getPackageName())
                            ? focused.getWindowId() : -1;
                    if (id != window) {
                        window = id;
                        stableSince = now;
                    }
                    if (id != -1 && now - stableSince >= 750 && now >= nextBack) {
                        automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK);
                        nextBack = android.os.SystemClock.elapsedRealtime() + 2500;
                    }
                    // ActivityScenario has no stable state during the STARTED transition.
                    var root = automation.getRootInActiveWindow();
                    if (root != null && InstrumentationRegistry.getInstrumentation()
                            .getTargetContext().getPackageName().equals(root.getPackageName())) {
                        screen.onActivity(activity -> ready[0] = activity.hasWindowFocus()
                                && activity.findViewById(R.id.btnGoogleLogin).isEnabled());
                        if (ready[0]) break;
                    }
                    android.os.SystemClock.sleep(100);
                }
                assertTrue("Google cancellation did not return to login", ready[0]);
                screen.onActivity(activity -> {
                    assertTrue(activity.findViewById(R.id.btnGoogleLogin).isEnabled());
                    if (recreate) assertNotSame(original[0], activity);
                });
                assertNull(auth.getCurrentUser());
            }
        }
    }

    private static boolean pickerFocused(android.app.UiAutomation automation) {
        var root = automation.getRootInActiveWindow();
        return root != null && "com.google.android.gms".equals(root.getPackageName());
    }

    @Test public void noCredentialExplainsHowToCheckTheDeviceAccount() {
        var missing = new androidx.credentials.exceptions.NoCredentialException("No matching credentials");
        for (int fallback : new int[] {R.string.google_error, R.string.error_reauth_needed}) {
            org.junit.Assert.assertEquals(R.string.crux_no_google_account,
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.AuthForm.errorLabel(missing, fallback));
            org.junit.Assert.assertEquals(fallback,
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.AuthForm.errorLabel(new Exception(), fallback));
        }
    }

    @Test public void bothAuthFormsCanScrollToSubmitAboveTheKeyboard() throws Exception {
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            for (int action : new int[]{R.id.btnLogin, R.id.btnSignUp}) {
                if (action == R.id.btnSignUp) screen.onActivity(activity ->
                        activity.findViewById(R.id.tvGoToSignUp).performClick());
                int field = action == R.id.btnLogin ? R.id.passwordInput : R.id.passwordInput2;
                onView(withId(field)).perform(androidx.test.espresso.action.ViewActions.scrollTo(), click());
                long deadline = android.os.SystemClock.elapsedRealtime() + 6000;
                boolean[] shown = {false};
                do {
                    screen.onActivity(activity -> {
                        var bars = androidx.core.view.ViewCompat.getRootWindowInsets(activity.findViewById(R.id.main));
                        shown[0] = bars != null && bars.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom > 0;
                    });
                    if (!shown[0]) android.os.SystemClock.sleep(60);
                } while (!shown[0] && android.os.SystemClock.elapsedRealtime() < deadline);
                assertTrue("Requires docked software keyboard", shown[0]);
                onView(withId(action)).perform(androidx.test.espresso.action.ViewActions.scrollTo())
                        .check(androidx.test.espresso.assertion.ViewAssertions.matches(
                                androidx.test.espresso.matcher.ViewMatchers.isDisplayed()));
                androidx.test.espresso.Espresso.closeSoftKeyboard();
            }
        }
    }

    @Test public void authFormsRestoreEmailAndConsentButNeverRestorePassword() {
        try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
            screen.onActivity(AccountLifecycleTest::fillAuthForm);
            screen.recreate();
            screen.onActivity(activity -> {
                assertAuthFormAfterRecreation(activity, R.id.passwordInput);
                activity.findViewById(R.id.tvGoToSignUp).performClick();
            });
            screen.onActivity(activity -> {
                fillAuthForm(activity);
                ((EditText) activity.findViewById(R.id.passwordInput2)).setText(PASSWORD);
                activity.<android.widget.CheckBox>findViewById(R.id.cbPrivacy).setChecked(true);
                activity.<android.widget.CheckBox>findViewById(R.id.cbTerms).setChecked(true);
            });
            screen.recreate();
            screen.onActivity(activity -> {
                assertAuthFormAfterRecreation(activity, R.id.passwordInput);
                assertEquals(0, activity.<EditText>findViewById(R.id.passwordInput2).length());
                assertTrue(activity.<android.widget.CheckBox>findViewById(R.id.cbPrivacy).isChecked());
                assertTrue(activity.<android.widget.CheckBox>findViewById(R.id.cbTerms).isChecked());
            });
        }
    }

    @Test public void themeAndDestinationSurviveBackgroundAndRecreation() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        int previous = Appearance.choice(context);
        instrumentation.runOnMainSync(() -> Appearance.set(context, 1));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                assertEquals(Configuration.UI_MODE_NIGHT_NO, nightMode(activity));
                navHost(activity).getNavController().navigate(R.id.nav_profile);
            });
            onView(withId(R.id.appearanceAction)).perform(click());
            onView(withText(R.string.crux_theme_dark)).inRoot(isDialog()).perform(click());
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(click());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            screen.moveToState(Lifecycle.State.CREATED);
            screen.moveToState(Lifecycle.State.RESUMED);
            screen.recreate();
            screen.onActivity(activity -> {
                assertEquals(Configuration.UI_MODE_NIGHT_YES, nightMode(activity));
                assertEquals(2, Appearance.choice(activity));
                assertEquals(R.id.nav_profile,
                        navHost(activity).getNavController().getCurrentDestination().getId());
            });
        } finally {
            instrumentation.runOnMainSync(() -> Appearance.set(context, previous));
        }
    }

    @Test public void loginActionsFitWithLargeTurkishAndGermanText() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var settings = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String previous = settings.getString("My_Lang", null);
        try {
            for (String language : new String[]{"tr", "de"}) {
                assertTrue(settings.edit().putString("My_Lang", language).commit());
                try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
                    screen.onActivity(activity -> {
                        assertEquals(language, activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                        for (int id : new int[]{R.id.btnLogin, R.id.btnGoogleLogin}) {
                            android.widget.TextView button = activity.findViewById(id);
                            android.text.Layout layout = button.getLayout();
                            assertNotNull(layout);
                            for (int line = 0; line < layout.getLineCount(); line++) {
                                assertEquals(0, layout.getEllipsisCount(line));
                                assertTrue(layout.getLineWidth(line) <= layout.getWidth() + 1);
                            }
                            assertTrue(layout.getHeight() <= button.getHeight());
                        }
                    });
                }
            }
        } finally {
            assertTrue(settings.edit().putString("My_Lang", previous).commit());
        }
    }

    @Test public void revokedUserCannotReturnFromBackgroundToCachedConversation() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(
                InstrumentationRegistry.getArguments().getString("localChat")));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        FirebaseApp app = DemoFirebase.get();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String email = UUID.randomUUID() + "@example.test";
        await(auth.createUserWithEmailAndPassword(email, PASSWORD), 15, TimeUnit.SECONDS);
        FirebaseApp revoker = FirebaseApp.initializeApp(instrumentation.getTargetContext(),
                app.getOptions(), "revocation-fixture");
        Instrumentation.ActivityMonitor login = instrumentation.addMonitor(MainActivity.class.getName(), null, false);
        SessionManager session = SessionManager.getInstance();
        instrumentation.runOnMainSync(() -> {
            session.clearSession();
            session.setActiveChatId("revoked-user-history");
            session.addMessage(new MessageModel("private-row", "model", "Synthetic private reply",
                    "TEXT", Timestamp.now()));
        });
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> assertEquals(View.VISIBLE,
                    activity.findViewById(R.id.chatRecyclerView).getVisibility()));
            screen.moveToState(Lifecycle.State.CREATED);
            FirebaseAuth secondary = FirebaseAuth.getInstance(revoker);
            secondary.useEmulator("127.0.0.1", 9099);
            var result = await(secondary.signInWithEmailAndPassword(email, PASSWORD), 15, TimeUnit.SECONDS);
            await(result.getUser().delete(), 15, TimeUnit.SECONDS);
            assertNotNull(auth.getCurrentUser());
            screen.moveToState(Lifecycle.State.RESUMED);
            android.app.Activity loginActivity = instrumentation.waitForMonitorWithTimeout(login, 10000);
            assertNotNull("A revoked user must return to sign in", loginActivity);
            instrumentation.runOnMainSync(() -> {
                assertNull(auth.getCurrentUser());
                assertNull(session.getActiveChatId());
                assertTrue(session.getActiveMessages().isEmpty());
                assertNotNull(loginActivity.findViewById(R.id.btnLogin));
                loginActivity.finish();
            });
        } finally {
            instrumentation.removeMonitor(login);
            instrumentation.runOnMainSync(session::clearSession);
            auth.signOut();
            revoker.delete();
        }
    }

    @Test public void switchingAccountsClearsThePreviousConversation() throws Exception {
        switchAccount(false);
    }

    @Test public void switchingAccountsClearsTemporaryConversation() throws Exception {
        switchAccount(true);
    }

    private void switchAccount(boolean temporary) throws Exception {
        org.junit.Assume.assumeTrue("true".equals(
                InstrumentationRegistry.getArguments().getString("localChat")));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        FirebaseAuth auth = FirebaseAuth.getInstance(DemoFirebase.get());
        String nextEmail = UUID.randomUUID() + "@example.test";
        String nextUid = await(auth.createUserWithEmailAndPassword(nextEmail, PASSWORD),
                15, TimeUnit.SECONDS).getUser().getUid();
        String previousUid = await(auth.createUserWithEmailAndPassword(
                UUID.randomUUID() + "@example.test", PASSWORD), 15, TimeUnit.SECONDS).getUser().getUid();
        assertNotEquals(nextUid, previousUid);
        SessionManager session = SessionManager.getInstance();
        instrumentation.runOnMainSync(() -> {
            session.clearSession();
            if (temporary) session.beginTemporary();
            else session.setActiveChatId("previous-conversation");
            session.addMessage(new MessageModel("previous-row", "model", "Synthetic old-account reply",
                    "TEXT", Timestamp.now()));
        });
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> assertEquals(View.VISIBLE,
                    activity.findViewById(R.id.chatRecyclerView).getVisibility()));
            Instrumentation.ActivityMonitor home =
                    instrumentation.addMonitor(HomeActivity.class.getName(), null, false);
            try {
                await(auth.signInWithEmailAndPassword(nextEmail, PASSWORD), 15, TimeUnit.SECONDS);
                android.app.Activity next = instrumentation.waitForMonitorWithTimeout(home, 10000);
                assertNotNull("A different account must open a fresh screen", next);
                instrumentation.runOnMainSync(() -> {
                    assertEquals(nextUid, auth.getCurrentUser().getUid());
                    assertFalse(session.isTemporary());
                    assertTrue(session.getActiveMessages().isEmpty());
                    assertEquals(View.GONE, next.findViewById(R.id.chatRecyclerView).getVisibility());
                    next.finish();
                });
            } finally {
                instrumentation.removeMonitor(home);
            }
        } finally {
            instrumentation.runOnMainSync(session::clearSession);
            auth.signOut();
        }
    }

    @Test public void verifiedEmailRefreshesAfterReturnFromLocalMailbox() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        var app = DemoFirebase.get();
        FirebaseAuth auth = FirebaseAuth.getInstance(app);
        String old = UUID.randomUUID() + "@example.test";
        String next = UUID.randomUUID() + "@example.test";
        var user = await(auth.createUserWithEmailAndPassword(old, PASSWORD), 15, TimeUnit.SECONDS).getUser();
        var profile = com.google.firebase.firestore.FirebaseFirestore.getInstance(app)
                .collection("users").document(user.getUid());
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var nav = (NavHostFragment) activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
                nav.getNavController().navigate(R.id.nav_profile);
                com.furkanfidanoglu.cruxaisummarize.util.managers.FirebaseDBManager.getInstance().createUserIfNotExist();
            });
            waitForEmail(profile, old);
            screen.moveToState(Lifecycle.State.CREATED);
            await(user.verifyBeforeUpdateEmail(next), 15, TimeUnit.SECONDS);
            var mailbox = (java.net.HttpURLConnection) new java.net.URL(
                    "http://127.0.0.1:9099/emulator/v1/projects/demo-crux-p02/oobCodes").openConnection();
            mailbox.setInstanceFollowRedirects(false);
            mailbox.setConnectTimeout(4000);
            mailbox.setReadTimeout(4000);
            String code = null;
            try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                    mailbox.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                var entries = new org.json.JSONObject(reader.lines().collect(java.util.stream.Collectors.joining()))
                        .getJSONArray("oobCodes");
                for (int index = 0; index < entries.length(); index++) {
                    var entry = entries.getJSONObject(index);
                    if (next.equals(entry.optString("email")) || next.equals(entry.optString("newEmail")))
                        code = entry.getString("oobCode");
                }
            } finally {
                mailbox.disconnect();
            }
            assertNotNull("Missing demo verification message", code);
            await(auth.applyActionCode(code), 15, TimeUnit.SECONDS);
            screen.moveToState(Lifecycle.State.RESUMED);
            waitForEmail(profile, next);
            screen.onActivity(activity -> {
                assertTrue(user.isEmailVerified());
                assertEquals(next, activity.<android.widget.TextView>findViewById(R.id.emailText).getText().toString());
            });
        } finally {
            auth.signOut();
        }
    }

    private static void waitForEmail(com.google.firebase.firestore.DocumentReference profile,
                                     String expected) throws Exception {
        long end = android.os.SystemClock.elapsedRealtime() + 10000;
        do {
            var snapshot = await(profile.get(com.google.firebase.firestore.Source.SERVER), 5, TimeUnit.SECONDS);
            if (expected.equals(snapshot.getString("email"))) return;
            android.os.SystemClock.sleep(150);
        } while (android.os.SystemClock.elapsedRealtime() < end);
        fail("Demo profile email did not refresh");
    }

    @Test public void savedLocalAccountReturnsFromTheLauncherToChat() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(
                InstrumentationRegistry.getArguments().getString("localChat")));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        FirebaseAuth auth = FirebaseAuth.getInstance(DemoFirebase.get());
        await(auth.createUserWithEmailAndPassword(UUID.randomUUID() + "@example.test", PASSWORD),
                15, TimeUnit.SECONDS);
        Instrumentation.ActivityMonitor home =
                instrumentation.addMonitor(HomeActivity.class.getName(), null, false);
        try {
            var launch = new android.content.Intent(instrumentation.getTargetContext(),
                    com.furkanfidanoglu.cruxaisummarize.view.SplashActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            long started = android.os.SystemClock.elapsedRealtime();
            instrumentation.getTargetContext().startActivity(launch);
            android.app.Activity activity = instrumentation.waitForMonitorWithTimeout(home, 10000);
            assertNotNull("A saved session must return to chat", activity);
            instrumentation.runOnMainSync(() -> {
                assertNotNull(activity.findViewById(R.id.chatOpening));
                android.util.Log.i("CruxFrameProbe", "signedInChatReadyMs="
                        + (android.os.SystemClock.elapsedRealtime() - started));
            });
            var profile = com.google.firebase.firestore.FirebaseFirestore.getInstance(DemoFirebase.get())
                    .document("users/" + auth.getCurrentUser().getUid());
            long deadline = android.os.SystemClock.elapsedRealtime() + 5000;
            while (!await(profile.get(com.google.firebase.firestore.Source.SERVER), 5, TimeUnit.SECONDS).exists()
                    && android.os.SystemClock.elapsedRealtime() < deadline) {
                android.os.SystemClock.sleep(100);
            }
            assertTrue(await(profile.get(com.google.firebase.firestore.Source.SERVER), 5, TimeUnit.SECONDS).exists());
            instrumentation.runOnMainSync(activity::finish);
        } finally {
            instrumentation.removeMonitor(home);
            auth.signOut();
        }
    }

    private static void fillAuthForm(MainActivity activity) {
        activity.<EditText>findViewById(R.id.emailInput).setText("draft@example.test");
        EditText field = activity.findViewById(R.id.passwordInput);
        field.setText(PASSWORD);
        assertTrue(field.getTransformationMethod() instanceof PasswordTransformationMethod);
        View passwordLayout = activity.findViewById(R.id.passwordInputLayout);
        View toggle = passwordLayout.findViewById(com.google.android.material.R.id.text_input_end_icon);
        assertTrue(toggle.performClick());
        assertFalse(field.getTransformationMethod() instanceof PasswordTransformationMethod);
    }

    private static void assertAuthFormAfterRecreation(MainActivity activity, int password) {
        assertEquals("draft@example.test", activity.<EditText>findViewById(R.id.emailInput).getText().toString());
        EditText field = activity.findViewById(password);
        assertEquals(0, field.length());
        assertFalse("Keep the user's visibility choice independently of the password",
                field.getTransformationMethod() instanceof PasswordTransformationMethod);
    }

    private static NavHostFragment navHost(HomeActivity activity) {
        return (NavHostFragment) activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
    }

    private static int nightMode(Context activity) {
        return activity.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
    }

    @Test public void fontScaleChangesPreserveThemeLanguageAndAccountPreferences() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        var settings = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String previousLanguage = settings.getString("My_Lang", null);
        int previousTheme = Appearance.choice(context);
        String previousScale = shell(instrumentation, "settings get system font_scale").trim();
        String testAccount = UUID.randomUUID().toString();
        var choices = new com.furkanfidanoglu.cruxaisummarize.util.helpers.SummaryPreferences(2, 1);
        var expected = choices.forRequest();
        try {
            choices.save(context, testAccount);
            assertTrue(settings.edit().putString("My_Lang", "tr").commit());
            instrumentation.runOnMainSync(() -> Appearance.set(context, 2));
            shell(instrumentation, "settings put system font_scale 1.0");
            try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
                shell(instrumentation, "settings put system font_scale 1.75");
                long deadline = android.os.SystemClock.elapsedRealtime() + 8000;
                boolean[] ready = {false};
                do {
                    instrumentation.waitForIdleSync();
                    screen.onActivity(activity ->
                            ready[0] = activity.getResources().getConfiguration().fontScale >= 1.7f);
                    if (ready[0]) break;
                    android.os.SystemClock.sleep(100);
                } while (android.os.SystemClock.elapsedRealtime() < deadline);
                assertTrue("The app must receive the new Android font scale", ready[0]);
                screen.onActivity(activity -> {
                    assertEquals("tr", activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                    assertEquals(Configuration.UI_MODE_NIGHT_YES, nightMode(activity));
                    assertEquals(expected, com.furkanfidanoglu.cruxaisummarize.util.helpers.SummaryPreferences
                            .read(activity, testAccount).forRequest());
                });
            }
        } finally {
            shell(instrumentation, "null".equals(previousScale) ? "settings delete system font_scale"
                    : "settings put system font_scale " + Float.parseFloat(previousScale));
            settings.edit().putString("My_Lang", previousLanguage).commit();
            instrumentation.runOnMainSync(() -> Appearance.set(context, previousTheme));
            com.furkanfidanoglu.cruxaisummarize.util.helpers.SummaryPreferences.clear(context, testAccount);
        }
    }

    private static String shell(Instrumentation instrumentation, String command) throws java.io.IOException {
        try (var output = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.getUiAutomation().executeShellCommand(command))) {
            return new String(output.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
