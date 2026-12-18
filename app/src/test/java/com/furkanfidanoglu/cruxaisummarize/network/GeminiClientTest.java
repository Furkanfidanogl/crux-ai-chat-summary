package com.furkanfidanoglu.cruxaisummarize.network;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class GeminiClientTest {
    @Test public void retriesUseTwelveSecondsOfBackoffAcrossAtMostThreeAdditionalCalls() {
        long totalDelay = 0;
        for (int attempt = 0; attempt < 3; attempt++) {
            totalDelay += GeminiClient.retryDelay(attempt, 70_000 - totalDelay);
        }
        assertEquals(12_000, totalDelay);
        assertEquals(-1, GeminiClient.retryDelay(3, 70_000));
    }

    @Test public void skipsRetryIfBackoffWouldExhaustRequestBudget() {
        assertEquals(-1, GeminiClient.retryDelay(0, 0));
        assertEquals(-1, GeminiClient.retryDelay(0, 1_999));
        assertEquals(-1, GeminiClient.retryDelay(1, 4_000));
        assertEquals(4_000, GeminiClient.retryDelay(1, 4_001));
    }
}
