package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

public class AttachmentJobTest {
    @Test public void cancelBeforeStartReleasesOwnedFileExactlyOnce() {
        AtomicInteger releases = new AtomicInteger();
        AttachmentJob job = new AttachmentJob(releases::incrementAndGet);

        job.cancel();
        job.release();

        assertEquals(1, releases.get());
        assertFalse("A cancelled queued job must never begin", job.begin());
    }

    @Test public void runningJobReleasesFromItsWorker() {
        AtomicInteger releases = new AtomicInteger();
        AttachmentJob job = new AttachmentJob(releases::incrementAndGet);

        assertTrue(job.begin());
        job.cancel();
        assertEquals("The worker still owns the file while it runs", 0, releases.get());
        job.release();
        assertEquals(1, releases.get());
        job.release();
        assertEquals(1, releases.get());
    }

    @Test public void completionReleasesWithoutCancellation() {
        AtomicInteger releases = new AtomicInteger();
        AttachmentJob job = new AttachmentJob(releases::incrementAndGet);
        assertTrue(job.begin());
        job.release();
        assertEquals(1, releases.get());
    }

    @Test public void cancelAfterAttachCancelsTheFuture() {
        AtomicInteger releases = new AtomicInteger();
        AttachmentJob job = new AttachmentJob(releases::incrementAndGet);
        FutureTask<Void> task = new FutureTask<>(() -> null);

        job.attach(task);
        job.cancel();

        assertTrue(task.isCancelled());
        assertEquals(1, releases.get());
    }
}
