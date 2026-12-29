package com.furkanfidanoglu.cruxaisummarize;

import android.os.SystemClock;
import android.view.View;
import android.widget.LinearLayout;

import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Local composer, keyboard and attachment checks using synthetic messages only.
 */
@RunWith(AndroidJUnit4.class)
public class AttachmentMenuTest {

    @Test
    public void composerAndAttachmentActionsStayAboveNavigationBar() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> {
                View composer = activity.findViewById(R.id.btnAttach);
                return composer != null && composer.isLaidOut();
            });
            screen.onActivity(activity -> {
                View root = activity.findViewById(R.id.main);
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
                assertNotNull(insets);
                int bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                assertTrue("The system navigation bar must be at the bottom", bottomInset > 0);
                int navigationTop = screenBottom(root) - bottomInset;
                View composer = activity.findViewById(R.id.btnAttach);
                assertTrue(screenBottom(composer) <= navigationTop);

                LinearLayout suggestions = activity.findViewById(R.id.chatTemplates);
                View website = activity.findViewById(R.id.templateWebsite);
                assertTrue(website.isShown());
                if (suggestions.getOrientation() == LinearLayout.HORIZONTAL) {
                    assertTrue("The right card must span both rows",
                            screenBottom(website) == screenBottom(suggestions));
                }
                composer.performClick();
            });
            waitFor(screen, activity -> {
                View camera = activity.findViewById(R.id.menuCamera);
                return camera.isShown() && camera.isLaidOut();
            });
            screen.onActivity(activity -> {
                View root = activity.findViewById(R.id.main);
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
                assertNotNull(insets);
                int navigationTop = screenBottom(root)
                        - insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                NestedScrollView sheet = activity.findViewById(R.id.layoutAttachments);
                assertTrue(screenBottom(sheet) <= navigationTop);
                View previous = null;
                for (int id : new int[]{R.id.menuDocument, R.id.menuData, R.id.menuGallery,
                        R.id.menuCamera, R.id.menuAudio, R.id.menuLink}) {
                    android.widget.TextView item = activity.findViewById(id);
                    if (previous != null) {
                        assertEquals(id, previous.getNextFocusForwardId());
                        assertEquals(previous.getId(), item.getAccessibilityTraversalAfter());
                    }
                    previous = item;
                    assertNotNull(item.getCompoundDrawablesRelative()[0]);
                    int tap = activity.getResources().getDimensionPixelSize(R.dimen.crux_tap);
                    assertTrue(item.getWidth() >= tap && item.getHeight() >= tap);
                    android.graphics.Rect bounds = new android.graphics.Rect();
                    item.getDrawingRect(bounds);
                    sheet.offsetDescendantRectToMyCoords(item, bounds);
                    sheet.scrollBy(0, bounds.top);
                    assertTrue(item.getGlobalVisibleRect(new android.graphics.Rect()));
                    assertTrue(screenBottom(item) <= navigationTop);
                }
            });
        }
    }

    @Test
    public void attachmentSheetIsLabelledBoundedAndDismissible() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> activity.findViewById(R.id.btnAttach) != null
                    && activity.findViewById(R.id.btnAttach).isLaidOut());
            screen.onActivity(activity -> {
                View attach = activity.findViewById(R.id.btnAttach);
                assertNotNull(attach.getContentDescription());
                org.junit.Assert.assertNull(attach.getBackground());
                attach.performClick();

                View sheet = activity.findViewById(R.id.layoutAttachments);
                assertEquals(View.VISIBLE, sheet.getVisibility());
                assertTrue(sheet instanceof NestedScrollView);
                assertTrue("The sheet must be a scrollable, bounded area",
                        ((NestedScrollView) sheet).isNestedScrollingEnabled());
                float density = activity.getResources().getDisplayMetrics().density;
                int height = sheet.getLayoutParams().height;
                assertTrue("Sheet height must stay usable on small screens", height >= 96 * density);
                assertTrue("Sheet height must leave room for the composer", height <= Math.max(Math.round(96 * density), activity.findViewById(R.id.main).getHeight() * 45 / 100));

                for (int id : new int[]{R.id.menuDocument, R.id.menuData, R.id.menuGallery,
                        R.id.menuCamera, R.id.menuAudio, R.id.menuLink}) {
                    android.widget.TextView item = activity.findViewById(id);
                    assertEquals(View.VISIBLE, item.getVisibility());
                    assertTrue("Every menu action needs a spoken label",
                            item.getText() != null && item.getText().length() > 0);
                }

                assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO,
                        activity.findViewById(R.id.attachmentProgress).getImportantForAccessibility());
                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,
                        activity.findViewById(R.id.chatStatusText).getAccessibilityLiveRegion());

                org.junit.Assert.assertNull(attach.getBackground());
                assertTrue(attach.performClick());
                assertEquals(View.GONE, sheet.getVisibility());
                assertTrue(attach.performClick());
                activity.getOnBackPressedDispatcher().onBackPressed();
                assertEquals(View.GONE, sheet.getVisibility());
            });
        }
    }

    @Test public void composerRemainsAboveTheKeyboardAndNavigationBar() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> activity.hasWindowFocus() && activity.findViewById(R.id.etMessage) != null
                    && activity.findViewById(R.id.etMessage).isLaidOut());
            screen.onActivity(activity -> {
                android.widget.EditText input = activity.findViewById(R.id.etMessage);
                assertTrue(input.requestFocus());
                input.setText("synthetic draft");
                androidx.core.view.WindowInsetsControllerCompat controller =
                        ViewCompat.getWindowInsetsController(input);
                assertNotNull(controller);
                input.post(() -> {
                    input.requestFocus();
                    controller.show(WindowInsetsCompat.Type.ime());
                });
            });
            waitFor(screen, activity -> {
                View root = activity.findViewById(R.id.main);
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
                return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())
                        && insets.getInsets(WindowInsetsCompat.Type.ime()).bottom > 0
                        && activity.findViewById(R.id.homeContent).getPaddingBottom()
                        >= insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            });
            screen.onActivity(activity -> {
                View root = activity.findViewById(R.id.main);
                WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
                int imeTop = screenBottom(root) - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
                View send = activity.findViewById(R.id.btnSend);
                assertTrue(send.isShown() && send.isEnabled() && screenBottom(send) <= imeTop);
                ViewCompat.getWindowInsetsController(root).hide(WindowInsetsCompat.Type.ime());
            });
            waitFor(screen, activity -> !ViewCompat.getRootWindowInsets(activity.findViewById(R.id.main))
                    .isVisible(WindowInsetsCompat.Type.ime()));
            screen.onActivity(activity -> assertEquals("synthetic draft",
                    activity.<android.widget.EditText>findViewById(R.id.etMessage).getText().toString()));
        }
    }

    @Test public void keyboardKeepsLongReplyAtBottom() {
        keyboardAndHistory(true, false);
    }

    @Test public void keyboardKeepsShortLastRowAboveComposer() {
        keyboardAndHistory(false, false);
    }

    @Test public void keyboardRespectsAnOlderReadingPosition() {
        keyboardAndHistory(false, true);
    }

    private static void keyboardAndHistory(boolean longReply, boolean reading) {
        var test = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation();
        var session = SessionManager.getInstance();
        test.runOnMainSync(session::clearSession);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, a -> a.hasWindowFocus() && a.findViewById(R.id.etMessage) != null);
            screen.onActivity(a -> {
                session.setActiveChatId("keyboard-fixture");
                for (int i = 0; i < 16; i++) {
                    String body = i == 15 && longReply ? "A long reply.\n".repeat(64) : "Reply " + i;
                    session.addMessage(new MessageModel("keyboard-" + i, "model", body, "TEXT", null));
                }
                session.changed(session.getActiveChatId());
            });
            waitFor(screen, a -> {
                RecyclerView list = a.findViewById(R.id.chatRecyclerView);
                return list.isShown() && list.getChildCount() > 0 && !list.isLayoutRequested();
            });
            int[] anchor = new int[2];
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.chatRecyclerView);
                list.scrollBy(0, 20 * list.getHeight());
                assertTrue("Fixture must start at the bottom", !list.canScrollVertically(1));
                if (reading) {
                    list.scrollBy(0, -list.getHeight());
                    assertTrue(list.canScrollVertically(1));
                    var layout = (LinearLayoutManager) list.getLayoutManager();
                    anchor[0] = layout.findFirstVisibleItemPosition();
                    anchor[1] = layout.findViewByPosition(anchor[0]).getTop();
                }
            });
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.etMessage))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            waitFor(screen, a -> {
                var insets = ViewCompat.getRootWindowInsets(a.findViewById(R.id.main));
                return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())
                        && insets.getInsets(WindowInsetsCompat.Type.ime()).bottom > 0
                        && !a.findViewById(R.id.chatRecyclerView).isLayoutRequested();
            });
            screen.onActivity(a -> {
                RecyclerView list = a.findViewById(R.id.chatRecyclerView);
                if (reading) {
                    var layout = (LinearLayoutManager) list.getLayoutManager();
                    assertEquals(anchor[0], layout.findFirstVisibleItemPosition());
                    assertEquals(anchor[1], layout.findViewByPosition(anchor[0]).getTop());
                    assertTrue(a.findViewById(R.id.btnJumpToLatest).isShown());
                    assertTrue(a.findViewById(R.id.btnJumpToLatest).performClick());
                } else {
                    assertLatestVisible(list);
                }
                a.<android.widget.EditText>findViewById(R.id.etMessage).setText("1\n2\n3\n4");
            });
            waitFor(screen, a -> !a.findViewById(R.id.chatRecyclerView).isLayoutRequested()
                    && a.<android.widget.EditText>findViewById(R.id.etMessage).getLineCount() == 4);
            screen.onActivity(a -> assertLatestVisible(a.findViewById(R.id.chatRecyclerView)));
            androidx.test.espresso.Espresso.closeSoftKeyboard();
            waitFor(screen, a -> !ViewCompat.getRootWindowInsets(a.findViewById(R.id.main))
                    .isVisible(WindowInsetsCompat.Type.ime()));
            screen.onActivity(a -> assertLatestVisible(a.findViewById(R.id.chatRecyclerView)));
        } finally {
            test.runOnMainSync(session::clearSession);
        }
    }

    private static void assertLatestVisible(RecyclerView list) {
        View last = list.getLayoutManager().findViewByPosition(list.getAdapter().getItemCount() - 1);
        assertNotNull("The latest reply left the viewport", last);
        assertTrue("Reply clipped below the composer", !list.canScrollVertically(1));
        assertTrue(last.getBottom() <= list.getHeight() - list.getPaddingBottom());
        assertTrue(last.findViewById(R.id.shareReply).getGlobalVisibleRect(new android.graphics.Rect()));
    }

    @Test public void redactedPreviewAndInvalidLinkStayLocal() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> activity.findViewById(R.id.btnAttach) != null
                    && activity.findViewById(R.id.btnAttach).isLaidOut());
            screen.onActivity(activity -> {
                com.furkanfidanoglu.cruxaisummarize.fragment.LinkBottomSheetFragment panel =
                        new com.furkanfidanoglu.cruxaisummarize.fragment.LinkBottomSheetFragment();
                panel.showNow(activity.getSupportFragmentManager(), "preview");
                android.widget.EditText field = panel.requireView().findViewById(R.id.etLinkInput);
                field.setText("HTTP://EXAMPLE.TEST/private?token=synthetic#section");
                android.widget.TextView preview = panel.requireView().findViewById(R.id.linkPreview);
                assertEquals("https://example.test/", preview.getText().toString());
                field.setText("ftp://example.test");
                panel.requireView().findViewById(R.id.btnSummarizeLink).performClick();
                assertNotNull(field.getError());
                assertTrue(preview.getText().length() == 0);
                panel.dismissNow();
            });
        }
    }

    @Test public void airplaneModeShowsConnectionNoticeAndKeepsTheDraft() {
        var instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation();
        org.junit.Assume.assumeTrue("true".equals(
                androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("airplaneProbe")));
        boolean wasAirplane = android.provider.Settings.Global.getInt(
                instrumentation.getTargetContext().getContentResolver(),
                android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
        boolean wasWifi;
        try (var result = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.getUiAutomation().executeShellCommand("settings get global wifi_on"))) {
            String state = new String(result.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
            wasWifi = state.equals("1") || state.equals("2");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            waitFor(screen, activity -> {
                var manager = activity.getSystemService(android.net.ConnectivityManager.class);
                var capabilities = manager.getNetworkCapabilities(manager.getActiveNetwork());
                // The connection notice is debounced after Android validates the network.
                return capabilities != null && capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        && activity.findViewById(R.id.connectionNotice).getVisibility() == View.GONE;
            });
            screen.onActivity(activity -> {
                assertEquals(View.GONE, activity.findViewById(R.id.connectionNotice).getVisibility());
                activity.<android.widget.EditText>findViewById(R.id.etMessage).setText("Offline synthetic draft");
            });
            if (!wasAirplane) shell(instrumentation, "cmd connectivity airplane-mode enable");
            shell(instrumentation, "svc wifi disable");
            waitFor(screen, activity -> activity.findViewById(R.id.connectionNotice).isShown());
            screen.onActivity(activity -> {
                android.widget.TextView notice = activity.findViewById(R.id.connectionNotice);
                assertEquals(activity.getString(R.string.error_internet), notice.getText().toString());
                assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, notice.getAccessibilityLiveRegion());
                assertEquals("Offline synthetic draft", activity.<android.widget.EditText>findViewById(R.id.etMessage)
                        .getText().toString());
            });
            if (!wasAirplane) shell(instrumentation, "cmd connectivity airplane-mode disable");
            if (wasWifi) shell(instrumentation, "svc wifi enable");
            // Android can spend longer reconnecting than the UI should take to react.
            waitFor(screen, activity -> {
                var manager = activity.getSystemService(android.net.ConnectivityManager.class);
                var caps = manager.getNetworkCapabilities(manager.getActiveNetwork());
                return caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            }, 45_000);
            waitFor(screen, activity -> !activity.findViewById(R.id.connectionNotice).isShown());
            screen.onActivity(activity -> assertEquals("Offline synthetic draft",
                    activity.<android.widget.EditText>findViewById(R.id.etMessage).getText().toString()));
        } finally {
            if (!wasAirplane) shell(instrumentation, "cmd connectivity airplane-mode disable");
            if (wasWifi) shell(instrumentation, "svc wifi enable");
        }
    }

    private static void shell(android.app.Instrumentation instrumentation, String command) {
        try (var output = new android.os.ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.getUiAutomation().executeShellCommand(command))) {
            byte[] result = output.readAllBytes();
            assertEquals("", new String(result, java.nio.charset.StandardCharsets.UTF_8).strip());
        } catch (java.io.IOException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void waitFor(ActivityScenario<HomeActivity> screen, Predicate<HomeActivity> condition) {
        waitFor(screen, condition, 10_000);
    }

    private static void waitFor(ActivityScenario<HomeActivity> screen, Predicate<HomeActivity> condition, long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        boolean[] ready = {false};
        do {
            screen.onActivity(activity -> ready[0] = condition.test(activity));
            if (ready[0]) return;
            SystemClock.sleep(75);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("Home screen did not become ready");
    }

    private static int screenBottom(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return location[1] + view.getHeight();
    }
}
