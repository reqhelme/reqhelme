package io.github.reqhelme.client.remote;

import io.github.reqhelme.client.orchestration.RequestScope;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/**
 * Settles a mutation whose outcome is unknown (the request may have reached the server before a
 * timeout or connection failure) by asking the server instead of blindly sending it again.
 *
 * <pre>{@code
 * String key = "order-" + orderId;
 * Reconciliation.Result<Payment> result = Reconciliation
 *         .attempt(() -> payments.post().uri("/payments").idempotencyKey(key).body(charge).retrieve().body(Payment.class))
 *         .lookup(() -> payments.get().uri("/payments?idempotencyKey={k}", key)
 *                 .exchange((req, res) -> res.status().value() == 404 ? LookupResult.absent()
 *                         : LookupResult.found(res.bodyTo(Payment.class))))
 *         .budget(Duration.ofSeconds(5))
 *         .execute();
 * }</pre>
 *
 * <p>Only failures with {@link RemoteOutcome#UNKNOWN} (directly or as the cause of an exception mapped
 * by an exception handler) are reconciled; everything else, including
 * caller cancellation, propagates unchanged. The lookup is retried while it answers
 * {@link LookupResult.Kind#UNKNOWN} or fails, within the budget. The budget runs inside the current
 * {@link RequestScope}, so reserve it there: a scope that already expired leaves no time to look.
 * When the lookup says the operation is absent the original failure is thrown, unless
 * {@link #resubmitWhenAbsent()} allows exactly one more attempt.
 *
 * <p>Immutable once built; a definition can be executed many times.
 *
 * @param <T> result type
 */
public final class Reconciliation<T> {

    /** How the returned value was obtained. */
    public enum Path {
        /** The first attempt succeeded. */
        DIRECT,
        /** The attempt's outcome was unknown and the lookup found the result. */
        RECONCILED,
        /** The lookup said the operation was absent and the single resubmission succeeded. */
        RESUBMITTED
    }

    /** Value plus how it was obtained, for logs and metrics. */
    public record Result<T>(T value, Path path, RuntimeException originalFailure) {
    }

    private static final Duration DEFAULT_BUDGET = Duration.ofSeconds(5);
    private static final Duration DEFAULT_LOOKUP_DELAY = Duration.ofMillis(200);
    private static final int DEFAULT_LOOKUPS = 3;
    private static final int MAX_CAUSE_DEPTH = 10;

    private final Supplier<? extends T> attempt;
    private final Supplier<LookupResult<T>> lookup;
    private final Duration budget;
    private final int maxLookups;
    private final Duration lookupDelay;
    private final boolean resubmitWhenAbsent;

    private Reconciliation(Supplier<? extends T> attempt, Supplier<LookupResult<T>> lookup, Duration budget,
                           int maxLookups, Duration lookupDelay, boolean resubmitWhenAbsent) {
        this.attempt = attempt;
        this.lookup = lookup;
        this.budget = budget;
        this.maxLookups = maxLookups;
        this.lookupDelay = lookupDelay;
        this.resubmitWhenAbsent = resubmitWhenAbsent;
    }

    /** The mutation to run. */
    public static <T> Reconciliation<T> attempt(Supplier<? extends T> attempt) {
        return new Reconciliation<>(Objects.requireNonNull(attempt, "attempt"), null, DEFAULT_BUDGET, DEFAULT_LOOKUPS,
                DEFAULT_LOOKUP_DELAY, false);
    }

    /** How to find out whether the mutation took effect. Required. */
    public Reconciliation<T> lookup(Supplier<LookupResult<T>> lookup) {
        return new Reconciliation<>(attempt, Objects.requireNonNull(lookup, "lookup"), budget, maxLookups, lookupDelay,
                resubmitWhenAbsent);
    }

    /** Total time for lookups after an unknown outcome (default 5s). */
    public Reconciliation<T> budget(Duration budget) {
        Objects.requireNonNull(budget, "budget");
        if (budget.isNegative() || budget.isZero()) {
            throw new IllegalArgumentException("budget must be positive");
        }
        return new Reconciliation<>(attempt, lookup, budget, maxLookups, lookupDelay, resubmitWhenAbsent);
    }

