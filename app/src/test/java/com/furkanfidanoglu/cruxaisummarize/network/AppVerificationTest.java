package com.furkanfidanoglu.cruxaisummarize.network;

import com.furkanfidanoglu.cruxaisummarize.R;
import java.net.UnknownHostException;
import org.junit.Test;
import java.util.concurrent.TimeoutException;
import static org.junit.Assert.assertEquals;

public class AppVerificationTest {
    @Test public void failedAttestationIsNotASignInFailure() {
        assertEquals(R.string.crux_app_verification, AppVerification.message(
                new AppVerification.Failure(new Exception("403")), R.string.error_auth));
    }

    @Test public void transportErrorsKeepTheirOwnRemedy() {
        assertEquals(R.string.error_timeout, AppVerification.message(
                new AppVerification.Failure(new TimeoutException()), R.string.error_auth));
        assertEquals(R.string.error_internet, AppVerification.message(
                new AppVerification.Failure(new Exception(new UnknownHostException())), R.string.error_auth));
    }

    @Test public void unrelatedFailuresKeepTheirFallback() {
        assertEquals(R.string.crux_usage_unavailable, AppVerification.message(
                new IllegalStateException(), R.string.crux_usage_unavailable));
    }
}
