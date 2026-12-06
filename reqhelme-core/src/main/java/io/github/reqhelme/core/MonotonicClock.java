package io.github.reqhelme.core;

/**
 * Source of monotonic time used for every deadline, budget and duration measurement.
 *
 * <p>Wall-clock time is never used for elapsed-time decisions. Tests may inject a controllable
 * implementation. Values are only meaningful relative to other values from the same clock.
 */
@FunctionalInterface
public interface MonotonicClock {

    /** Current monotonic time in nanoseconds (arbitrary origin, may be negative). */
    long nanoTime();

    /** The system monotonic clock backed by {@link System#nanoTime()}. */
    static MonotonicClock system() {
        return SystemClock.INSTANCE;
    }

    /** Singleton system clock. */
    enum SystemClock implements MonotonicClock {
        INSTANCE;

        @Override
        public long nanoTime() {
            return System.nanoTime();
        }
    }
}
