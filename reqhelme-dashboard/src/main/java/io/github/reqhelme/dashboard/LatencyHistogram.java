package io.github.reqhelme.dashboard;

import java.time.Duration;

/**
 * Fixed-bucket latency histogram (constant memory). Percentiles are approximate: reported as the
 * upper bound of the bucket that contains them. Not thread-safe; guarded by its owner.
 */
final class LatencyHistogram {

    private static final long[] BOUNDS_MILLIS = {1, 2, 5, 10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000,
            30_000, 60_000, Long.MAX_VALUE};

    private final long[] counts = new long[BOUNDS_MILLIS.length];
    private long total;
    private long maxMillis;

    void record(Duration latency) {
        long millis = latency.toMillis();
        for (int i = 0; i < BOUNDS_MILLIS.length; i++) {
            if (millis <= BOUNDS_MILLIS[i]) {
                counts[i]++;
                break;
            }
        }
        total++;
        maxMillis = Math.max(maxMillis, millis);
    }

    long count() {
        return total;
    }

    long maxMillis() {
        return maxMillis;
    }

    /** Upper bound in milliseconds of the bucket holding the given percentile (0-100), or 0 when empty. */
    long percentileMillis(double percentile) {
        if (total == 0) {
            return 0;
        }
        long rank = (long) Math.ceil(total * percentile / 100.0);
        long seen = 0;
        for (int i = 0; i < counts.length; i++) {
            seen += counts[i];
            if (seen >= rank) {
                return BOUNDS_MILLIS[i] == Long.MAX_VALUE ? maxMillis : BOUNDS_MILLIS[i];
            }
        }
        return maxMillis;
    }
}
