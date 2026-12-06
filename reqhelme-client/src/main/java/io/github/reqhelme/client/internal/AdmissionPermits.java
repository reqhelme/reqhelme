package io.github.reqhelme.client.internal;

import io.github.reqhelme.core.ConcurrencyLimiter;
import io.github.reqhelme.core.ExecutionContext;

/**
 * Client/group permit plus optional global permit. Always acquired local-then-global and released
 * in reverse, so the fixed order rules out lock-order deadlocks between limiters.
 */
final class AdmissionPermits implements AutoCloseable {

    private final ConcurrencyLimiter.Permit local;
    private final ConcurrencyLimiter.Permit global;

    private AdmissionPermits(ConcurrencyLimiter.Permit local, ConcurrencyLimiter.Permit global) {
        this.local = local;
        this.global = global;
    }

    static AdmissionPermits acquire(ConcurrencyLimiter local, ConcurrencyLimiter global, ExecutionContext context) {
        ConcurrencyLimiter.Permit localPermit = local.acquire(context);
        if (global == null) {
            return new AdmissionPermits(localPermit, null);
        }
        try {
            return new AdmissionPermits(localPermit, global.acquire(context));
        } catch (RuntimeException e) {
            localPermit.close();
            throw e;
        }
    }

    @Override
    public void close() {
        if (global != null) {
            global.close();
        }
        local.close();
    }
}
