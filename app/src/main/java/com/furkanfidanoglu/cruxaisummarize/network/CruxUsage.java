package com.furkanfidanoglu.cruxaisummarize.network;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.functions.FirebaseFunctions;

import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class CruxUsage {
    public final boolean premium;
    public final int remaining;
    public final int limit;
    public final int freeLimit;
    public final int premiumLimit;
    public final long summaries;
    public final long savedMinutes;

    private CruxUsage(Map<?, ?> data) {
        String plan = String.valueOf(data.get("plan"));
        if (!"free".equals(plan) && !"premium".equals(plan)) {
            throw new IllegalStateException("Invalid plan.");
        }
        premium = "premium".equals(plan);
        remaining = Math.toIntExact(count(data, "remaining"));
        limit = Math.toIntExact(count(data, "limit"));
        freeLimit = Math.toIntExact(count(data, "freeLimit"));
        premiumLimit = Math.toIntExact(count(data, "premiumLimit"));
        summaries = count(data, "summaries");
        savedMinutes = count(data, "savedMinutes");
        if (remaining > limit || freeLimit <= 0 || premiumLimit < freeLimit
                || limit != (premium ? premiumLimit : freeLimit)) {
            throw new IllegalStateException("Invalid quota.");
        }
    }

    private static long count(Map<?, ?> data, String key) {
        Object value = data.get(key);
        if (!(value instanceof Number) || ((Number) value).longValue() < 0) {
            throw new IllegalStateException("Invalid usage counter.");
        }
        return ((Number) value).longValue();
    }

    public static Task<CruxUsage> load(FirebaseUser account) {
        return AppVerification.check().onSuccessTask(ignored -> {
            if (account == null || account != FirebaseAuth.getInstance().getCurrentUser()) {
                throw new IllegalStateException("Account changed.");
            }
            return FirebaseFunctions.getInstance().getHttpsCallable("cruxUsageV3")
                    .withTimeout(35, TimeUnit.SECONDS).call();
        }).onSuccessTask(result -> {
            if (account != FirebaseAuth.getInstance().getCurrentUser()) {
                throw new IllegalStateException("Account changed.");
            }
            Object data = result.getData();
            if (!(data instanceof Map)) throw new IllegalStateException("Missing usage status.");
            return Tasks.forResult(new CruxUsage((Map<?, ?>) data));
        });
    }
}
