package io.github.reqhelme.client.auth;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.MonotonicClock;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Caching {@link AuthProvider} around a {@link TokenSource}.
 *
 * <ul>
 *   <li>One acquisition at a time: concurrent callers share it, each waiting only as long as its
 *       own deadline allows. A caller giving up does not cancel the shared acquisition.</li>
 *   <li>Tokens are refreshed in the background before they expire while the current token stays in
 *       use. Tokens without a known lifetime are used until the server rejects them.</li>
 *   <li>A newer token is never overwritten by a late, older acquisition.</li>
 *   <li>After a failed acquisition, requests fail fast for {@code failureBackoff} instead of
 *       stampeding the token endpoint.</li>
 *   <li>A rejected token (by default a {@code 401}) is handled as configured by
 *       {@link TokenCacheOptions#onRejectedToken(RejectedTokenPolicy)}: by default only the
 *       rejected token version is dropped and the request is replayed once with a new token.</li>
 * </ul>
 * Thread-safe; share one instance per credential identity.
 */
public final class TokenCache implements AuthProvider {

    static final String VERSION_ATTRIBUTE = "reqhelme.auth.tokenVersion";

    private record TokenVersion(TokenCache owner, long version) {
    }

    private record Entry(AccessToken token, long version, long refreshAt, long expiresAt) {
    }

    private final TokenSource source;
    private final TokenCacheOptions options;
    private final MonotonicClock clock;

    private Entry current;
    private CompletableFuture<Entry> inflight;
    private long nextVersion;
    private long failFastUntil;
    private Throwable lastFailure;

    TokenCache(TokenSource source, TokenCacheOptions options, MonotonicClock clock) {
        this.source = Objects.requireNonNull(source, "source");
        this.options = Objects.requireNonNull(options, "options");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public void apply(ClientRequest.Builder request, AuthContext context) {
        Entry entry = obtain(context);
        request.headers().set(options.headerName(), options.prefix() + entry.token().value());
        request.attributes().put(VERSION_ATTRIBUTE, new TokenVersion(this, entry.version()));
    }

    @Override
    public boolean isRejection(int status) {
        return options.rejectionStatuses().contains(status);
    }

    @Override
    public boolean onUnauthorized(ClientRequest rejected, AuthContext context) {
        if (!(rejected.attributes().get(VERSION_ATTRIBUTE) instanceof TokenVersion version) || version.owner() != this) {
            return false;
        }
        RejectedTokenPolicy policy = options.onRejectedToken();
        if (policy == RejectedTokenPolicy.FAIL) {
            return false;
        }
        Entry rejectedEntry = null;
        synchronized (this) {
            if (current != null && current.version() == version.version()) {
                rejectedEntry = current;
                current = null;
            }
        }
        if (rejectedEntry != null) {
            source.invalidate(rejectedEntry.token());
            if (policy == RejectedTokenPolicy.REFRESH) {
                synchronized (this) {
                    if (current == null) {
                        startAcquisition(rejectedEntry);
                    }
                }
            }
        }
        return policy == RejectedTokenPolicy.REFRESH_AND_RETRY;
    }

    /** Drops the cached token; the next request acquires a new one. */
    public synchronized void invalidate() {
        current = null;
    }

    private Entry obtain(AuthContext context) {
        CompletableFuture<Entry> pending;
        synchronized (this) {
            long now = clock.nanoTime();
            Entry entry = current;
            if (entry != null && now - entry.refreshAt() < 0) {
                return entry;
            }
            boolean failingFast = lastFailure != null && now - failFastUntil < 0;
            if (entry != null && now - entry.expiresAt() < 0) {
                if (!failingFast) {
                    startAcquisition(entry);
                }
                return entry;
            }
            if (failingFast) {
                throw new AuthenticationException("Token acquisition recently failed ("
                        + lastFailure.getClass().getSimpleName() + ")", lastFailure, context.requestId());
            }
            pending = startAcquisition(entry);
        }
        return await(pending, context);
    }

    private CompletableFuture<Entry> startAcquisition(Entry previous) {
        if (inflight != null) {
            return inflight;
        }
        long version = ++nextVersion;
        CompletableFuture<Entry> future = new CompletableFuture<>();
        inflight = future;
        Thread.ofVirtual().name("reqhelme-token-" + version).start(() -> acquire(previous, version, future));
        return future;
    }

    private void acquire(Entry previous, long version, CompletableFuture<Entry> future) {
        try {
            Deadline deadline = Deadline.after(options.fetchTimeout(), clock);
            AccessToken token = previous != null && previous.token().refreshToken() != null
                    ? source.refresh(previous.token(), deadline)
                    : source.fetch(deadline);
            Entry entry = entry(token, version, clock.nanoTime());
            synchronized (this) {
                if (current == null || current.version() < version) {
                    current = entry;
                }
                inflight = null;
                lastFailure = null;
            }
            future.complete(entry);
        } catch (Throwable failure) {
            synchronized (this) {
                inflight = null;
                lastFailure = failure;
                failFastUntil = clock.nanoTime() + options.failureBackoff().toNanos();
            }
            future.completeExceptionally(failure);
        }
    }

    private Entry entry(AccessToken token, long version, long receivedAt) {
        Duration lifetime = token.lifetime();
        if (lifetime == null) {
            long never = receivedAt + Deadline.MAX_BUDGET_NANOS;
            return new Entry(token, version, never, never);
        }
        long life = Deadline.saturatedNanos(lifetime);
        long skew = Math.min(options.clockSkew().toNanos(), life / 10);
        long before = Math.min(options.refreshBefore().toNanos(), life / 2);
        long jitter = before > 0 ? ThreadLocalRandom.current().nextLong(Math.max(1, before / 10)) : 0;
        long expiresAt = receivedAt + life - skew;
        long refreshAt = Math.min(expiresAt, receivedAt + life - before - jitter);
        return new Entry(token, version, refreshAt, expiresAt);
    }

    private static Entry await(CompletableFuture<Entry> pending, AuthContext context) {
        long remaining = context.deadline().remainingNanos();
        try {
            return remaining == Long.MAX_VALUE ? pending.get() : pending.get(remaining, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw new AuthenticationException("Timed out waiting for a token", e, context.requestId());
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            if (cause instanceof AuthenticationException auth) {
                throw auth;
            }
            throw new AuthenticationException("Token acquisition failed (" + cause.getClass().getSimpleName() + ")",
                    cause, context.requestId());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AuthenticationException("Interrupted while waiting for a token", e, context.requestId());
        }
    }

    @Override
    public String toString() {
        return "TokenCache[" + source.getClass().getSimpleName() + "]";
    }
}
