package io.github.reqhelme.client.orchestration;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.core.Cancellation;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.MonotonicClock;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A lexical scope shared by every request started inside it, on any ReqHelme client: one total
 * deadline, one cancellation signal, extra headers and request attributes.
 *
 * <pre>{@code
 * Invoice invoice = RequestScope.builder()
 *         .timeout(Duration.ofSeconds(3))
 *         .header("X-Tenant", tenant)
 *         .call(() -> {
 *             Customer customer = customers.get().uri("/customers/{id}", id).retrieve().body(Customer.class);
 *             return billing.get().uri("/invoices/{no}", customer.invoiceNo()).retrieve().body(Invoice.class);
 *         });
 * }</pre>
 *
 * <p>Requests inside a scope get the earlier of their own deadline and the scope's, and are
 * cancelled when the scope is. Scopes nest: a child can only shorten its parent's deadline and is
 * cancelled with it. Async requests capture the scope at submission, so work handed to other
 * threads keeps the scope's limits.
 *
 * <p>The scope is bound to the thread running the body and is visible to {@link Parallel},
 * {@link Sequence} and {@link OrderedExecutor} tasks started from it, not to threads the body
 * starts on its own. Plain Java code inside the body is not interrupted at the
 * deadline; call {@link #checkActive()} between non-HTTP steps if they can take long.
 *
 * <p>Instances are thread-safe. Scope headers may not carry credentials ({@code Authorization},
 * {@code Proxy-Authorization}, {@code Cookie}) because they go to every host the body calls; use
 * the client's {@code auth(...)} instead.
 */
public final class RequestScope {

    private static final ThreadLocal<RequestScope> CURRENT = new ThreadLocal<>();
    private static final AtomicLong IDS = new AtomicLong();
    private static final String ID_PREFIX = "scope-";

    private final String id;
    private final RequestScope parent;
    private final Deadline deadline;
    private final Cancellation cancellation = new Cancellation();
    private final HttpHeaders headers;
    private final Map<String, Object> attributes;
    private final long startNanos;
    private Registration parentLink = Registration.NOOP;
    private Registration watchdog = Registration.NOOP;

    private RequestScope(RequestScope parent, Deadline deadline, HttpHeaders headers, Map<String, Object> attributes) {
        this.id = ID_PREFIX + Long.toString(IDS.incrementAndGet(), 36);
        this.parent = parent;
        this.deadline = deadline;
        this.headers = headers.readOnly();
        this.attributes = Collections.unmodifiableMap(attributes);
        this.startNanos = deadline.clock().nanoTime();
    }

    /** The scope bound to the current thread, if any. */
    public static Optional<RequestScope> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Shorthand for {@code builder().timeout(timeout).call(body)}. */
    public static <T, X extends Throwable> T call(Duration timeout, ScopeBody<? extends T, X> body) throws X {
        return builder().timeout(timeout).call(body);
    }

    /** Shorthand for {@code builder().timeout(timeout).run(body)}. */
    public static void run(Duration timeout, Runnable body) {
        builder().timeout(timeout).run(body);
    }

    public String id() {
        return id;
    }

    /** The enclosing scope, if this one is nested. */
    public Optional<RequestScope> parent() {
        return Optional.ofNullable(parent);
    }

    public Deadline deadline() {
        return deadline;
    }

    public Duration remaining() {
        return deadline.remaining();
    }

    /** Headers added to every request in the scope (read-only). Request headers take precedence. */
    public HttpHeaders headers() {
        return headers;
    }

    /** Attributes added to every request in the scope (read-only). Request attributes take precedence. */
    public Map<String, Object> attributes() {
        return attributes;
    }

    /** Signal observed by requests in the scope; register callbacks with {@code onCancel}. */
    public Cancellation cancellation() {
        return cancellation;
    }

    public boolean isCancelled() {
        expireIfDue();
        return cancellation.isCancelled();
    }

    /** Cancels running and future requests of this scope and its children. */
    public boolean cancel() {
        return cancellation.cancel(CancellationReason.CALLER);
    }

    boolean cancel(CancellationReason reason) {
        return cancellation.cancel(reason);
    }

    public Duration elapsed() {
        return Duration.ofNanos(deadline.clock().nanoTime() - startNanos);
    }

    /** Throws the scope's timeout or cancellation exception if the scope is no longer active. */
    public void checkActive() {
        expireIfDue();
        if (cancellation.isCancelled()) {
            throw failure();
        }
    }

    /** The exception describing why this scope stopped; only meaningful once it is cancelled. */
    public ReqHelmeException failure() {
        CancellationReason reason = cancellation.reason();
        if (reason == CancellationReason.DEADLINE || (reason == null && deadline.isExpired())) {
            return new ReqHelmeTimeoutException(TimeoutKind.TOTAL, deadline.budget(), elapsed(), id,
                    ExecutionPhase.PREPARE, RemoteOutcome.NOT_SENT, null);
        }
        return new ReqHelmeCancelledException(reason == null ? CancellationReason.CALLER : reason, id,
                ExecutionPhase.PREPARE, RemoteOutcome.NOT_SENT, null);
    }

    /** This scope's deadline expressed on {@code clock}, so clients with their own clock can compare it. */
    public Deadline deadlineOn(MonotonicClock clock) {
        if (!deadline.isBounded() || deadline.clock() == clock) {
            return deadline;
        }
        return Deadline.after(deadline.remaining(), clock);
    }

    private void expireIfDue() {
        if (deadline.isExpired()) {
            cancellation.cancel(CancellationReason.DEADLINE);
        }
    }

    /** Opens a child of the current scope (or a root scope) with the given limits. */
    static RequestScope open(Duration timeout, HttpHeaders extraHeaders, Map<String, Object> extraAttributes) {
        RequestScope parent = CURRENT.get();
        Deadline own = timeout == null ? Deadline.none() : Deadline.after(timeout);
        Deadline deadline = parent == null ? own : own.earliest(parent.deadlineOn(own.clock()));
        HttpHeaders headers = parent == null ? new HttpHeaders() : parent.headers.copy();
        headers.setAll(extraHeaders);
        Map<String, Object> attributes = parent == null ? new HashMap<>() : new HashMap<>(parent.attributes);
        attributes.putAll(extraAttributes);
        RequestScope scope = new RequestScope(parent, deadline, headers, attributes);
        if (parent != null) {
            scope.parentLink = parent.cancellation.onCancel(() -> scope.cancellation.cancel(
                    parent.cancellation.reason() == CancellationReason.DEADLINE
                            ? CancellationReason.DEADLINE : CancellationReason.PARENT));
        }
        if (deadline.isBounded()) {
            scope.watchdog = DeadlineScheduler.shared().schedule(
                    () -> scope.cancellation.cancel(CancellationReason.DEADLINE), deadline.remainingNanos());
        }
        return scope;
    }

    /** Releases the parent link and watchdog. Idempotent. */
    void close() {
        parentLink.unregister();
        watchdog.unregister();
    }

    /**
     * Runs {@code body} with this scope as the current one, typically on another thread that should
     * keep the scope's deadline and cancellation (capture the scope with {@link #current()} first).
     */
    public <T, X extends Throwable> T within(ScopeBody<? extends T, X> body) throws X {
        RequestScope previous = CURRENT.get();
        CURRENT.set(this);
        try {
            return body.call();
        } finally {
            restore(previous);
        }
    }

    /** Runnable variant of {@link #within(ScopeBody)}. */
    public void within(Runnable body) {
        RequestScope previous = CURRENT.get();
        CURRENT.set(this);
        try {
            body.run();
        } finally {
            restore(previous);
        }
    }

    private static void restore(RequestScope previous) {
        if (previous == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(previous);
        }
    }

    @Override
    public String toString() {
        return "RequestScope[" + id + ", " + deadline + (cancellation.isCancelled() ? ", " + cancellation.reason() : "")
                + "]";
    }

    /** Scope settings. Not thread-safe; use once per {@code call}/{@code run}, or reuse sequentially. */
    public static final class Builder {

        private Duration timeout;
        private final HttpHeaders headers = new HttpHeaders();
        private final Map<String, Object> attributes = new HashMap<>();

        private Builder() {
        }

        /** Total budget of the scope, never later than an enclosing scope's deadline. */
        public Builder timeout(Duration timeout) {
            Objects.requireNonNull(timeout, "timeout");
            if (timeout.isNegative() || timeout.isZero()) {
                throw new IllegalArgumentException("timeout must be positive");
            }
            this.timeout = timeout;
            return this;
        }

        public Builder header(String name, String value) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
            if (HttpHeaders.CREDENTIAL_HEADER_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("Credential header '" + name
                        + "' cannot be set on a scope; configure auth on the client instead");
            }
            headers.set(name, value);
            return this;
        }

        public Builder attribute(String name, Object value) {
            attributes.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, "value"));
            return this;
        }

        /** Runs {@code body} inside a new scope and returns its result. */
        public <T, X extends Throwable> T call(ScopeBody<? extends T, X> body) throws X {
            Objects.requireNonNull(body, "body");
            RequestScope scope = open(timeout, headers, attributes);
            try {
                scope.checkActive();
                return scope.within(body);
            } finally {
                scope.close();
            }
        }

        /** Runs {@code body} inside a new scope. */
        public void run(Runnable body) {
            Objects.requireNonNull(body, "body");
            RequestScope scope = open(timeout, headers, attributes);
            try {
                scope.checkActive();
                scope.within(body);
            } finally {
                scope.close();
            }
        }
    }
}
