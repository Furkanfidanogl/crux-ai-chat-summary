package com.furkanfidanoglu.cruxaisummarize;

import android.content.Context;
import android.view.View;
import android.widget.EditText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.furkanfidanoglu.cruxaisummarize.view.MainActivity;
import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.google.firebase.Timestamp;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.*;

/**
 * Instrumented test, which will execute on an Android device.
 *
 * @see <a href="http://d.android.com/tools/testing">Testing documentation</a>
 */
@RunWith(AndroidJUnit4.class)
public class ExampleInstrumentedTest {
    @Test
    public void useAppContext() {
        // Context of the app under test.
        Context appContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.furkanfidanoglu.cruxaisummarize", appContext.getPackageName());
    }

    @Test
    public void installedPackageDoesNotRequestAdvertisingIdentifiers() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var info = app.getPackageManager().getPackageInfo(app.getPackageName(),
                android.content.pm.PackageManager.GET_PERMISSIONS);
        assertNotNull(info.requestedPermissions);
        var permissions = java.util.Arrays.asList(info.requestedPermissions);
        assertFalse(permissions.contains("com.google.android.gms.permission.AD_ID"));
        assertFalse(permissions.contains("android.permission.ACCESS_ADSERVICES_AD_ID"));
        assertFalse(permissions.contains("android.permission.ACCESS_ADSERVICES_ATTRIBUTION"));
    }

    @Test
    public void chatEntryPointsHaveAccessibleLabels() {
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            scenario.onActivity(activity -> {
                assertEquals(View.VISIBLE, activity.findViewById(R.id.layoutEmptyState).getVisibility());
                assertControlLabel(activity, R.id.btnNewChat, R.string.new_chat);
                assertControlLabel(activity, R.id.btnAttach, R.string.crux_attach_file);
                assertControlLabel(activity, R.id.btnSend, R.string.crux_dictate);
                activity.<android.widget.EditText>findViewById(R.id.etMessage).setText("Draft");
                assertControlLabel(activity, R.id.btnSend, R.string.crux_send_message);
                activity.<android.widget.EditText>findViewById(R.id.etMessage).setText("");
                assertTrue(activity.findViewById(R.id.etMessage).requestFocus());
                assertTrue(activity.findViewById(R.id.btnAttach).performClick());
                assertEquals(View.VISIBLE, activity.findViewById(R.id.layoutAttachments).getVisibility());
                assertTrue(activity.findViewById(R.id.menuLink).performClick());
            });
            scenario.onActivity(activity -> assertNotNull(activity.getSupportFragmentManager()
                    .findFragmentById(R.id.nav_host_fragment).getChildFragmentManager()
                    .findFragmentByTag("LinkBottomSheet")));
        }
    }

    @Test
    public void composerMovesBelowConversationAndReturnsForNewChat() {
        SessionManager session = SessionManager.getInstance();
        session.clearSession();
        session.setActiveChatId("local-composer-test");
        session.addMessage(new MessageModel("local-message", "model", "Saved summary", "TEXT", Timestamp.now()));
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            scenario.onActivity(activity -> {
                View messages = activity.findViewById(R.id.chatRecyclerView);
                View composer = activity.findViewById(R.id.bottomInputLayout);
                EditText input = activity.findViewById(R.id.etMessage);
                assertEquals(View.VISIBLE, messages.getVisibility());
                assertEquals(View.GONE, activity.findViewById(R.id.layoutEmptyState).getVisibility());
                assertTrue(messages.getHeight() > composer.getHeight());
                assertEquals(1, input.getMinLines());
                assertTrue(activity.findViewById(R.id.btnNewChat).performClick());
                assertEquals(View.VISIBLE, activity.findViewById(R.id.layoutEmptyState).getVisibility());
                assertEquals(View.GONE, messages.getVisibility());
                assertEquals(1, input.getMinLines());
            });
        } finally {
            session.clearSession();
        }
    }


    @Test
    public void drawerLanguageChangePreservesTheActiveConversation() {
        SessionManager session = SessionManager.getInstance();
        android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences settings = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String previous = settings.getString("My_Lang", null);
        settings.edit().putString("My_Lang", "en").commit();
        session.clearSession();
        session.setActiveChatId("language-conversation");
        session.addMessage(new MessageModel("language-message", "model", "Synthetic reply", "TEXT", Timestamp.now()));
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            scenario.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.openDrawer(activity.findViewById(R.id.navigationDrawer), false);
                activity.findViewById(R.id.drawerLanguage).performClick();
            });
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText("Turkish"))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isPlatformPopup())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            scenario.onActivity(activity -> {
                assertEquals("tr", activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                assertEquals("language-conversation", session.getActiveChatId());
                assertEquals(1, session.getActiveMessages().size());
            });
        } finally {
            settings.edit().putString("My_Lang", previous).commit();
            session.clearSession();
        }
    }

    @Test
    public void invalidPasswordIsExposedToAccessibilityInBothForms() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            for (int action : new int[]{R.id.btnLogin, R.id.btnSignUp}) {
                if (action == R.id.btnSignUp) scenario.onActivity(activity ->
                        activity.findViewById(R.id.tvGoToSignUp).performClick());
                scenario.onActivity(activity -> {
                    activity.<EditText>findViewById(R.id.emailInput).setText("form@example.test");
                    activity.findViewById(action).performClick();
                    EditText password = activity.findViewById(R.id.passwordInput);
                    assertTrue(password.isFocused());
                    var node = password.createAccessibilityNodeInfo();
                    assertTrue(node.isContentInvalid());
                    assertEquals(activity.getString(R.string.msg_fill_all_fields), node.getError().toString());
                });
            }
        }
    }

    @Test
    public void invalidEmailStaysInTheFormWithoutStartingSignIn() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                EditText email = activity.findViewById(R.id.emailInput);
                email.setText("synthetic-invalid");
                activity.findViewById(R.id.btnLogin).performClick();
                com.google.android.material.textfield.TextInputLayout field =
                        activity.findViewById(R.id.emailInputLayout);
                assertEquals(activity.getString(R.string.crux_invalid_email), field.getError());
                assertTrue(activity.findViewById(R.id.btnLogin).isEnabled());
            });
        }
    }

    @Test
    public void authLayoutsKeepSignUpAndBackNavigation() {
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.emailInput));
                assertNotNull(activity.findViewById(R.id.btnGoogleLogin));
                assertTrue(activity.findViewById(R.id.tvGoToSignUp).performClick());
            });
            scenario.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.passwordInput2));
                assertNotNull(activity.findViewById(R.id.cbPrivacy));
                assertNotNull(activity.findViewById(R.id.cbTerms));
                assertTrue(activity.findViewById(R.id.tvGoToLogin).performClick());
            });
            scenario.onActivity(activity -> assertNotNull(activity.findViewById(R.id.btnLogin)));
        }
    }

    @Test
    public void drawerNavigatesBetweenHistorySettingsAndPlans() {
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            scenario.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                View panel = activity.findViewById(R.id.navigationDrawer);
                drawer.openDrawer(panel, false);
                assertTrue(drawer.isDrawerOpen(panel));
                activity.getOnBackPressedDispatcher().onBackPressed();
                drawer.closeDrawer(panel, false);
                assertFalse(drawer.isDrawerOpen(panel));
                drawer.openDrawer(panel, false);
                activity.findViewById(R.id.drawerHistory).performClick();
            });
            scenario.onActivity(activity -> assertNotNull(activity.findViewById(R.id.rvHistory)));
            scenario.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.openDrawer(activity.findViewById(R.id.navigationDrawer), false);
                activity.findViewById(R.id.drawerPlans).performClick();
            });
            scenario.onActivity(activity -> assertNotNull(activity.findViewById(R.id.plansContentLayout)));
            scenario.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.openDrawer(activity.findViewById(R.id.navigationDrawer), false);
                activity.findViewById(R.id.drawerSettings).performClick();
            });
            scenario.onActivity(activity -> {
                assertNotNull(activity.findViewById(R.id.appearanceAction));
                assertNotNull(activity.findViewById(R.id.btnHelpSupport));
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.openDrawer(activity.findViewById(R.id.navigationDrawer), false);
                activity.findViewById(R.id.drawerPlans).performClick();
            });
            if ("true".equals(InstrumentationRegistry.getArguments().getString("capturePlans"))) {
                android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
                instrumentation.waitForIdleSync();
                android.os.SystemClock.sleep(900);
                android.graphics.Bitmap screenshot = instrumentation.getUiAutomation().takeScreenshot();
                try (java.io.FileOutputStream file = instrumentation.getTargetContext()
                        .openFileOutput("crux-plans.png", Context.MODE_PRIVATE)) {
                    assertTrue(screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, file));
                } catch (java.io.IOException error) {
                    throw new AssertionError(error);
                } finally {
                    screenshot.recycle();
                }
            }
            scenario.onActivity(activity -> {
                assertFalse(activity.findViewById(R.id.btnUpgrade).isEnabled());
                assertNotNull(activity.findViewById(R.id.tvUsage));
                assertNotNull(activity.findViewById(R.id.btnRestore));
                assertNotNull(activity.findViewById(R.id.tvPrice));
                assertTrue(activity.findViewById(R.id.btnClose).performClick());
            });
            scenario.onActivity(activity -> assertNotNull(activity.findViewById(R.id.chatOpening)));
        }
    }

    private static void assertControlLabel(HomeActivity activity, int viewId, int stringId) {
        View control = activity.findViewById(viewId);
        assertNotNull(control);
        assertEquals(activity.getString(stringId), control.getContentDescription().toString());
    }

}
