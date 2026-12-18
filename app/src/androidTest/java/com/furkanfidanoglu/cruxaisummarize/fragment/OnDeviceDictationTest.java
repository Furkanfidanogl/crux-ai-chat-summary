package com.furkanfidanoglu.cruxaisummarize.fragment;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.LayoutInflater;

import androidx.test.core.app.ActivityScenario;

import com.furkanfidanoglu.cruxaisummarize.databinding.FragmentTextDocBinding;
import com.furkanfidanoglu.cruxaisummarize.view.HomeActivity;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;

import static org.junit.Assert.*;

public class OnDeviceDictationTest {
    @org.junit.Before public void clearExpiredDemoSession() {
        var app = com.google.firebase.FirebaseApp.getInstance();
        if ("demo-crux-p02".equals(app.getOptions().getProjectId()))
            com.google.firebase.auth.FirebaseAuth.getInstance(app).signOut();
    }

    private static class Fake implements OnDeviceDictation.Factory {
        RecognitionListener listener;
        int opened, destroyed, stopped;
        boolean available = true;
        public boolean available(Context context) { return available; }
        public OnDeviceDictation.Engine create(Context context) {
            opened++;
            return new OnDeviceDictation.Engine() {
                public void start(Intent request, RecognitionListener callback) {
                    assertTrue(request.getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false));
                    assertTrue(request.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false));
                    if (android.os.Build.VERSION.SDK_INT >= 34) {
                        assertTrue(request.getBooleanExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, false));
                        assertEquals(RecognizerIntent.LANGUAGE_SWITCH_BALANCED,
                                request.getStringExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH));
                        assertFalse(request.hasExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES));
                    }
                    listener = callback;
                }
                public void stop() { stopped++; }
                public void destroy() { destroyed++; }
            };
        }
    }

    private static Bundle result(String text) {
        Bundle b = new Bundle();
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,
                new ArrayList<>(Collections.singletonList(text)));
        return b;
    }

    @Test public void englishInterfaceDoesNotRestrictDictationLanguages() {
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var config = new android.content.res.Configuration(activity.getResources().getConfiguration());
                config.setLocale(java.util.Locale.US);
                var context = new android.view.ContextThemeWrapper(
                        activity.createConfigurationContext(config), activity.getTheme());
                var ui = FragmentTextDocBinding.inflate(LayoutInflater.from(context));
                var mic = new OnDeviceDictation(ui, new Fake());
                mic.start();
                assertTrue(mic.active());
                mic.cancel();
            });
        }
    }

    @Test public void sentencesContinueUntilTextIsUnchangedForTenSeconds() {
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            Fake fake = new Fake();
            OnDeviceDictation[] mic = new OnDeviceDictation[1];
            FragmentTextDocBinding[] ui = new FragmentTextDocBinding[1];
            screen.onActivity(activity -> {
                ui[0] = FragmentTextDocBinding.inflate(LayoutInflater.from(activity));
                mic[0] = new OnDeviceDictation(ui[0], fake);
                mic[0].start();
                fake.listener.onResults(result("İlk cümle."));
                fake.listener.onResults(result("Geç sonuç"));
            });
            android.os.SystemClock.sleep(550);
            screen.onActivity(activity -> {
                assertEquals(2, fake.opened);
                fake.listener.onError(SpeechRecognizer.ERROR_NO_MATCH);
            });
            android.os.SystemClock.sleep(550);
            screen.onActivity(activity -> {
                assertEquals(3, fake.opened);
                fake.listener.onPartialResults(result("İkinci"));
                fake.listener.onPartialResults(result("İkinci cümle."));
            });
            android.os.SystemClock.sleep(9250);
            screen.onActivity(activity -> {
                assertTrue(mic[0].active());
                fake.listener.onPartialResults(result("İkinci cümle."));
            });
            android.os.SystemClock.sleep(1200);
            screen.onActivity(activity -> {
                assertFalse(mic[0].active());
                assertEquals(fake.opened, fake.destroyed);
                assertEquals("İlk cümle. İkinci cümle.", ui[0].etMessage.getText().toString());
            });
        }
    }

    @Test public void recognizerReceivesTheActiveInterfaceLanguage() {
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                String[] languages = {"tr", "en", "de", "es", "fr", "ko"};
                String[] samples = {"Merhaba", "Hello", "Grüße", "¿Qué tal?", "Ça va", "안녕하세요"};
                for (int i = 0; i < languages.length; i++) {
                    var config = new android.content.res.Configuration(activity.getResources().getConfiguration());
                    config.setLocale(java.util.Locale.forLanguageTag(languages[i]));
                    var context = new android.view.ContextThemeWrapper(
                            activity.createConfigurationContext(config), activity.getTheme());
                    var binding = FragmentTextDocBinding.inflate(LayoutInflater.from(context));
                    Fake fake = new Fake();
                    var mic = new OnDeviceDictation(binding, fake);
                    mic.start();
                    fake.listener.onPartialResults(result(samples[i]));
                    assertEquals(samples[i], binding.etMessage.getText().toString());
                    fake.listener.onResults(result(samples[i] + "!"));
                    assertEquals(samples[i] + "!", binding.etMessage.getText().toString());
                    assertEquals(1, fake.destroyed);
                    assertTrue(mic.active());
                    mic.stop();
                    assertFalse(mic.active());
                }
            });
        }
    }

    @Test public void editsSurviveErrorsCancellationAndLateResults() {
        try (var screen = ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(activity -> {
                var binding = FragmentTextDocBinding.inflate(LayoutInflater.from(activity));
                var input = binding.etMessage;
                Fake fake = new Fake();
                var mic = new OnDeviceDictation(binding, fake);
                input.setText("Taslak");
                mic.start();
                assertFalse(input.isSaveEnabled());
                assertEquals(android.view.View.VISIBLE, binding.voiceBar.getVisibility());
                assertFalse(binding.voiceSend.isEnabled());
                RecognitionListener first = fake.listener;
                first.onRmsChanged(7f);
                first.onPartialResults(result("ilk"));
                assertEquals("Taslak ilk", input.getText().toString());
                assertTrue(binding.voiceSend.isEnabled());
                mic.cancel();
                assertEquals(android.view.View.GONE, binding.voiceBar.getVisibility());
                assertEquals("Taslak", input.getText().toString());
                assertTrue(input.isSaveEnabled());
                mic.start();
                first.onResults(result("geç"));
                assertEquals("Taslak", input.getText().toString());
                fake.listener.onPartialResults(result("yeni"));
                mic.stop();
                mic.stop();
                assertEquals(1, fake.stopped);
                fake.listener.onResults(result("yeni sonuç"));
                assertEquals("Taslak yeni sonuç", input.getText().toString());
                assertFalse(mic.active());
                mic.start();
                input.setText("Düzenledim");
                fake.listener.onResults(result("eski"));
                assertEquals("Düzenledim", input.getText().toString());
                for (int error : new int[]{SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS}) {
                    mic.start();
                    fake.listener.onPartialResults(result("ara"));
                    fake.listener.onError(error);
                    assertEquals("Düzenledim ara", input.getText().toString());
                    input.setText("Düzenledim");
                    assertFalse(mic.active());
                }
                fake.available = false;
                mic.start();
                assertFalse(mic.active());
                assertEquals(5, fake.opened);
                assertEquals(fake.opened, fake.destroyed);
            });
        }
    }
}
