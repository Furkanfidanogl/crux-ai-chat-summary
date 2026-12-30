package com.furkanfidanoglu.cruxaisummarize;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;
import androidx.navigation.NavController;
import androidx.navigation.fragment.NavHostFragment;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.furkanfidanoglu.cruxaisummarize.view.MainActivity;
import com.google.firebase.Timestamp;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class DesignSystemTest {
    @Test public void replyEmphasisUsesPurpleWithoutUnderline() {
        var instrument = InstrumentationRegistry.getInstrumentation();
        instrument.runOnMainSync(() -> {
            for (int mode : new int[]{16, 32}) {
                var base = instrument.getTargetContext();
                var config = new android.content.res.Configuration(base.getResources().getConfiguration());
                config.uiMode = (config.uiMode & ~48) | mode;
                var context = new androidx.appcompat.view.ContextThemeWrapper(
                        base.createConfigurationContext(config), R.style.Theme_CruxAISummarize);
                var adapter = new com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter();
                String raw = "Bu kareyi **kapakta kullan.** Kobalt mavisi sıcak fonda öne çıkıyor.\n\n"
                        + "**Elde çek.** Alıcı kupanın boyunu görsün. `**kod**`\n### Öneriler";
                adapter.setMessages(java.util.Collections.singletonList(
                        new MessageModel("test", "model", raw, "TEXT", null)));
                var holder = adapter.onCreateViewHolder(new android.widget.FrameLayout(context), adapter.getItemViewType(0));
                adapter.onBindViewHolder(holder, 0);
                TextView reply = holder.itemView.findViewById(R.id.textBotMessage);
                android.text.Spanned text = (android.text.Spanned) reply.getText();
                assertEquals(0, text.getSpans(0, text.length(), android.text.style.LineBackgroundSpan.class).length);
                assertEquals(0, text.getSpans(0, text.length(), android.text.style.UnderlineSpan.class).length);
                var marks = text.getSpans(0, text.length(), android.text.style.ForegroundColorSpan.class);
                assertEquals(3, marks.length);
                int ink = context.getColor(R.color.crux_accent);
                for (var mark : marks) assertEquals(ink, mark.getForegroundColor());
                assertEquals("kapakta kullan.", text.subSequence(text.getSpanStart(marks[0]),
                        text.getSpanEnd(marks[0])).toString());
                assertTrue(ColorUtils.calculateContrast(ink, context.getColor(R.color.crux_surface)) >= 4.5);
            }
        });
    }

    @Test public void headingsKeepCodeHashtagsAndNestedEmphasis() {
        String raw = "### **Özet** ve notlar ###\n# Başlık\n#etiket\n```\n### kod\n```\n2 # 3";
        var formatted = com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter.formatReply(raw);
        assertEquals("Özet ve notlar\nBaşlık\n#etiket\n```\n### kod\n```\n2 # 3", formatted.toString());
        assertTrue(formatted.getSpans(6, 8, android.text.style.StyleSpan.class).length > 0);
    }

    @Test public void boldReplyPreservesCodeAndUnmatchedMarkers() {
        var formatted = com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter.formatReply(
                "**Özet** ve **İkinci**. `**kod**` 2 * 3 **açık");
        assertEquals("Özet ve İkinci. `**kod**` 2 * 3 **açık", formatted.toString());
        var spans = formatted.getSpans(0, formatted.length(), android.text.style.StyleSpan.class);
        assertEquals(2, spans.length);
        assertEquals(android.graphics.Typeface.BOLD, spans[0].getStyle());
        assertEquals(0, formatted.getSpanStart(spans[0]));
        assertEquals(4, formatted.getSpanEnd(spans[0]));
    }

    @Test public void longReplyKeepsLayoutAndOnlyExposesVisibleLines() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var text = new com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView(activity, null);
                text.setTextIsSelectable(true);
                text.setMovementMethod(null);
                text.setText(android.text.TextUtils.join("", java.util.Collections.nCopies(80, "Merhaba dünya.\n")));
                text.setEnabled(false);
                text.revealTo(2);
                int width = View.MeasureSpec.makeMeasureSpec(960, View.MeasureSpec.EXACTLY);
                text.measure(width, 0);
                int first = text.getMeasuredHeight();
                text.layout(0, 0, 960, first);
                var original = text.getLayout();
                var content = text.getText();
                var surface = android.graphics.Bitmap.createBitmap(960, first, android.graphics.Bitmap.Config.ARGB_8888);
                try {
                    text.draw(new android.graphics.Canvas(surface));
                    var before = surface.copy(surface.getConfig(), false);
                    text.revealTo(7);
                    assertFalse(text.isLayoutRequested());
                    text.draw(new android.graphics.Canvas(surface));
                    assertFalse(surface.sameAs(before));
                    before.recycle();
                    text.revealTo(20);
                    assertTrue(text.isLayoutRequested());
                    text.measure(width, 0);
                    assertTrue(text.getMeasuredHeight() > first);
                    assertSame(original, text.getLayout());
                    assertSame(content, text.getText());
                    assertEquals(0, text.getScrollY());
                } finally { surface.recycle(); }
            });
        }
    }

    @Test public void revealingReplyRemeasuresChangedWidthFontAndContent() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var text = new com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView(activity, null);
                new android.widget.FrameLayout(activity).addView(text);
                int wide = View.MeasureSpec.makeMeasureSpec(860, View.MeasureSpec.EXACTLY);
                int narrow = View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY);
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 28);
                text.setText("Reading a longer answer without losing your place. ".repeat(20));
                text.revealTo(120);
                text.measure(wide, 0);
                int original = text.getMeasuredHeight();
                text.revealTo(130);
                text.measure(narrow, 0);
                int wrapped = text.getMeasuredHeight();
                assertEquals(200, text.getMeasuredWidth());
                assertTrue(wrapped > original);
                text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 42);
                text.measure(narrow, 0);
                assertTrue(text.getMeasuredHeight() > wrapped);
                text.setText("Next");
                text.revealTo(Integer.MAX_VALUE);
                text.measure(narrow, 0);
                assertEquals(4, text.visibleLength());
                assertTrue(text.getMeasuredHeight() < wrapped);
            });
        }
    }

    @Test public void freshReplyRevealsThenRebindsWithoutLosingText() throws Exception {
        org.junit.Assume.assumeTrue(android.animation.ValueAnimator.areAnimatorsEnabled());
        String full = android.text.TextUtils.join("", java.util.Collections.nCopies(14, "Kısa bir deneme. "));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            var adapter = new com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter();
            MessageModel model = new MessageModel("synthetic", "model", full, "TEXT", Timestamp.now());
            java.util.concurrent.atomic.AtomicReference<androidx.recyclerview.widget.RecyclerView.ViewHolder> ref =
                    new java.util.concurrent.atomic.AtomicReference<>();
            screen.onActivity(activity -> {
                model.markFresh();
                adapter.setMessages(java.util.Collections.singletonList(model));
                var holder = adapter.onCreateViewHolder(activity.findViewById(R.id.chatRecyclerView),
                        adapter.getItemViewType(0));
                ref.set(holder);
                adapter.onBindViewHolder(holder, 0);
            });
            SystemClock.sleep(300);
            screen.onActivity(activity -> {
                var holder = ref.get();
                var text = holder.itemView.<com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView>findViewById(R.id.textBotMessage);
                assertTrue(text.visibleLength() > 0 && text.visibleLength() < full.length());
                assertEquals(full, text.getText().toString());
                assertEquals(View.INVISIBLE, ((View) holder.itemView.findViewById(R.id.copyReply).getParent()).getVisibility());
                assertEquals(full, model.getContent());
                int count = text.visibleLength();
                adapter.onViewRecycled(holder);
                adapter.onBindViewHolder(holder, 0);
                assertTrue(text.visibleLength() >= count);
            });
            SystemClock.sleep(4000);
            screen.onActivity(activity -> {
                var holder = ref.get();
                var text = holder.itemView.<com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView>findViewById(R.id.textBotMessage);
                assertEquals(full, text.getText().toString());
                assertEquals(full.length(), text.visibleLength());
                assertEquals(1f, model.resumeReveal(1650), 0f);
                assertFalse(adapter.setMessages(java.util.Collections.singletonList(model)));
                adapter.onViewRecycled(holder);
                adapter.onBindViewHolder(holder, 0);
                assertEquals(full.length(), text.visibleLength());
                assertEquals(View.VISIBLE, ((View) holder.itemView.findViewById(R.id.copyReply).getParent()).getVisibility());
            });
        }
    }

    @Test public void fastAnimationsNeverResumeAtAnEarlierWord() {
        MessageModel model = new MessageModel("test", "model", "Test", "TEXT", null);
        assertEquals(1f, model.resumeReveal(1650), 0f);
        model.markFresh();
        model.advanceReveal(.8f);
        model.advanceReveal(.3f);
        assertTrue(model.resumeReveal(1650) >= .8f);
        model.advanceReveal(1f);
        assertEquals(1f, model.resumeReveal(1650), 0f);
    }

    @Test public void replyLinksRetainTheirSchemeAndDoNotOverlapMailAddresses() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var adapter = new com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter();
                var message = new MessageModel("test", "model",
                        "Test http://example.com/path, 1.oyuncu. user@example.org ve abc.com/tr.", "TEXT", null);
                adapter.setMessages(java.util.Collections.singletonList(message));
                var holder = adapter.onCreateViewHolder(activity.findViewById(R.id.chatRecyclerView),
                        adapter.getItemViewType(0));
                adapter.onBindViewHolder(holder, 0);
                TextView text = holder.itemView.findViewById(R.id.textBotMessage);
                var urls = new java.util.HashSet<String>();
                for (var span : text.getUrls()) urls.add(span.getURL());
                assertEquals(3, text.getUrls().length);
                assertTrue(urls.contains("http://example.com/path"));
                assertTrue(urls.contains("https://abc.com/tr"));
                assertTrue(urls.contains("mailto:user@example.org"));
            });
        }
    }

    @Test public void authScreensSlideTogetherInBothDirections() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        int width = context.getResources().getDisplayMetrics().widthPixels;
        for (int[] pair : new int[][] {
                {R.anim.crux_leave_left, R.anim.crux_enter_right, 1},
                {R.anim.crux_leave_right, R.anim.crux_enter_left, -1}}) {
            var outgoing = android.view.animation.AnimationUtils.loadAnimation(context, pair[0]);
            var incoming = android.view.animation.AnimationUtils.loadAnimation(context, pair[1]);
            for (var anim : new android.view.animation.Animation[]{outgoing, incoming}) {
                anim.initialize(width, 1000, width, 1000);
                anim.setStartTime(0);
                assertEquals(230L, anim.getDuration());
            }
            float previous = 0;
            for (int ms : new int[]{0, 58, 115, 172, 230}) {
                float offset = slideOffset(outgoing, ms) * pair[2];
                assertTrue(offset <= previous);
                assertEquals(width, (slideOffset(incoming, ms) * pair[2]) - offset, 1f);
                previous = offset;
            }
            assertEquals(-width, previous, 1f);
        }
    }

    private static float slideOffset(android.view.animation.Animation animation, int ms) {
        var frame = new android.view.animation.Transformation();
        animation.getTransformation(ms, frame);
        float[] xy = {0, 0};
        frame.getMatrix().mapPoints(xy);
        return xy[0];
    }

    @Test public void plansTitleAndCardsShareTheScreenCenter() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.plans));
            waitForLayout();
            screen.onActivity(activity -> {
                View title = activity.findViewById(R.id.plansTitle);
                View scroll = activity.findViewById(R.id.plansContentLayout);
                View free = activity.findViewById(R.id.tvFreeLimit);
                View premium = activity.findViewById(R.id.tvPremiumLimit);
                assertNotNull(title);
                assertNotNull(scroll);
                int[] origin = new int[2];
                int[] position = new int[2];
                scroll.getLocationOnScreen(origin);
                int center = origin[0] + scroll.getWidth() / 2;
                for (View view : new View[]{title, free, premium}) {
                    assertTrue(view.isLaidOut());
                    view.getLocationOnScreen(position);
                    assertTrue(Math.abs(center - position[0] - view.getWidth() / 2) <= 1);
                }
            });
        }
    }

    @Test public void languageMenuShowsProgressAndKeepsTheCurrentPage() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var settings = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String prior = settings.getString("My_Lang", null);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            String[] current = {""};
            screen.onActivity(activity -> {
                current[0] = activity.getResources().getConfiguration().getLocales().get(0).getLanguage();
                navigation(activity).navigate(R.id.plans);
                activity.findViewById(R.id.openNavigation).performClick();
                activity.findViewById(R.id.drawerLanguage).performClick();
            });
            String target = "tr".equals(current[0]) ? "en" : "tr";
            java.util.Locale display = java.util.Locale.forLanguageTag(current[0]);
            String label = java.util.Locale.forLanguageTag(target).getDisplayLanguage(display);
            String text = label.substring(0, 1).toUpperCase(display) + label.substring(1);
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(text))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isPlatformPopup())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            long deadline = SystemClock.uptimeMillis() + 5000;
            boolean[] applied = {false};
            do {
                screen.onActivity(activity -> {
                    applied[0] = target.equals(activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                    assertEquals(R.id.plans, navigation(activity).getCurrentDestination().getId());
                    if (!applied[0]) assertTrue(activity.findViewById(R.id.languageProgress).isShown());
                    else assertFalse(activity.findViewById(R.id.languageProgress).isShown());
                });
                if (!applied[0]) SystemClock.sleep(30);
            } while (!applied[0] && SystemClock.uptimeMillis() < deadline);
            assertTrue("Language did not finish switching", applied[0]);
        } finally {
            settings.edit().putString("My_Lang", prior).commit();
        }
    }

    @Test public void highContrastTextKeepsMainControlsReadable() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("contrastProbe")));
        // A previous process may have left a session from a now-stopped auth emulator.
        com.google.firebase.auth.FirebaseAuth.getInstance(DemoFirebase.get()).signOut();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                int enhanced = android.provider.Settings.Secure.getInt(activity.getContentResolver(),
                        "high_text_contrast_enabled", 0);
                assertEquals("Enable Android enhanced text contrast before the test", 1, enhanced);
                assertContrast(activity, R.color.crux_text, R.color.crux_surface);
                assertContrast(activity, R.color.crux_text_muted, R.color.crux_surface);
                assertContrast(activity, R.color.crux_on_accent, R.color.crux_accent_solid);
                assertTapSize(activity, R.id.btnNewChat);
                assertTapSize(activity, R.id.openNavigation);
            });
            try (ActivityScenario<MainActivity> login = ActivityScenario.launch(MainActivity.class)) {
                login.onActivity(activity -> {
                    assertTrue(activity.findViewById(R.id.emailInput).isShown());
                    assertTrue(activity.findViewById(R.id.btnLogin).isShown());
                    assertContrast(activity, R.color.crux_text, R.color.crux_surface);
                });
            }
        }
    }

    @Test public void appearanceDialogFocusesSelectedTheme() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_profile));
            waitForLayout();
            screen.onActivity(activity -> activity.findViewById(R.id.appearanceAction).performClick());
            androidx.test.espresso.Espresso.onView(
                    org.hamcrest.Matchers.allOf(androidx.test.espresso.matcher.ViewMatchers.isChecked(),
                            androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.widget.CheckedTextView.class)))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check((view, error) -> {
                        if (error != null) throw error;
                        assertTrue("Appearance starts on selected theme", view.isFocused());
                        int[] themes = {R.string.crux_theme_system, R.string.crux_theme_light, R.string.crux_theme_dark};
                        assertEquals(view.getContext().getString(themes[com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.choice(view.getContext())]),
                                ((TextView) view).getText().toString());
                    });
        }
    }

    @Test public void restoredLinkSheetReturnsUrlToOriginalChat() {
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            String url = "https://example.test/article";
            String[] original = new String[1];
            screen.onActivity(a -> {
                original[0] = SessionManager.getInstance().getActiveChatId();
                assertNotNull(original[0]);
                a.findViewById(R.id.btnAttach).performClick();
                a.findViewById(R.id.menuLink).performClick();
                var host = a.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
                var manager = host.getChildFragmentManager();
                manager.executePendingTransactions();
                var panel = manager.findFragmentByTag("LinkBottomSheet");
                ((EditText) panel.requireView().findViewById(R.id.etLinkInput)).setText(url);
            });
            screen.recreate();
            screen.onActivity(a -> {
                var host = a.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment);
                var manager = host.getChildFragmentManager();
                var panel = manager.findFragmentByTag("LinkBottomSheet");
                assertEquals(original[0], SessionManager.getInstance().getActiveChatId());
                EditText field = panel.requireView().findViewById(R.id.etLinkInput);
                assertFalse(field.isSaveEnabled());
                assertEquals(url, field.getText().toString());
                java.util.List<String> results = new java.util.ArrayList<>();
                manager.setFragmentResultListener("crux.link.selected", a, (key, result) -> {
                    assertEquals(original[0], result.getString("chat"));
                    results.add(result.getString("url"));
                });
                panel.requireView().findViewById(R.id.btnSummarizeLink).performClick();
                assertEquals(java.util.Collections.singletonList(url), results);
            });
        }
    }

    @Test public void windowsAllowRotationAndKeepControlsWithinSafeBounds() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        for (Class<?> type : new Class<?>[]{HomeActivity.class, MainActivity.class,
                com.furkanfidanoglu.cruxaisummarize.view.SplashActivity.class}) {
            var info = context.getPackageManager().getActivityInfo(
                    new android.content.ComponentName(context, type), 0);
            assertEquals(type.getSimpleName(), android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
                    info.screenOrientation);
        }
        try (var home = ActivityScenario.launch(HomeActivity.class)) {
            home.onActivity(a -> ((EditText) a.findViewById(R.id.etMessage)).setText("draft 131"));
            rotateAndCheck(home, R.id.homeContent, R.id.openNavigation, R.id.etMessage);
            home.onActivity(a -> assertEquals("draft 131",
                    ((EditText) a.findViewById(R.id.etMessage)).getText().toString()));
        }
        try (var login = ActivityScenario.launch(MainActivity.class)) {
            rotateAndCheck(login, R.id.main, R.id.authHeader, R.id.nav_host_fragment_auth);
        }
    }

    private static <A extends android.app.Activity> void rotateAndCheck(
            ActivityScenario<A> screen, int rootId, int topId, int bottomId) {
        for (int direction : new int[]{android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT}) {
            screen.onActivity(a -> a.setRequestedOrientation(direction));
            long deadline = SystemClock.uptimeMillis() + 6000;
            boolean[] ready = {false};
            do {
                SystemClock.sleep(80);
                screen.onActivity(a -> {
                    View root = a.findViewById(rootId);
                    if (!root.isLaidOut() || root.isLayoutRequested() || root.getHeight() == 0
                            || (root.getWidth() > root.getHeight()) !=
                            (direction == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)) return;
                    var insets = androidx.core.view.ViewCompat.getRootWindowInsets(root);
                    if (insets == null) return;
                    var bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            | androidx.core.view.WindowInsetsCompat.Type.displayCutout()
                            | androidx.core.view.WindowInsetsCompat.Type.ime());
                    Rect bounds = new Rect(bars.left, bars.top, root.getWidth() - bars.right,
                            root.getHeight() - bars.bottom);
                    for (int id : new int[]{topId, bottomId}) {
                        View control = a.findViewById(id);
                        if (!control.isShown() || control.getHeight() == 0) return;
                        int[] xy = new int[2];
                        control.getLocationInWindow(xy);
                        if (!bounds.contains(xy[0], xy[1], xy[0] + control.getWidth(),
                                xy[1] + control.getHeight())) return;
                    }
                    ready[0] = true;
                });
            } while (!ready[0] && SystemClock.uptimeMillis() < deadline);
            assertTrue("Safe bounds for root " + rootId + " orientation " + direction, ready[0]);
        }
    }

    @Test public void sharedPalettePreservesTextContrast() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertContrast(context, R.color.crux_text_muted, R.color.crux_card_cream);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_card_lilac);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_card_mint);
        assertContrast(context, R.color.crux_website_accent, R.color.crux_plan_mint);
        assertContrast(context, R.color.crux_warm, R.color.crux_plan_cream);
        assertContrast(context, R.color.crux_text, R.color.crux_plan_lilac);
        assertContrast(context, R.color.crux_text, R.color.crux_selection);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_plan_cream);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_plan_mint);
        assertContrast(context, R.color.crux_accent, R.color.crux_accent_soft);
        assertContrast(context, R.color.crux_on_accent, R.color.crux_accent_solid);
        assertContrast(context, R.color.crux_send_icon, R.color.crux_send_start);
        assertContrast(context, R.color.crux_send_icon, R.color.crux_send_end);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_surface_muted);
        assertContrast(context, R.color.crux_danger, R.color.crux_danger_soft);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_dialog_surface);
        assertContrast(context, R.color.crux_accent, R.color.crux_dialog_surface);
        assertContrast(context, R.color.crux_media_icon, R.color.crux_media_control);
        assertContrast(context, R.color.crux_text, R.color.crux_accent_soft);
        assertContrast(context, R.color.crux_text_muted, R.color.crux_surface);
        assertContrast(context, R.color.crux_control_outline, R.color.crux_surface, 3.0);
    }

    @Test public void navigationExposesOneCheckedDestinationToAccessibility() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                int[] views = {R.id.drawerChat, R.id.drawerHistory, R.id.drawerSettings, R.id.drawerPlans};
                int[] destinations = {R.id.nav_text, R.id.nav_history, R.id.nav_profile, R.id.plans};
                NavController controller = navigation(activity);
                for (int selected = 0; selected < views.length; selected++) {
                    if (controller.getCurrentDestination().getId() != destinations[selected]) {
                        controller.navigate(destinations[selected]);
                    }
                    for (int row = 0; row < views.length; row++) {
                        var node = activity.findViewById(views[row]).createAccessibilityNodeInfo();
                        assertTrue(node.isCheckable());
                        assertEquals(selected == row, node.isChecked());
                        assertEquals(selected == row, node.isSelected());
                    }
                }
            });
        }
    }

    @Test public void emptyHistoryStartsOneRootChatAndBackRequiresTwoPresses() throws Exception {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_history));
            screen.onActivity(activity -> activity.findViewById(R.id.startFromHistory).performClick());
            waitForLayout();
            screen.onActivity(activity -> {
                assertEquals(R.id.nav_text, navigation(activity).getCurrentDestination().getId());
                org.junit.Assert.assertNull(navigation(activity).getPreviousBackStackEntry());
                View button = activity.findViewById(R.id.btnNewChat);
                button.performClick();
                String first = SessionManager.getInstance().getActiveChatId();
                button.performClick();
                assertEquals(first, SessionManager.getInstance().getActiveChatId());
                activity.getOnBackPressedDispatcher().onBackPressed();
                assertFalse(activity.isFinishing());
                activity.getOnBackPressedDispatcher().onBackPressed();
                assertTrue(activity.isFinishing());
            });
        }
    }

    @Test public void newChatKeyboardShortcutIsScopedToTheChatScreen() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var session = SessionManager.getInstance();
                String previous = session.getActiveChatId();
                var shortcut = new android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN,
                        android.view.KeyEvent.KEYCODE_N, 0, android.view.KeyEvent.META_CTRL_ON);
                assertTrue(activity.onKeyShortcut(shortcut.getKeyCode(), shortcut));
                assertNotEquals(previous, session.getActiveChatId());
                navigation(activity).navigate(R.id.nav_history);
            });
            waitForLayout();
            screen.onActivity(activity -> {
                var shortcut = new android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN,
                        android.view.KeyEvent.KEYCODE_N, 0, android.view.KeyEvent.META_CTRL_ON);
                assertFalse(activity.onKeyShortcut(shortcut.getKeyCode(), shortcut));
            });
        }
    }

    @Test public void helpDialogStartsOnDismiss() {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_profile));
            waitForLayout();
            screen.onActivity(activity -> activity.findViewById(R.id.btnHelpSupport).performClick());
            androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button2))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check((view, error) -> {
                        if (error != null) throw error;
                        assertTrue(view.isFocused());
                    });
        }
    }

    @Test public void languageOptionsFollowTheInterfaceLocale() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var preferences = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String prior = preferences.getString("My_Lang", null);
        String[] languages = {"en", "tr", "de", "es", "fr", "ko"};
        try {
            for (String language : languages) {
                preferences.edit().putString("My_Lang", language).commit();
                try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
                    screen.onActivity(activity -> {
                        androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                        drawer.openDrawer(activity.findViewById(R.id.navigationDrawer), false);
                        activity.findViewById(R.id.drawerLanguage).performClick();
                    });
                    java.util.Locale display = java.util.Locale.forLanguageTag(language);
                    for (String option : languages) {
                        String name = java.util.Locale.forLanguageTag(option).getDisplayLanguage(display);
                        String label = name.substring(0, 1).toUpperCase(display) + name.substring(1);
                        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withText(label))
                                .inRoot(androidx.test.espresso.matcher.RootMatchers.isPlatformPopup())
                                .check((view, error) -> {
                                    if (error != null) throw error;
                                    assertEquals(option.equals(language), ((android.widget.CheckedTextView) view).isChecked());
                                });
                    }
                    androidx.test.espresso.Espresso.pressBack();
                }
            }
        } finally {
            preferences.edit().putString("My_Lang", prior).commit();
        }
    }

    @Test public void switchedLocalesUseNativeLabelsAndKeepNavigationState() {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        var preferences = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String prior = preferences.getString("My_Lang", null);
        String[] languages = {"en", "tr", "de", "es", "fr", "ko"};
        java.util.Set<String> historyLabels = new java.util.HashSet<>();
        java.util.Set<String> retryLabels = new java.util.HashSet<>();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_history));
            for (String language : languages) {
                screen.onActivity(activity -> activity.changeAppLanguage(language));
                long deadline = SystemClock.uptimeMillis() + 7000;
                boolean[] applied = {false};
                do {
                    screen.onActivity(activity -> {
                        applied[0] = language.equals(activity.getResources().getConfiguration().getLocales()
                                .get(0).getLanguage());
                        if (!applied[0]) return;
                        TextView history = activity.findViewById(R.id.drawerHistory);
                        assertEquals(activity.getString(R.string.nav_history), history.getText().toString());
                        assertTrue(history.createAccessibilityNodeInfo().isChecked());
                        assertEquals(View.LAYOUT_DIRECTION_LTR, history.getLayoutDirection());
                        assertTrue(historyLabels.add(history.getText().toString()));
                        assertTrue(retryLabels.add(activity.getString(R.string.crux_history_list_load_failed)));
                    });
                    if (!applied[0]) SystemClock.sleep(30);
                } while (!applied[0] && SystemClock.uptimeMillis() < deadline);
                assertTrue("Language did not apply: " + language, applied[0]);
            }
        } finally {
            preferences.edit().putString("My_Lang", prior).commit();
        }
    }

    // Observe every app draw, including the first frame of a replacement Activity.
    private static final class ProfileFrames implements android.app.Application.ActivityLifecycleCallbacks {
        final java.util.concurrent.atomic.AtomicInteger modes = new java.util.concurrent.atomic.AtomicInteger();
        volatile double lowest = Double.POSITIVE_INFINITY;

        @Override public void onActivityCreated(android.app.Activity activity, android.os.Bundle state) {
            if (!(activity instanceof HomeActivity)) return;
            View root = activity.getWindow().getDecorView();
            Bitmap sample = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(sample);
            root.getViewTreeObserver().addOnPreDrawListener(() -> {
                TextView label = activity.findViewById(R.id.photoAction);
                View surface = activity.findViewById(R.id.main);
                if (label == null || !label.isShown() || label.getWidth() == 0 || surface == null) return true;
                int[] xy = new int[2], offset = new int[2];
                label.getLocationInWindow(xy);
                surface.getLocationInWindow(offset);
                canvas.save();
                canvas.translate(offset[0] - xy[0] - label.getWidth() / 2f,
                        offset[1] - xy[1] - label.getHeight() / 2f);
                // Android assigns Drawable bounds during draw(), after this callback.
                // Size an independent copy so sampling never mutates the actual window.
                var background = surface.getBackground().getConstantState()
                        .newDrawable(surface.getResources()).mutate();
                background.setBounds(0, 0, surface.getWidth(), surface.getHeight());
                sample.eraseColor(android.graphics.Color.TRANSPARENT);
                background.draw(canvas);
                canvas.restore();
                int color = sample.getPixel(0, 0);
                if (android.graphics.Color.alpha(color) != 255) {
                    lowest = 0;
                    return true;
                }
                lowest = Math.min(lowest, ColorUtils.calculateContrast(label.getCurrentTextColor(), color));
                int mode = activity.getResources().getConfiguration().uiMode
                        & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                modes.set(modes.get() | mode);
                return true;
            });
        }
        public void onActivityStarted(android.app.Activity a) {}
        public void onActivityResumed(android.app.Activity a) {}
        public void onActivityPaused(android.app.Activity a) {}
        public void onActivityStopped(android.app.Activity a) {}
        public void onActivitySaveInstanceState(android.app.Activity a, android.os.Bundle b) {}
        public void onActivityDestroyed(android.app.Activity a) {}
    }

    @Test public void appearanceRecreationKeepsTheSameScreenAndReadablePalette() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        int previous = com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.choice(context);
        var application = (android.app.Application) context.getApplicationContext();
        ProfileFrames frames = new ProfileFrames();
        application.registerActivityLifecycleCallbacks(frames);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_profile));
            for (int choice : new int[]{2, 1}) {
                screen.onActivity(activity ->
                        com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.set(activity, choice));
                long deadline = SystemClock.uptimeMillis() + 7000;
                boolean[] themed = {false};
                do {
                    screen.onActivity(activity -> {
                        var configuration = activity.getResources().getConfiguration();
                        int mode = configuration.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                        int expected = choice == 2 ? android.content.res.Configuration.UI_MODE_NIGHT_YES
                                : android.content.res.Configuration.UI_MODE_NIGHT_NO;
                        assertEquals(R.id.nav_profile, navigation(activity).getCurrentDestination().getId());
                        assertContrast(activity, R.color.crux_text, R.color.crux_surface);
                        assertContrast(activity, R.color.crux_text_muted, R.color.crux_dialog_surface);
                        themed[0] = mode == expected;
                    });
                    if (!themed[0]) SystemClock.sleep(30);
                } while (!themed[0] && SystemClock.uptimeMillis() < deadline);
                assertTrue("Appearance change never reached the requested night mode", themed[0]);
                waitForLayout();
            }
            assertEquals(android.content.res.Configuration.UI_MODE_NIGHT_YES
                    | android.content.res.Configuration.UI_MODE_NIGHT_NO, frames.modes.get());
            assertTrue("Profile frame contrast " + frames.lowest, frames.lowest >= 4.5);
        } finally {
            application.unregisterActivityLifecycleCallbacks(frames);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.set(context, previous));
        }
    }

    @Test public void keyScreensFitConfiguredDevice() throws Exception {
        sharedPalettePreservesTextContrast();
        com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                SessionManager.getInstance().setActiveChatId(null));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            applyLayoutDirection(screen);
            screen.onActivity(activity -> {
                assertVisible(activity, R.id.chatOpening);
                assertWordmarkWidth(activity.findViewById(R.id.chatTitle));
                assertEquals(activity.getString(R.string.crux_chat_headline),
                        ((TextView) activity.findViewById(R.id.chatOpening)).getText().toString());
                assertVisible(activity, R.id.etMessage);
                assertTapSize(activity, R.id.btnNewChat);
                assertTapSize(activity, R.id.btnAttach);
                int max = activity.getResources().getDimensionPixelSize(R.dimen.crux_composer_width);
                assertTrue(activity.findViewById(R.id.bottomInputLayout).getWidth() <= max);
            });
            capture("chat");
            screen.onActivity(activity -> {
                var wave = activity.<com.furkanfidanoglu.cruxaisummarize.fragment.VoiceWave>findViewById(R.id.voiceWave);
                activity.findViewById(R.id.voiceBar).setVisibility(View.VISIBLE);
                activity.findViewById(R.id.btnAttach).setVisibility(View.GONE);
                activity.findViewById(R.id.btnSend).setVisibility(View.GONE);
                for (int i = 0; i < 100; i++) wave.sample((float)(Math.sin(i * 0.55) * Math.sin(i * 2) * 9));
            });
            capture("voice");
            screen.onActivity(activity -> {
                activity.findViewById(R.id.voiceBar).setVisibility(View.GONE);
                activity.findViewById(R.id.btnAttach).setVisibility(View.VISIBLE);
                activity.findViewById(R.id.btnSend).setVisibility(View.VISIBLE);
            });
            screen.onActivity(activity -> activity.findViewById(R.id.btnAttach).performClick());
            capture("attachments");
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.chatTitle))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            screen.onActivity(activity -> assertFalse(activity.findViewById(R.id.layoutAttachments).isShown()));
            screen.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.openDrawer(activity.findViewById(R.id.navigationDrawer), false);
            });
            screen.onActivity(activity -> {
                View settings = activity.findViewById(R.id.drawerSettings);
                View plans = activity.findViewById(R.id.drawerPlans);
                View language = activity.findViewById(R.id.drawerLanguage);
                assertTrue(settings.getTop() < plans.getTop() && plans.getTop() < language.getTop());
                assertTrue(activity.findViewById(R.id.drawerChat).isSelected());
                assertFalse(settings.isSelected());
            });
            capture("drawer");
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.drawerLanguage).performClick()));
            capture("languages");
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            screen.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.closeDrawer(activity.findViewById(R.id.navigationDrawer), false);
            });
            screen.onActivity(activity -> {
                SessionManager session = SessionManager.getInstance();
                boolean turkish = "tr".equals(activity.getResources().getConfiguration().getLocales().get(0).getLanguage());
                session.addMessage(new MessageModel("preview-user", "user",
                        turkish ? "Hafta sonu notlarımı özetler misin?" : "Summarize my notes from the weekend.",
                        "TEXT", Timestamp.now()));
                session.addMessage(new MessageModel("preview-model", "model",
                        turkish ? "Notlarını aldığın kararlara göre grupla. Sonra gelecek hafta tekrar bakmak istediğin konuları listele."
                                : "Group the notes by the decisions you made. Then list the items you want to revisit next week.",
                        "TEXT", Timestamp.now()));
                session.changed(session.getActiveChatId());
            });
            capture("conversation");

            screen.onActivity(activity -> {
                activity.findViewById(R.id.btnAttach).performClick();
                activity.findViewById(R.id.menuLink).performClick();
            });
            waitForLayout();
            screen.onActivity(activity -> {
                NavHostFragment host = activity.getSupportFragmentManager().findFragmentById(
                        R.id.nav_host_fragment) instanceof NavHostFragment
                        ? (NavHostFragment) activity.getSupportFragmentManager().findFragmentById(R.id.nav_host_fragment)
                        : null;
                com.furkanfidanoglu.cruxaisummarize.fragment.LinkBottomSheetFragment panel =
                        (com.furkanfidanoglu.cruxaisummarize.fragment.LinkBottomSheetFragment)
                                host.getChildFragmentManager().findFragmentByTag("LinkBottomSheet");
                assertNotNull(panel);
                EditText input = panel.requireView().findViewById(R.id.etLinkInput);
                input.setText("https://example.test/article?private=fixture");
                assertEquals("https://example.test/", ((TextView) panel.requireView()
                        .findViewById(R.id.linkPreview)).getText().toString());
                input.requestFocus();
                androidx.core.view.WindowInsetsControllerCompat controller =
                        androidx.core.view.ViewCompat.getWindowInsetsController(input);
                if (controller != null) controller.show(androidx.core.view.WindowInsetsCompat.Type.ime());
            });
            screen.onActivity(activity -> {
                NavHostFragment host = (NavHostFragment) activity.getSupportFragmentManager()
                        .findFragmentById(R.id.nav_host_fragment);
                androidx.fragment.app.Fragment panel = host.getChildFragmentManager()
                        .findFragmentByTag("LinkBottomSheet");
                View root = panel.requireView();
                View submit = root.findViewById(R.id.btnSummarizeLink);
                Rect area = new Rect();
                submit.getDrawingRect(area);
                ((androidx.core.widget.NestedScrollView) root).offsetDescendantRectToMyCoords(submit, area);
                root.scrollTo(0, area.bottom);
                assertTrue("Link submit is reachable while the keyboard is shown",
                        submit.getGlobalVisibleRect(new Rect()));
            });
            capture("link");
        }
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            applyLayoutDirection(screen);
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_history));
            waitForLayout();
            capture("history");
            screen.onActivity(activity -> {
                View action = activity.findViewById(R.id.startFromHistory);
                assertNotNull(action);
                ((androidx.core.widget.NestedScrollView) activity.findViewById(R.id.layoutEmptyHistory))
                        .scrollTo(0, action.getBottom());
                assertVisible(activity, R.id.startFromHistory);
            });
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_profile));
            waitForLayout();
            screen.onActivity(activity -> assertVisible(activity, R.id.profileContent));
            capture("profile");
            for (int item : new int[]{R.id.summaryPreferences, R.id.memoryAction}) {
                screen.onActivity(activity -> assertTrue(activity.findViewById(item).performClick()));
                capture(item == R.id.summaryPreferences ? "summary" : "memory");
                closeVisibleSheet();
                waitForLayout();
            }
            screen.onActivity(activity -> {
                assertTapSize(activity, R.id.photoAction);
                assertTapSize(activity, R.id.appearanceAction);
                assertTapSize(activity, R.id.btnHelpSupport);
                activity.findViewById(R.id.appearanceAction).performClick();
            });
            capture("appearance");
            androidx.test.espresso.Espresso.onView(org.hamcrest.Matchers.allOf(
                    androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom(android.widget.CheckedTextView.class),
                    androidx.test.espresso.matcher.ViewMatchers.isChecked()))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .check((choice, error) -> {
                        if (error != null) throw error;
                        assertTrue(((android.widget.CheckedTextView) choice).isChecked());
                    });
            closeVisibleSheet();
            screen.onActivity(activity -> activity.findViewById(R.id.btnHelpSupport).performClick());
            capture("support");
            closeVisibleSheet();
            screen.onActivity(activity -> navigation(activity).navigate(R.id.action_profile_to_plans));
            waitForLayout();
            screen.onActivity(activity -> {
                assertVisible(activity, R.id.plansContentLayout);
                assertTapSize(activity, R.id.btnClose);
                TextView price = activity.findViewById(R.id.tvPrice);
                price.setText(activity.getString(R.string.crux_monthly_price, "TRY 109.99"));
                assertTrue("Price must be measured within its card", price.getMeasuredWidth()
                        <= ((View) price.getParent()).getWidth());
            });
            capture("plans");
            screen.recreate();
            waitForLayout();
            screen.onActivity(activity -> {
                assertEquals(R.id.plans, navigation(activity).getCurrentDestination().getId());
                // No authenticated quota has been returned for this screen.
                assertEquals(View.GONE, activity.findViewById(R.id.btnUpgrade).getVisibility());
                assertEquals(View.GONE, activity.findViewById(R.id.tvPrice).getVisibility());
            });
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    SessionManager.getInstance().setActiveChatId(null));
        }
    }

    @Test public void captureScreenGallery() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("captureDesign")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        android.content.SharedPreferences settings = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
        String previous = settings.getString("My_Lang", null);
        String locale = InstrumentationRegistry.getArguments().getString("galleryLocale", "en");
        settings.edit().putString("My_Lang", locale).commit();
        int originalTheme = com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.choice(context);
        boolean dark = "true".equals(InstrumentationRegistry.getArguments().getString("galleryDark"));
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.set(context, dark ? 2 : 1));
        try {
            keyScreensFitConfiguredDevice();
            try (ActivityScenario<MainActivity> screen = ActivityScenario.launch(MainActivity.class)) {
                screen.onActivity(DesignSystemTest::assertAuthHeader);
                capture("login");
                screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.tvGoToSignUp).performClick()));
                waitForLayout();
                screen.onActivity(DesignSystemTest::assertAuthHeader);
                capture("signup");
                screen.onActivity(activity -> {
                    activity.findViewById(R.id.tvGoToLogin).performClick();
                });
                SystemClock.sleep(450);
                screen.onActivity(activity -> {
                    assertTrue(activity.findViewById(R.id.btnLogin).isShown());
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice.makeText(activity,
                            R.string.msg_logged_out, android.widget.Toast.LENGTH_SHORT).show();
                });
                capture("notice");
                SystemClock.sleep(2300);
                screen.onActivity(activity -> activity.setContentView(R.layout.activity_splash));
                waitForLayout();
                screen.onActivity(activity -> assertEquals("Crux AI",
                        activity.<android.widget.TextView>findViewById(R.id.cruxWordmark).getText().toString()));
                capture("splash");
            }
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                    com.furkanfidanoglu.cruxaisummarize.util.helpers.Appearance.set(context, originalTheme));
            settings.edit().putString("My_Lang", previous).commit();
        }
    }

    @Test public void mediaViewerCloseRemainsReadableOverBrightImages() throws Exception {
        com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
        SessionManager session = SessionManager.getInstance();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> session.setActiveChatId(null));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                Bitmap fixture = Bitmap.createBitmap(96, 72, Bitmap.Config.ARGB_8888);
                fixture.eraseColor(0xfff9ebff);
                byte[] jpeg;
                try (java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream()) {
                    assertTrue(fixture.compress(Bitmap.CompressFormat.JPEG, 92, output));
                    jpeg = output.toByteArray();
                } catch (java.io.IOException error) {
                    throw new AssertionError(error);
                } finally {
                    fixture.recycle();
                }
                MessageModel photo = new MessageModel("theme-photo", "user", "", "IMAGE", Timestamp.now());
                photo.setFileName("Test photo.jpg");
                photo.setMediaSize(jpeg.length);
                photo.setImage(jpeg);
                session.addMessage(photo);
                session.changed(session.getActiveChatId());
            });
            waitForLayout();
            screen.onActivity(activity -> {
                View preview = activity.findViewById(R.id.imgAttached);
                assertNotNull(preview);
                assertTrue(preview.isFocusable());
                assertEquals("Test photo.jpg", preview.getContentDescription());
                assertEquals(View.GONE, activity.findViewById(R.id.cardMessageContainer).getVisibility());
                assertTrue(preview.performClick());
            });
            String close = InstrumentationRegistry.getInstrumentation().getTargetContext().getString(R.string.crux_close);
            var button = androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withContentDescription(close))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog());
            button.check((view, error) -> {
                if (error != null) throw error;
                int tap = view.getResources().getDimensionPixelSize(R.dimen.crux_tap);
                assertTrue(view.getWidth() >= tap && view.getHeight() >= tap);
                assertTrue(view.isFocused());
            });
            capture("media");
            button.perform(androidx.test.espresso.action.ViewActions.click());
        } finally {
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> session.setActiveChatId(null));
        }
    }

    @Test public void signedOutLaunchRoutesToLogin() throws Exception {
        com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        android.content.Intent launch = new android.content.Intent(instrumentation.getTargetContext(),
                com.furkanfidanoglu.cruxaisummarize.view.SplashActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        android.app.Instrumentation.ActivityMonitor route = instrumentation.addMonitor(MainActivity.class.getName(),
                null, false);
        try {
            long launchStart = SystemClock.elapsedRealtime();
            instrumentation.getTargetContext().startActivity(launch);
            android.app.Activity login = instrumentation.waitForMonitorWithTimeout(route, 8000);
            assertNotNull("Splash routes signed-out users to login", login);
            long total = SystemClock.elapsedRealtime() - launchStart;
            assertTrue("Splash must remain for two seconds", total >= 2000);
            try (var result = new java.io.PrintWriter(new File(
                    instrumentation.getTargetContext().getCacheDir(), "splash-route-ms.txt"))) {
                result.println(total);
            }
            instrumentation.runOnMainSync(() -> {
                assertNotNull(login.findViewById(R.id.emailInput));
                login.finish();
            });
        } finally {
            instrumentation.removeMonitor(route);
        }
    }

    @Test public void drawerMovesFromStartAndSettlesAtTheEdge() throws Exception {
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            boolean expectMotion = android.animation.ValueAnimator.areAnimatorsEnabled()
                    || (!context.getSystemService(android.view.accessibility.AccessibilityManager.class).isEnabled()
                    && !context.getSystemService(android.os.PowerManager.class).isPowerSaveMode());
            var opened = new java.util.concurrent.CountDownLatch(1);
            var closed = new java.util.concurrent.CountDownLatch(1);
            var frames = new java.util.ArrayList<Integer>();
            screen.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                drawer.addDrawerListener(new androidx.drawerlayout.widget.DrawerLayout.SimpleDrawerListener() {
                    @Override public void onDrawerSlide(View panel, float offset) {
                        if (offset > 0 && offset < 1) frames.add(panel.getLeft());
                    }
                    @Override public void onDrawerOpened(View panel) { opened.countDown(); }
                    @Override public void onDrawerClosed(View panel) { closed.countDown(); }
                });
            });
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.openNavigation))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            assertTrue(opened.await(4, java.util.concurrent.TimeUnit.SECONDS));
            capture("drawer-first");
            screen.onActivity(activity -> {
                View panel = activity.findViewById(R.id.navigationDrawer);
                boolean rtl = panel.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                int edge = rtl ? activity.findViewById(R.id.main).getWidth() - panel.getWidth() : 0;
                assertEquals(edge, panel.getLeft());
                if (expectMotion) {
                    assertTrue("Expected intermediate positions", frames.size() >= 2);
                    int prior = frames.get(0);
                    for (int x : frames) {
                        assertTrue(rtl ? x <= prior && x > edge : x >= prior && x < edge);
                        prior = x;
                    }
                } else assertTrue(frames.isEmpty());
                frames.clear();
                assertEquals(.81f, activity.findViewById(R.id.cruxWordmark).getScaleX(), .001f);
                activity.findViewById(R.id.closeNavigation).performClick();
            });
            assertTrue(closed.await(4, java.util.concurrent.TimeUnit.SECONDS));
            screen.onActivity(activity -> {
                View panel = activity.findViewById(R.id.navigationDrawer);
                boolean rtl = panel.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                if (expectMotion) {
                    assertTrue(frames.size() >= 2);
                    for (int i = 1; i < frames.size(); i++) {
                        assertTrue(rtl ? frames.get(i) >= frames.get(i - 1) : frames.get(i) <= frames.get(i - 1));
                    }
                }
                assertFalse(panel.isShown());
            });
        }
    }

    @Test public void keyboardCanOpenDrawerAndFocusTheDismissAction() throws Exception {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.setInTouchMode(false);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity ->
                    assertTrue(activity.findViewById(R.id.openNavigation).requestFocus()));
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_ENTER);
            awaitDrawerFocus(screen, R.id.closeNavigation);
            screen.onActivity(activity -> {
                androidx.drawerlayout.widget.DrawerLayout drawer = activity.findViewById(R.id.main);
                assertTrue(drawer.isDrawerVisible(activity.findViewById(R.id.navigationDrawer)));
                assertTrue(activity.findViewById(R.id.closeNavigation).isFocused());
            });
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
            awaitDrawerFocus(screen, R.id.openNavigation);
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.openNavigation).isFocused()));
        } finally {
            instrumentation.resetInTouchMode();
        }
    }

    private static void awaitDrawerFocus(ActivityScenario<HomeActivity> screen, int target) {
        long deadline = SystemClock.uptimeMillis() + 4000;
        boolean[] ready = {false};
        do {
            screen.onActivity(activity -> ready[0] = activity.findViewById(target).isFocused());
            if (ready[0]) return;
            SystemClock.sleep(32);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Drawer did not transfer keyboard focus");
    }

    @Test public void supportOpensOnlyThePublicCruxAddress() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        java.util.concurrent.atomic.AtomicReference<android.net.Uri> opened = new java.util.concurrent.atomic.AtomicReference<>();
        android.app.Instrumentation.ActivityMonitor browser = new android.app.Instrumentation.ActivityMonitor() {
            @Override public android.app.Instrumentation.ActivityResult onStartActivity(android.content.Intent intent) {
                if (!android.content.Intent.ACTION_VIEW.equals(intent.getAction())) return null;
                opened.set(intent.getData());
                return new android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK, null);
            }
        };
        instrumentation.addMonitor(browser);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_profile));
            java.util.concurrent.atomic.AtomicReference<android.net.Uri> expected = new java.util.concurrent.atomic.AtomicReference<>();
            screen.onActivity(activity -> {
                String lang = activity.getResources().getConfiguration().getLocales().get(0).getLanguage();
                String path = "tr".equals(lang) ? "/tr/support/" : "/en/support/";
                expected.set(android.net.Uri.parse("https://cruxai.netlify.app" + path));
                activity.findViewById(R.id.btnHelpSupport).performClick();
            });
            androidx.test.espresso.Espresso.onView(
                    androidx.test.espresso.matcher.ViewMatchers.withText(R.string.crux_open_support))
                    .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                    .perform(androidx.test.espresso.action.ViewActions.click());
            assertNotNull(expected.get());
            assertEquals(expected.get(), opened.get());
        } finally {
            instrumentation.removeMonitor(browser);
        }
    }

    private static void applyLayoutDirection(ActivityScenario<HomeActivity> screen) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("forceRtl"))) return;
        screen.onActivity(activity -> {
            View root = activity.findViewById(R.id.main);
            root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            View header = activity.findViewById(R.id.headerLayout);
            header.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
            header.requestLayout();
        });
        waitForLayout();
        screen.onActivity(activity -> {
            View root = activity.findViewById(R.id.main);
            View newChat = activity.findViewById(R.id.btnNewChat);
            View menu = activity.findViewById(R.id.openNavigation);
            assertEquals(View.LAYOUT_DIRECTION_RTL, newChat.getLayoutDirection());
            assertEquals(View.LAYOUT_DIRECTION_RTL, menu.getLayoutDirection());
            int[] position = new int[2];
            newChat.getLocationInWindow(position);
            assertTrue("The end-aligned New chat action must move to the left in RTL at " + position[0],
                    position[0] < root.getWidth() / 2);
            menu.getLocationInWindow(position);
            assertTrue("The drawer action stays at the start edge in RTL",
                    position[0] > root.getWidth() / 2);
        });
    }

    private static NavController navigation(HomeActivity activity) {
        NavHostFragment host = (NavHostFragment) activity.getSupportFragmentManager()
                .findFragmentById(R.id.nav_host_fragment);
        return host.getNavController();
    }

    private static void assertTapSize(HomeActivity activity, int id) {
        View target = activity.findViewById(id);
        int min = activity.getResources().getDimensionPixelSize(R.dimen.crux_tap);
        assertTrue(target.getWidth() >= min && target.getHeight() >= min);
    }

    private static void assertVisible(HomeActivity activity, int id) {
        View view = activity.findViewById(id);
        assertNotNull(view);
        assertTrue(activity.getResources().getResourceEntryName(id) + " is clipped",
                view.getGlobalVisibleRect(new Rect()));
    }

    private static void assertContrast(Context context, int foreground, int background) {
        assertContrast(context, foreground, background, 4.5);
    }

    private static void assertWordmarkWidth(View wordmark) {
        assertNotNull(wordmark);
        var resources = wordmark.getResources();
        boolean tablet = resources.getConfiguration().smallestScreenWidthDp >= 600;
        int width = Math.round((tablet ? 94 : 64) * resources.getDisplayMetrics().density);
        assertEquals(width, wordmark.getWidth());
    }

    @org.junit.Test public void avatarAndMemoryAcceptSingleTap() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("localChat")));
        com.google.firebase.auth.FirebaseAuth.getInstance().signOut();
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var contract = new androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia();
        var request = new androidx.activity.result.PickVisualMediaRequest.Builder()
                .setMediaType(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE)
                .build();
        var intent = contract.createIntent(instrumentation.getTargetContext(), request);
        var filter = new android.content.IntentFilter(intent.getAction());
        if (intent.getType() != null) filter.addDataType(intent.getType());
        if (intent.getCategories() != null) {
            for (String category : intent.getCategories()) filter.addCategory(category);
        }
        var file = new File(SyntheticAttachmentProvider.directory(instrumentation.getTargetContext()), "avatar.jpg");
        Bitmap sample = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888);
        try (FileOutputStream stream = new FileOutputStream(file)) {
            assertTrue(sample.compress(Bitmap.CompressFormat.JPEG, 85, stream));
        } finally {
            sample.recycle();
        }
        var uri = SyntheticAttachmentProvider.fileUri(file.getName(), file.getName(), Long.toString(file.length()));
        var monitor = instrumentation.addMonitor(filter,
                new android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,
                        new android.content.Intent().setData(uri)), true);
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> navigation(activity).navigate(R.id.nav_profile));
            waitForLayout();
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.cardProfileImage))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            instrumentation.waitForIdleSync();
            assertEquals(1, monitor.getHits());
            long until = SystemClock.elapsedRealtime() + 5000;
            boolean[] loaded = {false};
            do {
                waitForLayout();
                screen.onActivity(activity -> loaded[0] = activity.findViewById(R.id.imgProfile).getPaddingLeft() == 0);
            } while (!loaded[0] && SystemClock.elapsedRealtime() < until);
            assertTrue("Selected JPEG displayed", loaded[0]);
            screen.onActivity(activity -> activity.findViewById(R.id.memoryAction).performClick());
            var input = androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.memoryNote));
            input.perform(androidx.test.espresso.action.ViewActions.click(),
                    androidx.test.espresso.action.ViewActions.replaceText("Synthetic"));
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button2))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            waitForLayout();
            input.check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
        } finally {
            instrumentation.removeMonitor(monitor);
            file.delete();
        }
    }

    private static void assertAuthHeader(MainActivity activity) {
        View header = activity.findViewById(R.id.authHeader);
        View form = activity.findViewById(R.id.nav_host_fragment_auth);
        View wordmark = activity.findViewById(R.id.cruxWordmark);
        assertEquals("Crux AI", ((android.widget.TextView) wordmark).getText().toString());
        View symbol = activity.findViewById(R.id.authSymbol);
        assertTrue(symbol.getRight() <= wordmark.getLeft() || wordmark.getRight() <= symbol.getLeft());
        assertTrue(wordmark.getRight() <= header.getWidth());
        assertTrue(wordmark.getBottom() <= header.getHeight());
        assertEquals(header.getBottom(), form.getTop());
    }

    private static void assertContrast(Context context, int foreground, int background, double minimum) {
        double ratio = ColorUtils.calculateContrast(ContextCompat.getColor(context, foreground),
                ContextCompat.getColor(context, background));
        assertTrue(context.getResources().getResourceEntryName(foreground) + " contrast " + ratio, ratio >= minimum);
    }

    private static void closeVisibleSheet() {
        // Wait for the sheet window. Sending Back during its entrance can pop the host screen.
        androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(android.R.id.button2))
                .inRoot(androidx.test.espresso.matcher.RootMatchers.isDialog())
                .perform(androidx.test.espresso.action.ViewActions.click());
        waitForLayout();
    }

    private static void waitForLayout() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        SystemClock.sleep(220);
    }

    static void capture(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("captureDesign"))) return;
        waitForLayout();
        SystemClock.sleep(300);
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Bitmap screenshot = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        File output = new File(instrumentation.getTargetContext().getCacheDir(), "design-" + name + ".png");
        try (FileOutputStream stream = new FileOutputStream(output)) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, stream));
        } finally {
            screenshot.recycle();
        }
    }
}
