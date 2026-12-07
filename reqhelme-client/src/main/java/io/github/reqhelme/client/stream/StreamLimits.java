package io.github.reqhelme.client.stream;

import java.time.Duration;
import java.util.Objects;

/**
 * Time and size limits of a response stream, on top of the request's total timeout (which bounds
 * the whole stream, so set {@code .timeout(...)} on the request to the longest acceptable stream).
 *
 * @param firstEvent    time from response headers to the first event or line
 * @param idle          longest quiet period between events or lines (SSE comments count as activity)
 * @param maxEventBytes largest single event or line; larger input fails the stream
 */
public record StreamLimits(Duration firstEvent, Duration idle, int maxEventBytes) {

    /** 30s to the first event, 60s idle, 1 MiB per event. */
    public static final StreamLimits DEFAULTS = new StreamLimits(Duration.ofSeconds(30), Duration.ofSeconds(60),
            1024 * 1024);

    public StreamLimits {
        positive(firstEvent, "firstEvent");
        positive(idle, "idle");
        if (maxEventBytes < 1) {
            throw new IllegalArgumentException("maxEventBytes must be >= 1");
        }
    }

    public StreamLimits withFirstEvent(Duration firstEvent) {
        return new StreamLimits(firstEvent, idle, maxEventBytes);
    }

    public StreamLimits withIdle(Duration idle) {
        return new StreamLimits(firstEvent, idle, maxEventBytes);
    }

    public StreamLimits withMaxEventBytes(int maxEventBytes) {
        return new StreamLimits(firstEvent, idle, maxEventBytes);
    }

    private static void positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
