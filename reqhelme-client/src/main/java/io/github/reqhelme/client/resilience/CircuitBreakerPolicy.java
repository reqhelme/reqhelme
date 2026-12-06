package io.github.reqhelme.client.resilience;

import java.time.Duration;
import java.util.Objects;

/**
 * Circuit breaker settings. Off by default; {@link #defaults()}: open when at least 50 % of the
 * last 100 calls failed (after at least 20 calls), stay open 30 s, then allow 5 trial calls.
 *
 * <p>Failures are 5xx responses, transport failures and timeouts. 4xx responses, caller
 * cancellation and local admission rejections are not failures. Slow calls count only when
 * {@code slowCallDuration} is set.
 *
 * @param failureRateThreshold  percent of failed calls that opens the breaker
 * @param slowCallRateThreshold percent of slow calls that opens the breaker
 * @param slowCallDuration      calls longer than this are slow, or {@code null} to ignore duration
 * @param windowSize            number of recent calls considered
 * @param minimumCalls          calls needed before rates are evaluated
 * @param openDuration          time spent open before trial calls are allowed
 * @param halfOpenCalls         trial calls allowed while half-open
 * @param scope                 one breaker per client, or one per origin (bounded) of each client
 */
public record CircuitBreakerPolicy(int failureRateThreshold, int slowCallRateThreshold, Duration slowCallDuration,
                                   int windowSize, int minimumCalls, Duration openDuration, int halfOpenCalls,
                                   Scope scope) {

    /** What one breaker instance covers. */
    public enum Scope {
        CLIENT, ORIGIN
    }

    public CircuitBreakerPolicy {
        if (failureRateThreshold < 1 || failureRateThreshold > 100 || slowCallRateThreshold < 1
                || slowCallRateThreshold > 100) {
            throw new IllegalArgumentException("Rate thresholds must be between 1 and 100");
        }
        if (windowSize < 1 || minimumCalls < 1 || halfOpenCalls < 1) {
            throw new IllegalArgumentException("windowSize, minimumCalls and halfOpenCalls must be >= 1");
        }
        Objects.requireNonNull(openDuration, "openDuration");
        Objects.requireNonNull(scope, "scope");
    }

    public static CircuitBreakerPolicy defaults() {
        return new CircuitBreakerPolicy(50, 100, null, 100, 20, Duration.ofSeconds(30), 5, Scope.CLIENT);
    }

    public CircuitBreakerPolicy failureRateThreshold(int percent) {
        return new CircuitBreakerPolicy(percent, slowCallRateThreshold, slowCallDuration, windowSize, minimumCalls,
                openDuration, halfOpenCalls, scope);
    }

    public CircuitBreakerPolicy slowCalls(Duration duration, int ratePercent) {
        return new CircuitBreakerPolicy(failureRateThreshold, ratePercent, duration, windowSize, minimumCalls,
                openDuration, halfOpenCalls, scope);
    }

    public CircuitBreakerPolicy window(int size, int minimum) {
        return new CircuitBreakerPolicy(failureRateThreshold, slowCallRateThreshold, slowCallDuration, size, minimum,
                openDuration, halfOpenCalls, scope);
    }

    public CircuitBreakerPolicy openDuration(Duration duration) {
        return new CircuitBreakerPolicy(failureRateThreshold, slowCallRateThreshold, slowCallDuration, windowSize,
                minimumCalls, duration, halfOpenCalls, scope);
    }

    public CircuitBreakerPolicy halfOpenCalls(int calls) {
        return new CircuitBreakerPolicy(failureRateThreshold, slowCallRateThreshold, slowCallDuration, windowSize,
                minimumCalls, openDuration, calls, scope);
    }

    public CircuitBreakerPolicy scope(Scope value) {
        return new CircuitBreakerPolicy(failureRateThreshold, slowCallRateThreshold, slowCallDuration, windowSize,
                minimumCalls, openDuration, halfOpenCalls, value);
    }
}
