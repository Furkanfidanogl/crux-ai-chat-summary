package com.furkanfidanoglu.cruxaisummarize.util.helpers;

import java.util.concurrent.Future;

/**
 * Tracks one attachment job so a queued, running, cancelled or completed job releases its
 * app-owned temporary file exactly once.
 *
 * <p>A {@link Future#cancel(boolean)} can suppress a queued task before its {@code finally} block
 * ever runs. This helper keeps the ownership decision outside the worker: cancelling a job that
 * has not started releases the file immediately, while a running job releases it from its own
 * {@code finally} block.</p>
 */
public final class AttachmentJob {
    private final Runnable cleanup;
    private Future<?> future;
    private boolean started;
    private boolean cancelled;
    private boolean released;

    public AttachmentJob(Runnable cleanup) {
        this.cleanup = cleanup;
    }

    /** Called by the worker as its first statement; false means cancellation won the race. */
    public synchronized boolean begin() {
        if (cancelled) return false;
        started = true;
        return true;
    }

    public synchronized void attach(Future<?> running) {
        this.future = running;
        if (cancelled) running.cancel(true);
    }

    public synchronized void cancel() {
        if (cancelled) return;
        cancelled = true;
        if (!started) releaseLocked();
        if (future != null) future.cancel(true);
    }

    /** Releases the owned file once, whether the job completed, failed or was cancelled mid-run. */
    public synchronized void release() {
        if (released) return;
        releaseLocked();
    }

    private void releaseLocked() {
        if (released) return;
        released = true;
        if (cleanup != null) cleanup.run();
    }
}
