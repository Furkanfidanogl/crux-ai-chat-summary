package com.furkanfidanoglu.cruxaisummarize;

import android.Manifest;
import android.app.Activity;
import android.app.Instrumentation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class CameraPermissionTest {
    private com.google.firebase.auth.FirebaseAuth testAuth;

    @org.junit.Before public void preparePickerAccount() throws Exception {
        instrumentation();
        // Camera requests pass through the same authenticated usage check as file pickers.
        testAuth = com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get());
        com.google.android.gms.tasks.Tasks.await(testAuth.signInAnonymously(),
                15, java.util.concurrent.TimeUnit.SECONDS);
    }

    @org.junit.After public void releasePickerAccount() {
        if (testAuth != null) testAuth.signOut();
    }

    @Test public void microphoneDenialAndOneTimeGrant() {
        var runner = instrumentation();
        var context = runner.getTargetContext();
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 31 && context.getPackageName().endsWith(".localverify"));
        assumeTrue(android.speech.SpeechRecognizer.isRecognitionAvailable(context));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.findViewById(R.id.btnSend).performClick());
            if (!android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                onView(withText(R.string.crux_allow_speech)).inRoot(isDialog()).perform(click());
            }
            assertTrue(waitForSystemControl(runner, "permission_deny_button").performAction(AccessibilityNodeInfo.ACTION_CLICK));
            SystemClock.sleep(900);
            screen.onActivity(activity -> {
                assertFalse(activity.findViewById(R.id.voiceBar).isShown());
                assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO));
                activity.findViewById(R.id.btnSend).performClick();
            });
            assertTrue(waitForSystemControl(runner, "permission_allow_one_time_button")
                    .performAction(AccessibilityNodeInfo.ACTION_CLICK));
            SystemClock.sleep(800);
            screen.onActivity(activity -> {
                assertEquals(PackageManager.PERMISSION_GRANTED, activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO));
                if (activity.findViewById(R.id.voiceBar).isShown()) activity.findViewById(R.id.voiceCancel).performClick();
                assertFalse(activity.findViewById(R.id.voiceBar).isShown());
            });
        }
    }

    @Test public void cameraOpensOnlyAfterOneTimePermissionIsGranted() {
        Instrumentation instrumentation = instrumentation();
        assumeCleanPermission(instrumentation);
        AtomicInteger launches = new AtomicInteger();
        Instrumentation.ActivityMonitor camera = monitorCamera(instrumentation, launches);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            requestCamera(screen);
            AccessibilityNodeInfo allow = waitForSystemControl(instrumentation, "permission_allow_one_time_button");
            assertEquals(0, launches.get());
            assertTrue(allow.performAction(AccessibilityNodeInfo.ACTION_CLICK));
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (launches.get() == 0 && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50);
            }
            assertEquals(1, launches.get());
            assertEquals(PackageManager.PERMISSION_GRANTED, instrumentation.getTargetContext()
                    .checkSelfPermission(Manifest.permission.CAMERA));
        } finally {
            instrumentation.removeMonitor(camera);
        }
    }

    @Test public void firstDenialAllowsRepromptAndPermanentDenialOffersSettings() throws Exception {
        Instrumentation instrumentation = instrumentation();
        assumeCleanPermission(instrumentation);
        AtomicInteger launches = new AtomicInteger();
        Instrumentation.ActivityMonitor camera = monitorCamera(instrumentation, launches);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            requestCamera(screen);
            AccessibilityNodeInfo deny = waitForSystemControl(instrumentation, "permission_deny_button");
            assertTrue(deny.performAction(AccessibilityNodeInfo.ACTION_CLICK));
            boolean[] rationale = {false};
            long deadline = SystemClock.elapsedRealtime() + 5000;
            do {
                screen.onActivity(activity -> rationale[0] = activity.hasWindowFocus()
                        && activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA));
                if (rationale[0]) break;
                SystemClock.sleep(100);
            } while (SystemClock.elapsedRealtime() < deadline);
            assertTrue("The first denial must still allow a request", rationale[0]);
            // Use Android's permanent denial state so this check is independent of platform prompt counts.
            String command = "pm set-permission-flags " + instrumentation.getTargetContext().getPackageName()
                    + " " + Manifest.permission.CAMERA + " user-set user-fixed";
            try (var output = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                    instrumentation.getUiAutomation().executeShellCommand(command))) {
                assertEquals("", new String(output.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).strip());
            }
            screen.onActivity(activity ->
                    assertFalse(activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)));
            requestCamera(screen);
            onView(withText(R.string.crux_drawer_settings)).inRoot(isDialog())
                    .check((view, missing) -> { if (missing != null) throw missing; assertTrue(view.isShown()); });
            onView(androidx.test.espresso.matcher.ViewMatchers.withContentDescription(R.string.crux_close)).inRoot(isDialog())
                    .check((view, missing) -> { if (missing != null) throw missing; assertTrue(view.isFocused()); })
                    .perform(click());
            assertEquals(0, launches.get());
            assertEquals(PackageManager.PERMISSION_DENIED, instrumentation.getTargetContext()
                    .checkSelfPermission(Manifest.permission.CAMERA));
        } finally {
            instrumentation.removeMonitor(camera);
        }
    }

    @Test public void androidLocalizesCameraPermissionDialog() {
        Instrumentation instrumentation = instrumentation();
        assumeCleanPermission(instrumentation);
        String expected = InstrumentationRegistry.getArguments().getString("permissionLocale", "en");
        java.util.Locale locale = java.util.Locale.forLanguageTag(expected);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            requestCamera(screen);
            AccessibilityNodeInfo deny = waitForSystemControl(instrumentation, "permission_deny_button");
            String label = deny.getText().toString();
            assertEquals("tr".equals(expected) ? "izin verme" : "don’t allow",
                    label.strip().replace('\'', '’').toLowerCase(locale));
            assertTrue(deny.performAction(AccessibilityNodeInfo.ACTION_CLICK));
        }
    }

    private static void requestCamera(ActivityScenario<HomeActivity> screen) {
        screen.onActivity(activity -> {
            assertTrue(activity.findViewById(R.id.btnAttach).performClick());
            assertTrue(activity.findViewById(R.id.menuCamera).performClick());
        });
    }

    private static AccessibilityNodeInfo waitForSystemControl(Instrumentation instrumentation, String id) {
        var automation = instrumentation.getUiAutomation();
        var service = automation.getServiceInfo();
        service.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(service);
        long deadline = SystemClock.elapsedRealtime() + 5000;
        String lastWindow = "none";
        do {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null && root.getPackageName() != null) {
                lastWindow = root.getPackageName().toString();
                if (lastWindow.endsWith(".permissioncontroller")) {
                    // Google builds use a different runtime package from the view resource namespace.
                    var matches = root.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/" + id);
                    if (!matches.isEmpty()) return matches.get(0);
                }
            }
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Missing Android permission control " + id + " in window " + lastWindow);
    }

    private static Instrumentation.ActivityMonitor monitorCamera(Instrumentation instrumentation, AtomicInteger launches) {
        Instrumentation.ActivityMonitor monitor = new Instrumentation.ActivityMonitor() {
            @Override public Instrumentation.ActivityResult onStartActivity(Intent intent) {
                if (!MediaStore.ACTION_IMAGE_CAPTURE.equals(intent.getAction())) return null;
                launches.incrementAndGet();
                return new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null);
            }
        };
        instrumentation.addMonitor(monitor);
        return monitor;
    }

    private static Instrumentation instrumentation() {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("permissionProbe")));
        return InstrumentationRegistry.getInstrumentation();
    }

    private static void assumeCleanPermission(Instrumentation instrumentation) {
        assertEquals(PackageManager.PERMISSION_DENIED, instrumentation.getTargetContext()
                .checkSelfPermission(Manifest.permission.CAMERA));
    }
}
