package io.github.reqhelme.client.internal;

import io.github.reqhelme.core.ConcurrencyLimiter;

/** Process-wide admission shared by all clients unless they configure their own global limiter. */
final class GlobalLimits {

    static final ConcurrencyLimiter DEFAULT = new ConcurrencyLimiter("global", 500, 5000);

    private GlobalLimits() {
    }
}
