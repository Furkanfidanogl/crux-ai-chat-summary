package com.furkanfidanoglu.cruxaisummarize;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.FrameMetrics;
import android.view.Window;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.furkanfidanoglu.cruxaisummarize.data.model.MessageModel;
import com.furkanfidanoglu.cruxaisummarize.util.managers.SessionManager;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;
import com.google.firebase.Timestamp;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class ChatFrameProbeTest {
    /** App-side release-to-frame latency, excluding hardware input and display scanout. */
    @Test public void measureChatTouchFrames() throws Exception {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 29);
        var runner = InstrumentationRegistry.getInstrumentation();
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("touchProbe")));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class);
             var out = new java.io.PrintWriter(new java.io.File(
                     runner.getTargetContext().getCacheDir(), "touch-frames.txt"))) {
            for (int id : new int[] { R.id.btnAttach, R.id.btnAttach, R.id.btnNewChat,
                    R.id.openNavigation, R.id.drawerLanguage, R.id.drawerPlans }) {
                SystemClock.sleep(550);
                long deadline = SystemClock.uptimeMillis() + 5000;
                boolean[] ready = {false};
                do {
                    screen.onActivity(activity -> {
                        android.view.View button = activity.findViewById(id);
                        ready[0] = activity.hasWindowFocus() && button != null && button.isEnabled()
                                && button.isShown() && button.getGlobalVisibleRect(new android.graphics.Rect());
                    });
                    if (!ready[0]) SystemClock.sleep(60);
                } while (!ready[0] && SystemClock.uptimeMillis() < deadline);
                assertTrue("Not ready: " + runner.getTargetContext().getResources().getResourceEntryName(id), ready[0]);
                var frame = new java.util.concurrent.CountDownLatch(1);
                long[] duration = new long[1];
                screen.onActivity(activity -> {
                    android.view.View target = activity.findViewById(id);
                    android.graphics.Rect rect = new android.graphics.Rect();
                    assertTrue(target.getGlobalVisibleRect(rect));
                    long time = SystemClock.uptimeMillis();
                    long start = SystemClock.elapsedRealtimeNanos();
                    for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN,
                            android.view.MotionEvent.ACTION_UP}) {
                        var event = android.view.MotionEvent.obtain(time, time, action, rect.centerX(), rect.centerY(), 0);
                        activity.dispatchTouchEvent(event);
                        event.recycle();
                    }
                    android.view.View root = activity.getWindow().getDecorView();
                    root.post(() -> {
                        root.getViewTreeObserver().registerFrameCommitCallback(() -> {
                            duration[0] = SystemClock.elapsedRealtimeNanos() - start;
                            frame.countDown();
                        });
                        root.invalidate();
                    });
                });
                assertTrue(frame.await(4, java.util.concurrent.TimeUnit.SECONDS));
                out.println(runner.getTargetContext().getResources().getResourceEntryName(id) + " " + duration[0]/1000000);
                if (id == R.id.drawerLanguage) {
                    SystemClock.sleep(400);
                    runner.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK);
                }
            }
            screen.onActivity(activity -> assertTrue(activity.findViewById(R.id.plansContentLayout).isShown()));
        }
    }

    @Test public void measureCanvasGradientAndCardShadowGpuCost() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("gpuProbe")));
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 31);
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            for (boolean styled : new boolean[]{false, true}) {
                var samples = new ConcurrentLinkedQueue<Long>();
                var completion = new java.util.concurrent.CountDownLatch(1);
                Window.OnFrameMetricsAvailableListener listener = (window, metrics, missed) -> {
                    long took = metrics.getMetric(FrameMetrics.GPU_DURATION);
                    if (took > 0 && metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0) samples.add(took);
                };
                screen.onActivity(activity -> {
                    ViewForGpuProbe canvas = new ViewForGpuProbe(activity, styled, completion);
                    activity.getWindow().addOnFrameMetricsAvailableListener(listener, new Handler(android.os.Looper.getMainLooper()));
                    activity.setContentView(canvas);
                });
                try {
                    assertTrue(completion.await(8, java.util.concurrent.TimeUnit.SECONDS));
                } finally {
                    screen.onActivity(activity -> activity.getWindow().removeOnFrameMetricsAvailableListener(listener));
                }
                var sorted = new ArrayList<>(samples);
                Collections.sort(sorted);
                assertTrue("Platform reported too few GPU samples", sorted.size() >= 20);
                Log.i("CruxFrameProbe", String.format(java.util.Locale.ROOT,
                        "canvasGpu styled=%s samples=%d p50Ms=%.2f p95Ms=%.2f", styled,
                        sorted.size(), sorted.get(sorted.size() / 2) / 1e6,
                        sorted.get((int) Math.ceil(sorted.size() * .95) - 1) / 1e6));
            }
        }
    }

    private static final class ViewForGpuProbe extends android.widget.FrameLayout {
        private final java.util.concurrent.CountDownLatch complete;
        private final android.view.View card;
        private int frames;

        ViewForGpuProbe(android.content.Context context, boolean styled, java.util.concurrent.CountDownLatch complete) {
            super(context);
            this.complete = complete;
            setWillNotDraw(false);
            setBackgroundResource(styled ? R.drawable.crux_plan_canvas : R.color.crux_surface);
            card = new android.view.View(context);
            card.setBackgroundResource(R.drawable.crux_quiet_background);
            card.setElevation(styled ? 8 * getResources().getDisplayMetrics().density : 0);
            LayoutParams bounds = new LayoutParams(getResources().getDisplayMetrics().widthPixels / 2, 200,
                    android.view.Gravity.CENTER);
            addView(card, bounds);
        }

        @Override protected void dispatchDraw(android.graphics.Canvas canvas) {
            super.dispatchDraw(canvas);
            if (++frames == 60) {
                complete.countDown();
                return;
            }
            postOnAnimation(() -> {
                card.setTranslationY(frames % 30);
                invalidate();
            });
        }
    }

    @Test public void measureRetainedChatObjects() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("heapProbe")));
        SessionManager session = SessionManager.getInstance();
        instrumentation.runOnMainSync(() -> {
            session.clearSession();
            session.setActiveChatId("heap-probe");
            for (int index = 0; index < 420; index++) {
                session.addMessage(new MessageModel("heap-" + index, "model",
                        "Synthetic message " + index, "TEXT", Timestamp.now()));
            }
            assertTrue(session.getActiveMessages().size() == 420);
        });
        try {
            dumpHeap("chat-loaded");
        } finally {
            instrumentation.runOnMainSync(session::clearSession);
        }
        dumpHeap("chat-cleared");
    }

    private static void dumpHeap(String name) throws java.io.IOException {
        // Compare retained objects after collection rather than pending garbage.
        Runtime.getRuntime().gc();
        SystemClock.sleep(250);
        Runtime.getRuntime().gc();
        var cache = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
        var output = new java.io.File(cache, name + ".hprof");
        android.os.Debug.dumpHprofData(output.getAbsolutePath());
    }

    @Test public void measureBindingCostsForChatRows() {
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("frameProbe")));
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var adapter = new com.furkanfidanoglu.cruxaisummarize.adapter.ChatAdapter();
                RecyclerView parent = activity.findViewById(R.id.chatRecyclerView);
                Timestamp now = Timestamp.now();
                MessageModel pdf = new MessageModel("pdf", "user", "", "DOC", now);
                pdf.setFileName("Synthetic-document.pdf");
                pdf.setMediaMime("application/pdf");
                MessageModel audio = new MessageModel("audio", "user", "", "AUDIO", now);
                audio.setFileName("Synthetic-audio.mp3");
                audio.setMediaMime("audio/mpeg");
                MessageModel image = new MessageModel("image", "user", "", "IMAGE", now);
                image.setFileName("Synthetic-photo.jpg");
                android.graphics.Bitmap fixture = android.graphics.Bitmap.createBitmap(16, 16,
                        android.graphics.Bitmap.Config.ARGB_8888);
                try (var bytes = new java.io.ByteArrayOutputStream()) {
                    assertTrue(fixture.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, bytes));
                    image.setImage(bytes.toByteArray());
                } catch (java.io.IOException impossible) {
                    throw new AssertionError(impossible);
                } finally {
                    fixture.recycle();
                }
                adapter.setMessages(List.of(
                        new MessageModel("user", "user", "Summarize this https://example.test/article", "TEXT", now),
                        new MessageModel("reply", "model", "Synthetic summary. ".repeat(160), "TEXT", now),
                        pdf, audio, image));
                String[] types = {"user-text", "long-reply", "pdf-attachment", "audio-attachment", "image-attachment"};
                for (int position = 0; position < types.length; position++) {
                    var holder = adapter.onCreateViewHolder(parent, adapter.getItemViewType(position));
                    for (int i = 0; i < 5; i++) adapter.onBindViewHolder(holder, position);
                    long[] durations = new long[40];
                    for (int i = 0; i < durations.length; i++) {
                        long start = SystemClock.elapsedRealtimeNanos();
                        adapter.onBindViewHolder(holder, position);
                        durations[i] = SystemClock.elapsedRealtimeNanos() - start;
                    }
                    java.util.Arrays.sort(durations);
                    Log.i("CruxFrameProbe", String.format(java.util.Locale.ROOT,
                            "rowBind type=%s samples=%d p50Ms=%.3f p95Ms=%.3f", types[position],
                            durations.length, durations[durations.length / 2] / 1e6, durations[37] / 1e6));
                }
            });
        }
    }

    @Test public void measureFramesWhileKeyboardOpens() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("frameProbe")));
        HandlerThread sampler = new HandlerThread("crux-ime-frame-probe");
        sampler.start();
        AtomicInteger frames = new AtomicInteger();
        AtomicInteger missedDeadlines = new AtomicInteger();
        AtomicInteger lost = new AtomicInteger();
        Window.OnFrameMetricsAvailableListener listener = (window, metrics, missed) -> {
            frames.incrementAndGet();
            lost.addAndGet(missed);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                long deadline = metrics.getMetric(FrameMetrics.DEADLINE);
                if (deadline > 0 && metrics.getMetric(FrameMetrics.TOTAL_DURATION) > deadline) {
                    missedDeadlines.incrementAndGet();
                }
            }
        };
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> activity.getWindow().addOnFrameMetricsAvailableListener(
                    listener, new Handler(sampler.getLooper())));
            // Use the same focused-window and touch path as the user, including on OEM keyboards.
            androidx.test.espresso.Espresso.onView(androidx.test.espresso.matcher.ViewMatchers.withId(R.id.etMessage))
                    .perform(androidx.test.espresso.action.ViewActions.click());
            long timeout = SystemClock.elapsedRealtime() + 8000;
            boolean[] visible = {false};
            do {
                screen.onActivity(activity -> {
                    var insets = ViewCompat.getRootWindowInsets(activity.findViewById(R.id.main));
                    visible[0] = insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
                });
                if (visible[0] && frames.get() > 0) break;
                SystemClock.sleep(50);
            } while (SystemClock.elapsedRealtime() < timeout);
            assertTrue("The Android keyboard must open", visible[0]);
            // Insets can report the IME visible before its entrance animation settles.
            SystemClock.sleep(350);
            screen.onActivity(activity -> activity.getWindow().removeOnFrameMetricsAvailableListener(listener));
            assertTrue("The app must draw frames while opening the keyboard", frames.get() > 0);
            Log.i("CruxFrameProbe", "imeOpen frames=" + frames.get() + " missedDeadlines="
                    + missedDeadlines.get() + " lostSamples=" + lost.get());
        } finally {
            sampler.quitSafely();
        }
    }

    @Test public void measureLongReplyAndScrollFrames() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("frameProbe")));
        SessionManager session = SessionManager.getInstance();
        HandlerThread sampler = new HandlerThread("crux-frame-probe");
        sampler.start();
        ConcurrentLinkedQueue<Long> durations = new ConcurrentLinkedQueue<>();
        AtomicInteger dropped = new AtomicInteger();
        AtomicInteger missedDeadlines = new AtomicInteger();
        Window.OnFrameMetricsAvailableListener listener = (window, metrics, missed) -> {
            durations.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION));
            dropped.addAndGet(missed);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                long deadline = metrics.getMetric(FrameMetrics.DEADLINE);
                if (deadline > 0 && metrics.getMetric(FrameMetrics.TOTAL_DURATION) > deadline) {
                    missedDeadlines.incrementAndGet();
                }
            }
        };
        instrumentation.runOnMainSync(session::clearSession);
        long launchTime = SystemClock.elapsedRealtime();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                assertTrue(activity.findViewById(R.id.chatOpening).isShown());
                Log.i("CruxFrameProbe", "firstChatReadyMs=" + (SystemClock.elapsedRealtime() - launchTime));
                activity.getWindow().addOnFrameMetricsAvailableListener(listener, new Handler(sampler.getLooper()));
                session.setActiveChatId("chat_frame_probe");
                for (int index = 0; index < 64; index++) {
                    String content = "Sentetik sohbet yanıtı " + index + ". ";
                    session.addMessage(new MessageModel("row-" + index, "model", content.repeat(45),
                            "TEXT", Timestamp.now()));
                }
                session.changed(session.getActiveChatId());
            });
            instrumentation.waitForIdleSync();
            SystemClock.sleep(250);
            screen.onActivity(activity -> {
                RecyclerView list = activity.findViewById(R.id.chatRecyclerView);
                assertTrue(list.isShown());
                list.smoothScrollBy(0, -list.getHeight() * 3, null, 700);
            });
            SystemClock.sleep(850);
            screen.onActivity(activity -> activity.getWindow().removeOnFrameMetricsAvailableListener(listener));
            List<Long> samples = new ArrayList<>(durations);
            assertTrue("Expected multiple measured scroll frames", samples.size() >= 8);
            Collections.sort(samples);
            long slow = samples.stream().filter(nanos -> nanos > 16_666_667).count();
            Log.i("CruxFrameProbe", String.format(java.util.Locale.ROOT,
                    "longReplyAndScroll frames=%d p50Ms=%.2f p95Ms=%.2f above16_67ms=%d missedDeadlines=%d droppedSamples=%d",
                    samples.size(), samples.get(samples.size() / 2) / 1e6,
                    samples.get((int) Math.ceil(samples.size() * .95) - 1) / 1e6,
                    slow, missedDeadlines.get(), dropped.get()));
        } finally {
            instrumentation.runOnMainSync(session::clearSession);
            sampler.quitSafely();
        }
    }

    /** Observe the final draw coordinates, including pre-draw scroll corrections. */
    private static final class ReplyFrames implements android.view.ViewTreeObserver.OnDrawListener {
        private final RecyclerView list;
        private final int position;
        private int samples;
        private int previousBottom;
        private int previousLength;
        private int retreats;
        private int maxOverflow;
        private boolean actionsShown;

        ReplyFrames(RecyclerView list, int position) {
            this.list = list;
            this.position = position;
        }

        @Override public void onDraw() {
            var last = list.getLayoutManager().findViewByPosition(position);
            if (last == null) return;
            var text = last.<com.furkanfidanoglu.cruxaisummarize.view.ReplyTextView>findViewById(R.id.textBotMessage);
            if (text == null) return;
            int bottom = last.getTop() + text.getBottom();
            boolean actions = last.findViewById(R.id.copyReply).isShown();
            if (samples > 0 && (bottom < previousBottom || text.visibleLength() < previousLength
                    || (actionsShown && !actions))) retreats++;
            maxOverflow = Math.max(maxOverflow, last.getBottom() + list.getPaddingBottom() - list.getHeight());
            samples++;
            previousBottom = bottom;
            previousLength = text.visibleLength();
            actionsShown = actions;
        }

        void verify() {
            list.getViewTreeObserver().removeOnDrawListener(this);
            assertTrue("No frames from the latest reply", samples > 0);
            assertTrue("Reply moved backwards on " + retreats + " frames", retreats == 0);
            assertTrue("Last row overshot viewport by " + maxOverflow + " px", maxOverflow == 0);
            var row = list.getLayoutManager().findViewByPosition(position);
            assertTrue("Latest reply was lost", row != null);
            for (int id : new int[] { R.id.copyReply, R.id.shareReply }) {
                var action = row.findViewById(id);
                assertTrue("Action missing on the latest reply", action.isShown()
                        && action.getGlobalVisibleRect(new android.graphics.Rect()));
            }
        }
    }

    @Test public void measureFreshReply() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("frameProbe")));
        SessionManager session = SessionManager.getInstance();
        HandlerThread sampler = new HandlerThread("crux-frame-probe");
        sampler.start();
        ConcurrentLinkedQueue<Long> durations = new ConcurrentLinkedQueue<>();
        AtomicInteger dropped = new AtomicInteger();
        AtomicInteger missedDeadlines = new AtomicInteger();
        Window.OnFrameMetricsAvailableListener listener = (window, metrics, missed) -> {
            long total = metrics.getMetric(FrameMetrics.TOTAL_DURATION);
            if (total <= 0 || total > 10_000_000_000L) return;
            durations.add(total);
            dropped.addAndGet(missed);
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                long deadline = metrics.getMetric(FrameMetrics.DEADLINE);
                if (deadline > 0 && metrics.getMetric(FrameMetrics.TOTAL_DURATION) > deadline) {
                    missedDeadlines.incrementAndGet();
                }
            }
        };
        instrumentation.runOnMainSync(session::clearSession);
        long launchTime = SystemClock.elapsedRealtime();
        try (ActivityScenario<HomeActivity> screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                assertTrue(activity.findViewById(R.id.chatOpening).isShown());
                Log.i("CruxFrameProbe", "firstChatReadyMs=" + (SystemClock.elapsedRealtime() - launchTime));
                activity.getWindow().addOnFrameMetricsAvailableListener(listener, new Handler(sampler.getLooper()));
                session.setActiveChatId("chat_frame_probe");
                session.addMessage(new MessageModel("intro", "user", "Bir plan yaz", "TEXT", Timestamp.now()));
                session.changed(session.getActiveChatId());
            });
            SystemClock.sleep(900);
            for (int round = 0; round < 3; round++) {
                durations.clear();
                missedDeadlines.set(0);
                dropped.set(0);
                final int id = round;
                ReplyFrames[] probe = new ReplyFrames[1];
                screen.onActivity(activity -> {
                    RecyclerView list = activity.findViewById(R.id.chatRecyclerView);
                    probe[0] = new ReplyFrames(list, list.getAdapter().getItemCount());
                    list.getViewTreeObserver().addOnDrawListener(probe[0]);
                    String body = "### Plan\nBirlikte çalışırken **önce** dosyaları kontrol et. "
                            .repeat(new int[] { 28, 65, 112 }[id]);
                    MessageModel reply = new MessageModel("reply-" + id, "model", body, "TEXT", Timestamp.now());
                    reply.markFresh();
                    session.addMessage(reply);
                    session.changed(session.getActiveChatId());
                });
                SystemClock.sleep(5500);
                screen.onActivity(activity -> probe[0].verify());
                List<Long> samples = new ArrayList<>(durations);
                assertTrue("Expected multiple measured animation frames", samples.size() >= 8);
                Collections.sort(samples);
                long slow = samples.stream().filter(nanos -> nanos > 16_666_667).count();
                Log.i("CruxFrameProbe", String.format(java.util.Locale.ROOT,
                        "reveal frames=%d p50Ms=%.2f p95Ms=%.2f above16_67ms=%d missedDeadlines=%d droppedSamples=%d",
                        samples.size(), samples.get(samples.size() / 2) / 1e6,
                        samples.get((int) Math.ceil(samples.size() * .95) - 1) / 1e6,
                        slow, missedDeadlines.get(), dropped.get()));
            }
            screen.onActivity(activity -> activity.getWindow().removeOnFrameMetricsAvailableListener(listener));
        } finally {
            instrumentation.runOnMainSync(session::clearSession);
            sampler.quitSafely();
        }
    }
}
