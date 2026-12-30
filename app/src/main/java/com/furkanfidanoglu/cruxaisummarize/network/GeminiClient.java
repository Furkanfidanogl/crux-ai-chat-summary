package com.furkanfidanoglu.cruxaisummarize.network;

import android.os.SystemClock;
import android.util.Log;

import com.furkanfidanoglu.cruxaisummarize.R;
import com.furkanfidanoglu.cruxaisummarize.data.model.ChatContext;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.functions.FirebaseFunctions;
import com.google.firebase.functions.FirebaseFunctionsException;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class GeminiClient {

    private static final String TAG = "GeminiClient";
    private static final int MAX_RETRIES = 3;
    private static final int MAX_CONCURRENT_REQUESTS = 2;
    private static final long REQUEST_TIMEOUT_MS = 70_000;
    private static final String FUNCTION_NAME = "cruxChatV3";

    private static GeminiClient instance;
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private static final AtomicInteger activeRequests = new AtomicInteger(0);
    private final AtomicInteger rejectedRequests = new AtomicInteger();

    public static synchronized GeminiClient getInstance() {
        if (instance == null) {
            instance = new GeminiClient();
        }
        return instance;
    }

    private GeminiClient() {
    }

    public void sendMessage(android.content.res.Resources resources, FirebaseUser owner,
            String requestId, String text, String pageText, String mediaUrl,
            String mediaType, List<Map<String, String>> history, String memory,
            Map<String, String> summaryPreferences, boolean temporary, List<Map<String,String>> batch, BooleanSupplier canceled,
            GeminiCallback callback) {
        if (!tryAcquireRequestSlot()) {
            Log.d(TAG, "Queue rejections=" + rejectedRequests.incrementAndGet());
            notifyError(callback, new GeminiException(GeminiErrorType.OVERLOADED,
                    resources.getString(R.string.system_busy)));
            return;
        }
        long started = SystemClock.elapsedRealtime();
        Map<String, Object> payload = new HashMap<>();
        payload.put("requestId", requestId);
        if (temporary) payload.put("temporary", true);
        if (pageText != null) payload.put("pageText", pageText);
        if (ChatContext.hasText(text)) payload.put("text", ChatContext.clip(text, ChatContext.MAX_PROMPT));
        if (!history.isEmpty()) payload.put("history", history);
        if (memory != null) payload.put("memory", memory);
        payload.put("summaryPreferences", summaryPreferences);
        if (batch != null) payload.put("attachments", batch);
        else if ("DOC".equals(mediaType) && mediaUrl == null) payload.put("mediaType", "DOC");
        else if (mediaUrl != null) {
            payload.put("mediaUrl", mediaUrl);
            payload.put("mediaType", mediaType);
        }
        AppVerification.check().addOnCompleteListener(executor, check -> {
            if (check.isSuccessful()) {
                sendWithRetry(resources, payload, callback, owner, canceled, 0, started);
                return;
            }
            activeRequests.decrementAndGet();
            if (canceled.getAsBoolean() || owner != FirebaseAuth.getInstance().getCurrentUser()) return;
            int message = AppVerification.message(check.getException(), R.string.crux_app_verification);
            notifyError(callback, new GeminiException(GeminiErrorType.VERIFICATION, resources.getString(message)));
        });
    }

    private boolean tryAcquireRequestSlot() {
        while (true) {
            int current = activeRequests.get();
            if (current >= MAX_CONCURRENT_REQUESTS) return false;
            if (activeRequests.compareAndSet(current, current + 1)) return true;
        }
    }

    private void sendWithRetry(android.content.res.Resources resources, Map<String, Object> payload, GeminiCallback callback,
            FirebaseUser owner, BooleanSupplier canceled, int retry, long started) {
        if (canceled.getAsBoolean() || owner != FirebaseAuth.getInstance().getCurrentUser()) {
            activeRequests.decrementAndGet();
            return;
        }
        long remaining = REQUEST_TIMEOUT_MS - (SystemClock.elapsedRealtime() - started);
        if (remaining <= 0) {
            activeRequests.decrementAndGet();
            notifyError(callback, new GeminiException(GeminiErrorType.TIMEOUT,
                    resources.getString(R.string.error_timeout)));
            return;
        }
        if (retry == 0) Log.d(TAG, "Request preparation ms=" + (REQUEST_TIMEOUT_MS - remaining));
        long dispatched = SystemClock.elapsedRealtime();
        FirebaseFunctions.getInstance().getHttpsCallable(FUNCTION_NAME)
                .withTimeout(remaining, TimeUnit.MILLISECONDS)
                .call(payload)
                .addOnSuccessListener(executor, result -> {
                    activeRequests.decrementAndGet();
                    if (canceled.getAsBoolean() || owner != FirebaseAuth.getInstance().getCurrentUser()) return;
                    Log.d(TAG, "Request response ms=" + (SystemClock.elapsedRealtime() - dispatched));
                    Object data = result.getData();
                    Object response = data instanceof Map ? ((Map<?, ?>) data).get("response") : null;
                    if (!(response instanceof String)) {
                        notifyError(callback, new GeminiException(GeminiErrorType.UNKNOWN,
                                resources.getString(R.string.crux_chat_invalid_response)));
                    } else if (!ChatContext.hasText((String) response)) {
                        notifyError(callback, new GeminiException(GeminiErrorType.EMPTY_RESPONSE,
                                resources.getString(R.string.error_empty)));
                    } else {
                        Object model = ((Map<?, ?>) data).get("modelVersion");
                        Object excerpt = ((Map<?, ?>) data).get("audioExcerpt");
                        notifySuccess(callback, (String) response,
                                model instanceof String ? ChatContext.clip((String) model, 120) : null,
                                excerpt instanceof String ? ChatContext.clip((String) excerpt, 8000) : null);
                    }
                })
                .addOnFailureListener(executor, error -> {
                    if (canceled.getAsBoolean() || owner != FirebaseAuth.getInstance().getCurrentUser()) {
                        activeRequests.decrementAndGet();
                        return;
                    }
                    long delay = retryDelay(retry, REQUEST_TIMEOUT_MS - (SystemClock.elapsedRealtime() - started));
                    if (!payload.containsKey("temporary") && delay >= 0 && shouldRetry(error)) {
                        Log.d(TAG, "Request retry=" + (retry + 1) + " delayMs=" + delay);
                        executor.schedule(() -> sendWithRetry(resources, payload, callback, owner, canceled, retry + 1, started),
                                delay, TimeUnit.MILLISECONDS);
                    } else {
                        activeRequests.decrementAndGet();
                        notifyError(callback, mapToFriendlyException(resources, error, "AUDIO".equals(payload.get("mediaType"))));
                    }
                });
    }

    static long retryDelay(int retriesUsed, long remainingMs) {
        if (retriesUsed < 0 || retriesUsed >= MAX_RETRIES) return -1;
        long delay = (retriesUsed + 1) * 2_000L;
        return delay < remainingMs ? delay : -1;
    }

    private boolean shouldRetry(Throwable t) {
        if (t instanceof FirebaseFunctionsException) {
            FirebaseFunctionsException ffe = (FirebaseFunctionsException) t;
            FirebaseFunctionsException.Code code = ffe.getCode();
            if ("empty_response".equals(safeLower(ffe.getMessage()))) return false;
            if (ffe.getDetails() instanceof Map
                    && Boolean.FALSE.equals(((Map<?, ?>) ffe.getDetails()).get("retryable"))) return false;
            return code == FirebaseFunctionsException.Code.UNAVAILABLE ||
                    code == FirebaseFunctionsException.Code.DEADLINE_EXCEEDED ||
                    code == FirebaseFunctionsException.Code.INTERNAL;
        }

        String msg = safeLower(t.getMessage());
        return msg.contains("timeout") ||
                msg.contains("network") ||
                msg.contains("connection") ||
                msg.contains("socket");
    }

    // ─── ERROR MAPPING ──────────────────────────────────────────
    private GeminiException mapToFriendlyException(android.content.res.Resources resources, Throwable t, boolean audio) {
        if (t instanceof FirebaseFunctionsException) {
            FirebaseFunctionsException ffe = (FirebaseFunctionsException) t;
            Object errorDetails = ffe.getDetails();
            Object reason = errorDetails instanceof Map ? ((Map<?, ?>) errorDetails).get("reason") : null;
            String serverMsg = safeLower(reason instanceof String ? (String) reason : ffe.getMessage());

            switch (ffe.getCode()) {
                case INVALID_ARGUMENT:
                    if (audio && serverMsg.equals("provider_rejected_input")) {
                        return new GeminiException(GeminiErrorType.UNKNOWN,
                                resources.getString(R.string.crux_audio_unreadable));
                    }
                    if (serverMsg.contains("media")) {
                        return new GeminiException(GeminiErrorType.UNKNOWN,
                                resources.getString(serverMsg.contains("too_large")
                                        ? R.string.error_media_too_large : R.string.crux_attachment_type));
                    }
                    return new GeminiException(GeminiErrorType.UNKNOWN,
                            resources.getString(R.string.error_unknown));

                case UNAUTHENTICATED:
                    return new GeminiException(GeminiErrorType.AUTH,
                            resources.getString(R.string.crux_request_verification));

                case PERMISSION_DENIED:
                    if (serverMsg.contains("safety")) {
                        return new GeminiException(GeminiErrorType.SAFETY,
                                resources.getString(R.string.error_safety));
                    }
                    if (serverMsg.contains("recitation")) {
                        return new GeminiException(GeminiErrorType.SAFETY,
                                resources.getString(R.string.error_recitation));
                    }
                    return new GeminiException(GeminiErrorType.ACCESS,
                            resources.getString(R.string.perm_denied));

                case RESOURCE_EXHAUSTED:
                    if (ffe.getDetails() instanceof Map) {
                        Map<?, ?> details = (Map<?, ?>) ffe.getDetails();
                        if ("TEXT_RATE_LIMIT".equals(details.get("reason"))) {
                            return new GeminiException(GeminiErrorType.QUOTA, resources.getString(R.string.crux_text_throttle));
                        }
                        if ("DAILY_LIMIT_REACHED".equals(details.get("reason"))) {
                            return new GeminiException(GeminiErrorType.QUOTA,
                                    resources.getString("premium".equals(details.get("plan"))
                                            ? R.string.limit_reached_msg_premium
                                            : R.string.limit_reached_msg_free));
                        }
                    }
                    return new GeminiException(GeminiErrorType.QUOTA,
                            resources.getString(R.string.error_429));

                case UNAVAILABLE:
                    if (serverMsg.contains("request_in_progress")) {
                        return new GeminiException(GeminiErrorType.NETWORK,
                                resources.getString(R.string.crux_generation_in_progress));
                    }
                    return new GeminiException(GeminiErrorType.NETWORK,
                            resources.getString(R.string.error_503));

                case DEADLINE_EXCEEDED:
                    return new GeminiException(GeminiErrorType.TIMEOUT,
                            resources.getString(R.string.error_timeout));

                case FAILED_PRECONDITION:
                    if (serverMsg.contains("request_outcome_unknown")) {
                        return new GeminiException(GeminiErrorType.UNKNOWN,
                                resources.getString(R.string.crux_generation_unknown));
                    }
                    return new GeminiException(GeminiErrorType.UNKNOWN,
                            resources.getString(R.string.error_unknown));

                case NOT_FOUND:
                    return new GeminiException(GeminiErrorType.NETWORK,
                            resources.getString(R.string.error_404));

                case INTERNAL:
                    if (serverMsg.contains("empty")) {
                        return new GeminiException(GeminiErrorType.EMPTY_RESPONSE,
                                resources.getString(R.string.error_empty));
                    }
                    return new GeminiException(GeminiErrorType.UNKNOWN,
                            resources.getString(R.string.error_unknown));

                default:
                    break;
            }
        }

        // Fallback for non-Firebase errors (network issues etc.)
        String msg = safeLower(t.getMessage());
        Log.w(TAG, "Non-Firebase request failure");

        if (msg.contains("network") || msg.contains("connect") || msg.contains("unreachable")) {
            return new GeminiException(GeminiErrorType.NETWORK,
                    resources.getString(R.string.error_internet));
        }

        return new GeminiException(GeminiErrorType.UNKNOWN,
                resources.getString(R.string.error_unknown));
    }

    private String safeLower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.US);
    }

    private void notifySuccess(GeminiCallback callback, String response, String modelVersion, String excerpt) {
        try {
            callback.onSuccess(response, modelVersion, excerpt);
        } catch (RuntimeException callbackError) {
            Log.e(TAG, "Success callback failed");
        }
    }

    private void notifyError(GeminiCallback callback, Throwable error) {
        try {
            callback.onError(error);
        } catch (RuntimeException callbackError) {
            Log.e(TAG, "Error callback failed");
        }
    }

    public interface GeminiCallback {
        void onSuccess(String response, String modelVersion, String excerpt);

        void onError(Throwable t);
    }

    public enum GeminiErrorType {
        NETWORK, QUOTA, AUTH, ACCESS, VERIFICATION, SAFETY, EMPTY_RESPONSE,
        INITIALIZING, UNKNOWN, TIMEOUT, OVERLOADED
    }

    public static class GeminiException extends Exception {
        public final GeminiErrorType type;

        public GeminiException(GeminiErrorType type, String message) {
            super(message);
            this.type = type;
        }

        public GeminiException(GeminiErrorType type, Throwable cause) {
            super(cause);
            this.type = type;
        }
    }
}
