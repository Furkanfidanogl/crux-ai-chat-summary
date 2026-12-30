package com.furkanfidanoglu.cruxaisummarize.network;

import static org.junit.Assert.*;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.furkanfidanoglu.cruxaisummarize.R;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseNetworkException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class VerificationFlowTest {
    @Test public void verifiedRequestCanContinue() throws Exception {
        Task<Boolean> sent = AppVerification.awaitVerification(Tasks.forResult("synthetic"))
                .onSuccessTask(ignored -> Tasks.forResult(true));
        assertTrue(Tasks.await(sent, 5, TimeUnit.SECONDS));
    }

    @Test public void rejectedRequestNeverSendsOrAsksForLogin() throws Exception {
        assertBlocked(new Exception("403"), R.string.crux_app_verification);
    }

    @Test public void offlineRequestKeepsNetworkGuidance() throws Exception {
        assertBlocked(new FirebaseNetworkException("offline"), R.string.error_internet);
    }

    private void assertBlocked(Exception failure, int expected) throws Exception {
        AtomicBoolean dispatched = new AtomicBoolean();
        Task<Void> result = AppVerification.awaitVerification(Tasks.forException(failure))
                .onSuccessTask(ignored -> {
                    dispatched.set(true);
                    return Tasks.forResult(null);
                });
        try {
            Tasks.await(result, 5, TimeUnit.SECONDS);
            fail("Dispatch must stop");
        } catch (ExecutionException blocked) {
            assertEquals(expected, AppVerification.message(result.getException(), R.string.error_auth));
        }
        assertFalse(dispatched.get());
    }
}
