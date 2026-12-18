package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.appcompat.app.AppCompatDelegate;

public final class Appearance {
    private static final int[] MODES = {AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO, AppCompatDelegate.MODE_NIGHT_YES};

    private Appearance() {}

    public static int choice(Context context) {
        int choice = preferences(context).getInt("appearance", 0);
        return choice >= 0 && choice < MODES.length ? choice : 0;
    }

    public static void restore(Context context) {
        AppCompatDelegate.setDefaultNightMode(MODES[choice(context)]);
    }

    public static void set(Context context, int choice) {
        if (choice < 0 || choice >= MODES.length) return;
        preferences(context).edit().putInt("appearance", choice).apply();
        restore(context);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("Settings", Context.MODE_PRIVATE);
    }
}
