package com.furkanfidanoglu.cruxaisummarize.fragment;

import com.furkanfidanoglu.cruxaisummarize.util.helpers.CruxNotice;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.widget.Toast;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentTextDocBinding;

/** System recognition requires separate consent. No automatic message submission. */
final class OnDeviceDictation {
    private final FragmentTextDocBinding screen;
    private final Context context;
    interface Engine {
        void start(Intent request, RecognitionListener listener);
        void stop();
        void destroy();
    }

    interface Factory {
        boolean available(Context context);
        Engine create(Context context);
    }

    private static final Factory LOCAL = new Factory() {
        public boolean available(Context context) {
            return Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
        }
        public Engine create(Context context) {
            if (Build.VERSION.SDK_INT < 31) throw new UnsupportedOperationException();
            SpeechRecognizer recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            return wrap(recognizer);
        }
    };

    private static Engine wrap(SpeechRecognizer recognizer) {
        return new Engine() {
            public void start(Intent request, RecognitionListener listener) {
                recognizer.setRecognitionListener(listener);
                recognizer.startListening(request);
            }
            public void stop() { recognizer.stopListening(); }
            public void destroy() { recognizer.destroy(); }
        };
    }

    private static final Factory SYSTEM = new Factory() {
        public boolean available(Context context) { return SpeechRecognizer.isRecognitionAvailable(context); }
        public Engine create(Context context) { return wrap(SpeechRecognizer.createSpeechRecognizer(context)); }
    };

    private String unavailableLocalLanguage;
    private Runnable onLocalUnavailable;

    void onLocalUnavailable(Runnable retry) { onLocalUnavailable = retry; }

    private String language() {
        // Seed recognition independently of the app UI. Some engines ignore language switching.
        var locales = android.content.res.Resources.getSystem().getConfiguration().getLocales();
        for (int i = 0; i < locales.size(); i++) {
            if ("tr".equals(locales.get(i).getLanguage())) return "tr-TR";
        }
        return java.util.Locale.getDefault().toLanguageTag();
    }

    private String providerPreference() {
        String service = android.provider.Settings.Secure.getString(
                context.getContentResolver(), "voice_recognition_service");
        return "speechProviderAllowed:" + service;
    }

