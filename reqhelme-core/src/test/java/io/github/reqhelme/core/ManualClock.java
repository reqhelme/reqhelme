package io.github.reqhelme.core;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

final class ManualClock implements MonotonicClock {

    private final AtomicLong nanos = new AtomicLong(1_000_000L);

    @Override
    public long nanoTime() {
        return nanos.get();
    }

    void advance(Duration duration) {
        nanos.addAndGet(duration.toNanos());
    }
}
