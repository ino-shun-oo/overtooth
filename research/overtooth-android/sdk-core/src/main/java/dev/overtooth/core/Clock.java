package dev.overtooth.core;

/** Monotonic time and sleeping, so that timing code can run in virtual time under test. */
public interface Clock {
    long nanoTime();

    /** Blocks until {@link #nanoTime()} is at least {@code deadlineNs}. Returns at once if it already is. */
    void sleepUntil(long deadlineNs) throws InterruptedException;

    /** The real clock. */
    Clock SYSTEM = new Clock() {
        @Override
        public long nanoTime() {
            return System.nanoTime();
        }

        @Override
        public void sleepUntil(long deadlineNs) throws InterruptedException {
            long wait = deadlineNs - System.nanoTime();
            if (wait > 0) Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
        }
    };
}