    private boolean hasMicrophone() {
        return context.getPackageManager().hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_MICROPHONE);
    }

    boolean needsConsent() {
        if (!hasMicrophone()) return false;
        if (factory != LOCAL && factory != SYSTEM) return false;
        factory = LOCAL;
        try {
            if (LOCAL.available(context) && !language().equals(unavailableLocalLanguage)) return false;
            if (!SYSTEM.available(context)) return false;
        } catch (RuntimeException unavailable) {
            return false;
        }
        if (context.getSharedPreferences("Settings", Context.MODE_PRIVATE).getBoolean(providerPreference(), false)) {
            factory = SYSTEM;
            return false;
        }
        return true;
    }

    void allowProvider() {
        context.getSharedPreferences("Settings", Context.MODE_PRIVATE).edit()
                .putBoolean(providerPreference(), true).apply();
        factory = SYSTEM;
    }

    private Factory factory;
    private Engine engine;
    private boolean saveDraft;
    private boolean stopping;
    private String original, preview, prefix;
    private final android.os.Handler timer = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable timeout = this::finish;
    private final Runnable restart = () -> { if (active() && !stopping) listen(false); };

    private void resetIdleTimer() {
        if (stopping) return;
        timer.removeCallbacks(timeout);
        timer.postDelayed(timeout, 10_000);
    }

    OnDeviceDictation(FragmentTextDocBinding screen) {
        this(screen, LOCAL);
    }

    OnDeviceDictation(FragmentTextDocBinding screen, Factory factory) {
        this.factory = factory;
        this.screen = screen;
        context = screen.getRoot().getContext();
    }

    boolean active() { return original != null; }

    boolean available() {
        try {
            if (hasMicrophone() && factory.available(context)) return true;
        } catch (RuntimeException unavailable) {
            // A missing speech service never falls back to network recognition.
        }
        failed();
        return false;
    }

    void start() {
        if (active() || !available()) return;
        saveDraft = screen.etMessage.isSaveEnabled();
        screen.etMessage.setSaveEnabled(false);
        original = preview = screen.etMessage.getText().toString();
        resetIdleTimer();
        screen.btnSend.setContentDescription(context.getString(R.string.crux_dictate_stop));
        screen.btnSend.setSelected(true);
        screen.voiceBar.setVisibility(android.view.View.VISIBLE);
        screen.btnAttach.setVisibility(android.view.View.GONE);
        screen.btnSend.setVisibility(android.view.View.GONE);
        screen.voiceSend.setEnabled(false);
        screen.voiceSend.setAlpha(0.4f);
        screen.voiceStop.setEnabled(true);
        screen.btnSend.setImageResource(R.drawable.crux_stop);
        listen(true);
    }

    private void continueListening() {
        if (stopping || !active()) { finish(); return; }
        Engine old = engine;
        engine = null;
        old.destroy();
        timer.postDelayed(restart, 200);
    }

    private void listen(boolean first) {
        prefix = preview;
        try {
            Engine session = factory.create(context);
            engine = session;
            RecognitionListener listener = new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    if (first && engine == session) CruxNotice.makeText(context, R.string.crux_listening, Toast.LENGTH_SHORT).show();
                }
                @Override public void onPartialResults(Bundle data) {
                    if (engine == session) update(data);
                }
                @Override public void onResults(Bundle data) {
                    if (engine != session) return;
                    update(data);
                    if (engine == session) continueListening();
                }
                @Override public void onError(int code) {
                    if (engine != session) return;
                    if (!stopping && factory == LOCAL && onLocalUnavailable != null
                            && (code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                            || code == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
                            && preview.equals(original) && SYSTEM.available(context)) {
                        unavailableLocalLanguage = language();
                        finish();
                        onLocalUnavailable.run();
                        return;
                    }
                    if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                        continueListening();
                    else failed();
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onEndOfSpeech() {}
                @Override public void onRmsChanged(float rms) {
                    if (engine == session) screen.voiceWave.sample(rms);
                }
                @Override public void onBufferReceived(byte[] data) {}
                @Override public void onEvent(int type, Bundle data) {}
            };
            Intent request = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language())
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, factory != SYSTEM);
            if (Build.VERSION.SDK_INT >= 34) {
                request.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                        .putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                                RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
            }
            session.start(request, listener);
        } catch (RuntimeException unavailable) {
            failed();
        }
    }

    private void update(Bundle data) {
        if (!preview.contentEquals(screen.etMessage.getText())) {
            finish(); // Manual edits always win.
            return;
        }
        var results = data == null ? null : data.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (results == null || results.isEmpty() || results.get(0) == null || results.get(0).trim().isEmpty())
            return;
        String gap = prefix.isEmpty() || Character.isWhitespace(prefix.charAt(prefix.length() - 1)) ? "" : " ";
        String next = prefix + gap + results.get(0).trim();
        if (preview.equals(next)) return;
        String before = preview;
        screen.etMessage.setText(next);
        preview = screen.etMessage.getText().toString();
        if (!before.equals(preview)) resetIdleTimer();
        screen.etMessage.setSelection(preview.length());
        screen.voiceSend.setEnabled(true);
        screen.voiceSend.setAlpha(1f);
    }

    void stop() {
        if (!active() || stopping) return;
        if (engine == null) { finish(); return; }
        stopping = true;
        screen.voiceStop.setEnabled(false);
        try {
            timer.removeCallbacks(timeout);
            timer.postDelayed(timeout, 1500);
            engine.stop();
        } catch (RuntimeException unavailable) {
            failed();
        }
    }

    private void failed() {
        if (preview != null && !preview.equals(original)) {
            boolean interrupted = !stopping;
            finish();
            if (interrupted) CruxNotice.makeText(context, R.string.crux_dictate_error, Toast.LENGTH_LONG).show();
            return;
        }
        cancel();
        CruxNotice.makeText(context, R.string.crux_dictate_error, Toast.LENGTH_LONG).show();
    }

    void cancel() {
        if (preview != null && preview.contentEquals(screen.etMessage.getText())) {
            screen.etMessage.setText(original);
            screen.etMessage.setSelection(screen.etMessage.length());
        }
        finish();
    }

    void finish() {
        boolean wasActive = active();
        Engine old = engine;
        if (original != null) screen.etMessage.setSaveEnabled(saveDraft);
        engine = null;
        stopping = false;
        original = preview = prefix = null;
        timer.removeCallbacks(restart);
        timer.removeCallbacks(timeout);
        boolean empty = screen.etMessage.length() == 0;
        screen.btnSend.setImageResource(empty ? R.drawable.crux_wave : R.drawable.crux_icon_arrow_up);
        screen.btnSend.setContentDescription(context.getString(empty ? R.string.crux_dictate : R.string.crux_send_message));
        screen.btnSend.setSelected(false);
        screen.voiceWave.clear();
        screen.voiceBar.setVisibility(android.view.View.GONE);
        if (wasActive) {
            screen.btnAttach.setVisibility(android.view.View.VISIBLE);
            screen.btnSend.setVisibility(android.view.View.VISIBLE);
        }
        if (old != null) old.destroy();
    }
}
