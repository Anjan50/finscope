package com.finscope.sec;

import java.time.Duration;

/** Spaces out requests across all threads so FinScope stays within SEC's request limit. */
final class RequestPacer {
    private final long intervalNanos;
    private long nextSlot = System.nanoTime();

    RequestPacer(Duration interval) {
        this.intervalNanos = interval.toNanos();
    }

    void awaitTurn() throws InterruptedException {
        long wait;
        synchronized (this) {
            long now = System.nanoTime();
            long slot = Math.max(now, nextSlot);
            nextSlot = slot + intervalNanos;
            wait = slot - now;
        }
        if (wait > 0) {
            Thread.sleep(Duration.ofNanos(wait));
        }
    }
}
