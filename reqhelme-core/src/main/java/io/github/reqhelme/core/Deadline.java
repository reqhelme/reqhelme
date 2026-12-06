package io.github.reqhelme.core;

import java.time.Duration;
import java.util.Objects;

/**
 * Immutable monotonic deadline.
 *
 * <p>Arithmetic is overflow-safe: very large durations are saturated to {@link #MAX_BUDGET_NANOS}
 * so that subtraction-based comparisons never wrap and a deadline can never be silently extended
 * by rounding. Remaining time is rounded <em>down</em> (never up).
 */
public final class Deadline {

    /** Upper bound for a single budget (~73 years); larger values are treated as this value. */
    public static final long MAX_BUDGET_NANOS = Long.MAX_VALUE / 4;

    private static final Deadline NONE = new Deadline(MonotonicClock.system(), 0L, 0L, false);

    private final MonotonicClock clock;
    private final long startNanos;
    private final long deadlineNanos;
    private final boolean bounded;

    private Deadline(MonotonicClock clock, long startNanos, long deadlineNanos, boolean bounded) {
        this.clock = clock;
        this.startNanos = startNanos;
        this.deadlineNanos = deadlineNanos;
        this.bounded = bounded;
    }

    /** A deadline that never expires. Use sparingly; every library execution should be bounded. */
    public static Deadline none() {
        return NONE;
    }

    /** A deadline {@code budget} from now on the system monotonic clock. */
    public static Deadline after(Duration budget) {
        return after(budget, MonotonicClock.system());
    }

    /** A deadline {@code budget} from now on the given clock. */
    public static Deadline after(Duration budget, MonotonicClock clock) {
        Objects.requireNonNull(budget, "budget");
        Objects.requireNonNull(clock, "clock");
        if (budget.isNegative()) {
            throw new IllegalArgumentException("Deadline budget must not be negative: " + budget);
        }
        long now = clock.nanoTime();
        return new Deadline(clock, now, now + saturatedNanos(budget), true);
    }

    /** Converts a duration to nanoseconds, saturating instead of overflowing. */
    public static long saturatedNanos(Duration duration) {
        if (duration.isNegative()) {
            return 0L;
        }
        if (duration.getSeconds() >= MAX_BUDGET_NANOS / 1_000_000_000L) {
            return MAX_BUDGET_NANOS;
        }
        return Math.min(duration.toNanos(), MAX_BUDGET_NANOS);
    }

    public boolean isBounded() {
        return bounded;
    }

    public MonotonicClock clock() {
        return clock;
    }

    /** Remaining nanoseconds, never negative; {@link Long#MAX_VALUE} when unbounded. */
    public long remainingNanos() {
        if (!bounded) {
            return Long.MAX_VALUE;
        }
        long remaining = deadlineNanos - clock.nanoTime();
        return Math.max(0L, remaining);
    }

    /** Remaining time, never negative; a very large duration when unbounded. */
    public Duration remaining() {
        return bounded ? Duration.ofNanos(remainingNanos()) : Duration.ofNanos(MAX_BUDGET_NANOS);
    }

    public boolean isExpired() {
        return bounded && deadlineNanos - clock.nanoTime() <= 0L;
    }

    /** The total budget this deadline was created with ({@code null} when unbounded). */
    public Duration budget() {
        return bounded ? Duration.ofNanos(deadlineNanos - startNanos) : null;
    }

    /**
     * Caps a child limit (e.g. a per-attempt or per-phase timeout) by the remaining parent budget.
     *
     * @return nanoseconds to wait: {@code min(limit, remaining)}, never negative
     */
    public long capNanos(Duration limit) {
        long limitNanos = limit == null ? Long.MAX_VALUE : saturatedNanos(limit);
        return Math.min(limitNanos, remainingNanos());
    }

    /**
     * Returns the earlier of the two deadlines. A child can never extend a parent deadline: the
     * result is always at most as late as either input.
     */
    public Deadline earliest(Deadline other) {
        Objects.requireNonNull(other, "other");
        if (!other.bounded) {
            return this;
        }
        if (!bounded) {
            return other;
        }
        if (clock != other.clock) {
            throw new IllegalArgumentException("Cannot compare deadlines from different clocks");
        }
        return deadlineNanos - other.deadlineNanos <= 0L ? this : other;
    }

    /** A deadline that is {@code budget} from now but never later than this one. */
    public Deadline child(Duration budget) {
        return Deadline.after(budget, clock).earliest(this);
    }

    @Override
    public String toString() {
        return bounded ? "Deadline[remaining=" + remaining() + "]" : "Deadline[none]";
    }
}
