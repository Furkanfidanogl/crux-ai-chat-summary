package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

public class BaseActivity extends AppCompatActivity {

    @Override
    protected void attachBaseContext(Context newBase) {
        newBase = updateLocale(newBase);
        super.attachBaseContext(newBase);
    }

    protected Context updateLocale(Context context) {
        SharedPreferences prefs = context.getSharedPreferences("Settings", Context.MODE_PRIVATE);

        Locale system = android.content.res.Resources.getSystem().getConfiguration().getLocales().get(0);
        String fallback = supportedLanguage(system.getLanguage()) ? system.getLanguage() : "en";
        String selected = prefs.getString("My_Lang", fallback);
        Locale locale = Locale.forLanguageTag(supportedLanguage(selected) ? selected : fallback);
        android.content.res.Configuration config =
                new android.content.res.Configuration(context.getResources().getConfiguration());
        config.setLocale(locale);
        return context.createConfigurationContext(config);
    }

    public void changeAppLanguage(String language) {
        if (!supportedLanguage(language)) return;
        java.util.Locale current = getResources().getConfiguration().getLocales().get(0);
        getSharedPreferences("Settings", Context.MODE_PRIVATE).edit().putString("My_Lang", language).apply();
        if (!language.equals(current.getLanguage())) recreate();
    }

    private static boolean supportedLanguage(String language) {
        return java.util.Arrays.asList("en", "tr", "de", "es", "fr", "ko").contains(language);
    }
}