    /** Lookups to try while the answer is unknown (default 3), with a pause between them (default 200ms). */
    public Reconciliation<T> lookups(int maxLookups, Duration delay) {
        if (maxLookups < 1) {
            throw new IllegalArgumentException("maxLookups must be >= 1");
        }
        Objects.requireNonNull(delay, "delay");
        if (delay.isNegative()) {
            throw new IllegalArgumentException("delay must not be negative");
        }
        return new Reconciliation<>(attempt, lookup, budget, maxLookups, delay, resubmitWhenAbsent);
    }

    /**
     * Allows one more attempt when the lookup reports the operation absent. Only enable this when
     * the lookup is authoritative or the request carries an idempotency key the server honours.
     */
    public Reconciliation<T> resubmitWhenAbsent() {
        return new Reconciliation<>(attempt, lookup, budget, maxLookups, lookupDelay, true);
    }

    /** Runs the attempt and, if needed, reconciliation. */
    public Result<T> execute() {
        if (lookup == null) {
            throw new IllegalStateException("lookup is required");
        }
        RuntimeException original;
        try {
            return new Result<>(attempt.get(), Path.DIRECT, null);
        } catch (RuntimeException e) {
            if (!isUnknown(e)) {
                throw e;
            }
            original = e;
        }
        LookupResult<T> found = reconcile(original);
        switch (found.kind()) {
            case FOUND -> {
                return new Result<>(found.value(), Path.RECONCILED, original);
            }
            case ABSENT -> {
                if (!resubmitWhenAbsent) {
                    throw original;
                }
                try {
                    return new Result<>(attempt.get(), Path.RESUBMITTED, original);
                } catch (RuntimeException again) {
                    if (isUnknown(again)) {
                        again.addSuppressed(original);
                        throw new UnknownOutcomeException("Outcome of the resubmitted operation is unknown", again,
                                requestId(again));
                    }
                    throw again;
                }
            }
            default -> throw new UnknownOutcomeException("Could not establish whether the operation took effect",
                    original, requestId(original));
        }
    }

    /** Shorthand for {@code execute().value()}. */
    public T executeForValue() {
        return execute().value();
    }

    private LookupResult<T> reconcile(RuntimeException original) {
        return RequestScope.builder().timeout(budget).call(() -> {
            RequestScope scope = RequestScope.current().orElseThrow();
            RuntimeException lastFailure = null;
            for (int i = 0; i < maxLookups; i++) {
                if (i > 0 && !pause(scope)) {
                    break;
                }
                if (scope.isCancelled()) {
                    break;
                }
                try {
                    LookupResult<T> result = Objects.requireNonNull(lookup.get(), "lookup returned null");
                    if (result.kind() != LookupResult.Kind.UNKNOWN) {
                        return result;
                    }
                } catch (RuntimeException e) {
                    lastFailure = e;
                }
            }
            if (lastFailure != null) {
                original.addSuppressed(lastFailure);
            }
            return LookupResult.unknown();
        });
    }

    /** Waits between lookups; {@code false} if the budget would run out first. */
    private boolean pause(RequestScope scope) {
        long nanos = lookupDelay.toNanos();
        if (nanos >= scope.deadline().remainingNanos()) {
            return false;
        }
        long until = System.nanoTime() + nanos;
        long left;
        while ((left = until - System.nanoTime()) > 0 && !scope.isCancelled()) {
            LockSupport.parkNanos(left);
            if (Thread.interrupted()) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return !scope.isCancelled();
    }

    /** Also looks through causes, so failures mapped by exception handlers are still recognized. */
    private static boolean isUnknown(RuntimeException e) {
        ReqHelmeException failure = reqHelmeFailure(e);
        if (failure == null || failure.getRemoteOutcome() != RemoteOutcome.UNKNOWN) {
            return false;
        }
        return !(failure instanceof ReqHelmeCancelledException cancelled
                && cancelled.getReason() == CancellationReason.CALLER);
    }

    private static ReqHelmeException reqHelmeFailure(Throwable e) {
        Throwable current = e;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof ReqHelmeException failure) {
                return failure;
            }
            current = current.getCause();
        }
        return null;
    }

    private static String requestId(RuntimeException e) {
        ReqHelmeException failure = reqHelmeFailure(e);
        return failure == null ? null : failure.getRequestId();
    }
}
