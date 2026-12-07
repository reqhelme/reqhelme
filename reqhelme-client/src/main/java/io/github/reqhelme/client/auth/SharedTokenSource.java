package io.github.reqhelme.client.auth;

import io.github.reqhelme.core.Deadline;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/** Reads tokens from a {@link SharedTokenStore} before asking the wrapped source. */
final class SharedTokenSource implements TokenSource {

    private final TokenSource delegate;
    private final SharedTokenStore store;
    private final String key;
    private final Duration minRemaining;
    private final Clock clock;

    SharedTokenSource(TokenSource delegate, SharedTokenStore store, String key, Duration minRemaining, Clock clock) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.store = Objects.requireNonNull(store, "store");
        this.key = Objects.requireNonNull(key, "key");
        this.minRemaining = Objects.requireNonNull(minRemaining, "minRemaining");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public AccessToken fetch(Deadline deadline) throws IOException {
        AccessToken shared = fromStore();
        return shared != null ? shared : store(delegate.fetch(deadline));
    }

    @Override
    public AccessToken refresh(AccessToken current, Deadline deadline) throws IOException {
        AccessToken shared = fromStore();
        if (shared != null && !shared.value().equals(current.value())) {
            return shared;
        }
        return store(delegate.refresh(current, deadline));
    }

    @Override
    public void invalidate(AccessToken rejected) {
        try {
            store.remove(key, rejected.value());
        } catch (RuntimeException ignored) {
            // the local cache is already invalidated; the store entry will expire on its own
        }
        delegate.invalidate(rejected);
    }

    private AccessToken fromStore() {
        Optional<SharedTokenStore.SharedToken> stored;
        try {
            stored = store.get(key);
        } catch (RuntimeException e) {
            return null;
        }
        if (stored.isEmpty()) {
            return null;
        }
        SharedTokenStore.SharedToken token = stored.get();
        if (token.expiresAt() == null) {
            return AccessToken.of(token.value(), null);
        }
        Duration remaining = Duration.between(clock.instant(), token.expiresAt());
        return remaining.compareTo(minRemaining) > 0 ? AccessToken.of(token.value(), remaining) : null;
    }

    private AccessToken store(AccessToken token) {
        Instant expiresAt = token.lifetime() == null ? null : clock.instant().plus(token.lifetime());
        try {
            store.put(key, new SharedTokenStore.SharedToken(token.value(), expiresAt));
        } catch (RuntimeException ignored) {
            // still usable locally; other instances fetch their own
        }
        return token;
    }

    @Override
    public String toString() {
        return "SharedTokenSource[" + delegate.getClass().getSimpleName() + "]";
    }
}
