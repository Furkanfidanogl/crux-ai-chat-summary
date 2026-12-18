package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

public final class SummaryPreferences {
    private static final String[] LENGTHS = {"short", "balanced", "detailed"};
    private static final String[] FORMATS = {"paragraph", "bullets"};

    public final int length;
    public final int format;

    public SummaryPreferences(int length, int format) {
        this.length = length >= 0 && length < LENGTHS.length ? length : 1;
        this.format = format >= 0 && format < FORMATS.length ? format : 0;
    }

    public static SummaryPreferences read(Context context, String uid) {
        SharedPreferences saved = preferences(context);
        return new SummaryPreferences(saved.getInt(uid + ".length", 1), saved.getInt(uid + ".format", 0));
    }

    public void save(Context context, String uid) {
        preferences(context).edit().putInt(uid + ".length", length).putInt(uid + ".format", format).apply();
    }

    public static void clear(Context context, String uid) {
        preferences(context).edit().remove(uid + ".length").remove(uid + ".format").apply();
    }

    public Map<String, String> forRequest() {
        Map<String, String> values = new java.util.HashMap<>();
        values.put("length", LENGTHS[length]);
        values.put("format", FORMATS[format]);
        return java.util.Collections.unmodifiableMap(values);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("CruxSummaryPreferences", Context.MODE_PRIVATE);
    }
}
