package io.github.reqhelme.client.remote;

import io.github.reqhelme.client.ConvertibleResponse;
import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.error.HttpStatusException;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.RetryAfter;
import io.github.reqhelme.client.http.UriSchemes;
import io.github.reqhelme.client.orchestration.RequestScope;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.core.exception.TimeoutKind;
import io.github.reqhelme.core.exception.TransportException;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Handle for a remote asynchronous operation: work the server accepted (typically with
 * {@code 202 Accepted}) and finishes later. The handle polls the status resource until the operation
 * succeeds, fails, or the operation budget runs out.
 *
 * <pre>{@code
 * RemoteOperationPolicy<Job> policy = RemoteOperationPolicy.builder(Job.class)
 *         .state(r -> r.body() == null ? RemoteState.PENDING : r.body().state())
 *         .operationTimeout(Duration.ofMinutes(2))
 *         .build();
 *
 * RemoteOperation<Job> op = RemoteOperation.submit(reports,
 *         reports.post().uri("/reports").body(request).idempotencyKey(requestId), policy);
 * Report report = op.awaitResult(Report.class);
 * }</pre>
 *
 * <p>Nothing polls until {@link #await()}, {@link #awaitAsync()} or {@link #pollNow()} is called, so
 * a submitted operation can also be treated as fire-and-forget: the acknowledgement means accepted,
 * not done. {@link #resume} rebuilds a handle from a stored status URI, for example after a restart.
 *
 * <p>Polls never overlap, each is bounded by {@code pollTimeout} and by what is left of the
 * operation, waits between polls hold no thread, and no poll starts once the operation deadline
 * could not be met. Status and result URIs must stay on the submission's origin unless the policy
 * allows other hosts. {@link #cancelLocally()} only stops polling; cancelling the remote work, if the
 * API supports it, is a separate request.
 *
 * <p>Thread-safe.
 *
 * @param <S> status body type
 */
public final class RemoteOperation<S> {

    private static final AtomicLong IDS = new AtomicLong();
    private static final String ID_PREFIX = "remote-";
    private static final ThreadFactory THREADS = Thread.ofVirtual().name("reqhelme-remote-", 0).factory();
    private static final Executor POLLERS = command -> THREADS.newThread(command).start();

    private final String id = ID_PREFIX + Long.toString(IDS.incrementAndGet(), 36);
    private final ReqHelmeClient client;
    private final RemoteOperationPolicy<S> policy;
    private final URI origin;
    private final URI statusUri;
    private final RemoteResponse<S> acknowledgement;
    private final Deadline deadline;
    private final RequestScope submitterScope;
    private final ReentrantLock pollLock = new ReentrantLock();
    private final AtomicBoolean started = new AtomicBoolean();
    private final Completion completion = new Completion();

    private volatile RemoteState state;
    private volatile RemoteResponse<S> latest;
    private volatile RequestScope pollScope;
    private volatile Registration nextPoll = Registration.NOOP;
    private volatile Registration deadlineTimer = Registration.NOOP;
    private volatile int polls;
    private volatile int consecutiveFailures;
    private volatile long nextIntervalNanos;

    private RemoteOperation(ReqHelmeClient client, RemoteOperationPolicy<S> policy, URI origin, URI statusUri,
                            RemoteResponse<S> acknowledgement, RemoteState initialState) {
        this.client = client;
        this.policy = policy;
        this.origin = origin;
        this.statusUri = statusUri;
        this.acknowledgement = acknowledgement;
        this.state = initialState;
        this.latest = acknowledgement;
        this.submitterScope = RequestScope.current().orElse(null);
        Deadline own = Deadline.after(policy.operationTimeout());
        this.deadline = submitterScope == null ? own : own.earliest(submitterScope.deadlineOn(own.clock()));
        this.nextIntervalNanos = policy.interval().toNanos();
        if (initialState != RemoteState.PENDING) {
            settle(acknowledgement, initialState);
        }
    }

    /**
     * Sends the submission request and returns a handle. A {@code 4xx}/{@code 5xx} submission throws
     * like {@code retrieve()} would; an immediately finished operation returns a completed handle.
     *
     * @throws RemoteOperationException if the operation is pending but no acceptable status URI was given
     */
    public static <S> RemoteOperation<S> submit(ReqHelmeClient client, ReqHelmeClient.RequestHeadersSpec<?> submission,
                                                RemoteOperationPolicy<S> policy) {
        Objects.requireNonNull(submission, "submission");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(client, "client");
        RemoteResponse<S> ack = submission.exchange((request, response) -> read(request, response, policy.statusType()));
        RemoteState initial = policy.classify(ack);
        URI status = null;
        if (initial == RemoteState.PENDING) {
            status = resolve(ack.uri(), policy.statusLocation(ack), policy, ack.uri(), ack);
        }
        return new RemoteOperation<>(client, policy, ack.uri(), status, ack, initial);
    }

    /** Re-attaches to an operation whose status URI was stored earlier. Nothing is sent until polling starts. */
    public static <S> RemoteOperation<S> resume(ReqHelmeClient client, URI statusUri, RemoteOperationPolicy<S> policy) {
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(statusUri, "statusUri");
        Objects.requireNonNull(policy, "policy");
        if (!statusUri.isAbsolute() || !UriSchemes.isHttp(statusUri.getScheme())) {
            throw new IllegalArgumentException("statusUri must be an absolute http(s) URI");
        }
        return new RemoteOperation<>(client, policy, statusUri, statusUri, null, RemoteState.PENDING);
    }

    public String id() {
        return id;
    }

    /** Where the status is polled; {@code null} if the operation finished on submission. */
    public URI statusUri() {
        return statusUri;
    }

    /** The submission response, or {@code null} for a resumed operation. */
    public RemoteResponse<S> acknowledgement() {
        return acknowledgement;
    }

    /** The latest known state. */
    public RemoteState state() {
        return state;
    }

    /** The latest response (acknowledgement or poll). */
    public Optional<RemoteResponse<S>> latest() {
        return Optional.ofNullable(latest);
    }

    public boolean isDone() {
        return completion.isDone();
    }

    /** Time left of the operation budget. */
    public Duration remaining() {
        return deadline.remaining();
    }

    /**
     * Polls once now, unless the operation already finished. Does not start background polling.
     *
     * @return the state after the poll
     */
    public RemoteState pollNow() {
        if (completion.isDone()) {
            return state;
        }
        RemoteResponse<S> response = pollOnce();
        RemoteState next = policy.classify(response);
        if (next != RemoteState.PENDING) {
            settle(response, next);
        }
        return next;
    }

    /** Polls in the background until done; the future fails with the same exceptions {@link #await()} throws. */
    public CompletableFuture<RemoteResponse<S>> awaitAsync() {
        if (started.compareAndSet(false, true) && !completion.isDone()) {
            deadlineTimer = DeadlineScheduler.shared().schedule(
                    () -> POLLERS.execute(() -> fail(timeout(null))), Math.max(0L, deadline.remainingNanos()));
            scheduleNext(0L);
        }
        Waiter waiter = new Waiter();
        completion.whenComplete((value, failure) -> {
            if (failure == null) {
                waiter.complete(value);
            } else {
                waiter.completeExceptionally(failure);
            }
        });
        return waiter;
    }

    /**
     * Waits for the final status response.
     *
     * @throws RemoteOperationException  if the server reported failure, the poll limit was reached or
     *                                   the status could not be read
     * @throws ReqHelmeTimeoutException  if the operation budget ran out ({@link RemoteOutcome#PENDING})
     * @throws ReqHelmeCancelledException if polling was cancelled locally or the thread was interrupted
     */
    public RemoteResponse<S> await() {
        CompletableFuture<RemoteResponse<S>> future = awaitAsync();
        try {
            return future.get();
        } catch (InterruptedException e) {
            cancelLocally();
            Thread.currentThread().interrupt();
            throw new ReqHelmeCancelledException(CancellationReason.INTERRUPTED, id, ExecutionPhase.AWAIT_RESPONSE,
                    RemoteOutcome.UNKNOWN, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            throw new RemoteOperationException("Remote operation failed", e.getCause(), id, RemoteOutcome.UNKNOWN,
                    latest);
        } catch (CancellationException e) {
            throw new ReqHelmeCancelledException(CancellationReason.CALLER, id, ExecutionPhase.AWAIT_RESPONSE,
                    RemoteOutcome.UNKNOWN, null);
        }
    }

    /** Waits for success, then fetches the result from the final response's result location. */
    public <R> R awaitResult(Class<R> resultType) {
        return awaitResult(TypeRef.of(Objects.requireNonNull(resultType, "resultType")));
    }

    public <R> R awaitResult(TypeRef<R> resultType) {
        RemoteResponse<S> done = await();
        String location = policy.resultLocation(done);
        if (location == null) {
            throw new IllegalStateException("Remote operation " + id + " succeeded without a result location");
        }
        URI resultUri = resolve(done.uri(), location, policy, origin, done);
        return client.get().uri(resultUri).retrieve().body(resultType);
    }

    /** Stops polling and fails waiters with a caller cancellation. The remote work continues. */
    public boolean cancelLocally() {
        return completion.cancel(false);
    }

    private void scheduleNext(long delayNanos) {
        nextPoll = DeadlineScheduler.shared().schedule(() -> POLLERS.execute(this::pollStep), delayNanos);
    }

    private void pollStep() {
        if (completion.isDone()) {
            return;
        }
        if (polls >= policy.maxPolls()) {
            fail(new RemoteOperationException("Remote operation " + id + " still pending after " + polls + " polls",
                    null, id, RemoteOutcome.PENDING, latest));
            return;
        }
        RemoteResponse<S> response;
        try {
            response = submitterScope == null ? pollOnce() : submitterScope.within(this::pollOnce);
        } catch (RuntimeException e) {
            onPollFailure(e);
            return;
        }
        consecutiveFailures = 0;
        RemoteState next;
        try {
            next = policy.classify(response);
        } catch (RuntimeException e) {
            fail(new RemoteOperationException("State classifier failed", e, id, RemoteOutcome.UNKNOWN, response));
            return;
        }
        if (next != RemoteState.PENDING) {
            settle(response, next);
            return;
        }
        continueAfter(response.headers());
    }

    private void onPollFailure(RuntimeException e) {
        if (completion.isDone()) {
            return;
        }
        if (deadline.isExpired()) {
            fail(timeout(e));
            return;
        }
        if (isTransient(e) && consecutiveFailures++ < policy.maxConsecutivePollFailures()) {
            HttpHeaders headers = e instanceof HttpStatusException status ? status.getResponseHeaders() : null;
            continueAfter(headers);
            return;
        }
        fail(new RemoteOperationException("Could not read the status of remote operation " + id, e, id,
                RemoteOutcome.UNKNOWN, latest));
    }

    private void continueAfter(HttpHeaders headers) {
        long delay = nextDelayNanos(headers);
        if (delay >= deadline.remainingNanos()) {
            fail(timeout(null));
            return;
        }
        scheduleNext(delay);
    }

    private long nextDelayNanos(HttpHeaders headers) {
        if (policy.honorRetryAfter() && headers != null) {
            Duration retryAfter = RetryAfter.from(headers);
            if (retryAfter != null) {
                return Math.min(retryAfter.toNanos(), policy.maxRetryAfter().toNanos());
            }
        }
        long base = nextIntervalNanos;
        nextIntervalNanos = Math.min((long) (base * policy.multiplier()), policy.maxInterval().toNanos());
        double spread = policy.jitter() == 0.0 ? 0.0
                : ThreadLocalRandom.current().nextDouble(-policy.jitter(), policy.jitter());
        return Math.max(0L, (long) (base * (1.0 + spread)));
    }

    /** One status request; serialized so polls of the same operation never overlap. */
    private RemoteResponse<S> pollOnce() {
        pollLock.lock();
        try {
            long budget = Math.min(policy.pollTimeout().toNanos(), deadline.remainingNanos());
            if (budget <= 0L) {
                throw timeout(null);
            }
            polls++;
            RemoteResponse<S> response = RequestScope.builder().timeout(Duration.ofNanos(budget)).call(() -> {
                pollScope = RequestScope.current().orElseThrow();
                try {
                    if (completion.isDone()) {
                        pollScope.cancel();
                    }
                    return client.get().uri(statusUri)
                            .exchange((request, raw) -> read(request, raw, policy.statusType()));
                } finally {
                    pollScope = null;
                }
            });
            latest = response;
            return response;
        } finally {
            pollLock.unlock();
        }
    }

    private void settle(RemoteResponse<S> response, RemoteState finalState) {
        state = finalState;
        latest = response;
        if (finalState == RemoteState.SUCCEEDED) {
            completion.finish(response, null);
        } else {
            completion.finish(null, new RemoteOperationException("Remote operation " + id + " failed with status "
                    + response.status().value(), null, id, RemoteOutcome.FAILED, response));
        }
    }

    private void fail(RuntimeException failure) {
        completion.finish(null, failure);
    }

    private ReqHelmeTimeoutException timeout(Throwable cause) {
        return new ReqHelmeTimeoutException(TimeoutKind.TOTAL, policy.operationTimeout(),
                policy.operationTimeout().minus(deadline.remaining()), id, ExecutionPhase.AWAIT_RESPONSE,
                RemoteOutcome.PENDING, cause);
    }

    private void release() {
        nextPoll.unregister();
        deadlineTimer.unregister();
        RequestScope inFlight = pollScope;
        if (inFlight != null) {
            inFlight.cancel();
        }
    }

    private static boolean isTransient(RuntimeException e) {
        if (e instanceof HttpStatusException status) {
            HttpStatus code = status.getStatus();
            return code.equals(HttpStatus.TOO_MANY_REQUESTS) || code.is5xxServerError();
        }
        return e instanceof TransportException || e instanceof ReqHelmeTimeoutException;
    }

    private static <S> RemoteResponse<S> read(ClientRequest request, ConvertibleResponse response, TypeRef<S> type)
            throws IOException {
        HttpStatus status = response.status();
        if (status.isError()) {
            throw response.createException();
        }
        HttpHeaders headers = response.headers().copy().readOnly();
        S body = null;
        if (status.is2xxSuccessful() && !status.equals(HttpStatus.NO_CONTENT) && headers.getContentLength() != 0) {
            body = response.bodyTo(type);
        }
        return new RemoteResponse<>(request.uri(), status, headers, body);
    }

    private static URI resolve(URI base, String location, RemoteOperationPolicy<?> policy, URI origin,
                               RemoteResponse<?> response) {
        if (location == null || location.isBlank()) {
            throw new RemoteOperationException("Remote operation response has no status location", null, null,
                    RemoteOutcome.ACCEPTED, response);
        }
        URI target;
        try {
            target = base.resolve(location.trim());
        } catch (IllegalArgumentException e) {
            throw new RemoteOperationException("Invalid status location", e, null, RemoteOutcome.ACCEPTED, response);
        }
        if (!UriSchemes.isHttp(target.getScheme()) || !policy.allows(origin, target)) {
            throw new RemoteOperationException("Location " + ClientRequest.redactedUri(target)
                    + " is not on an allowed host", null, null, RemoteOutcome.ACCEPTED, response);
        }
        return target;
    }

    /** What callers get from {@link #awaitAsync()}: cancelling it stops polling. */
    private final class Waiter extends CompletableFuture<RemoteResponse<S>> {

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled = super.cancel(mayInterruptIfRunning);
            if (cancelled) {
                cancelLocally();
            }
            return cancelled;
        }

        @Override
        public Executor defaultExecutor() {
            return POLLERS;
        }
    }

    /** Completion that releases timers and the in-flight poll however it ends, including cancellation. */
    private final class Completion extends CompletableFuture<RemoteResponse<S>> {

        void finish(RemoteResponse<S> value, RuntimeException failure) {
            boolean won = failure == null ? complete(value) : completeExceptionally(failure);
            if (won) {
                release();
            }
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            boolean cancelled = super.cancel(mayInterruptIfRunning);
            if (cancelled) {
                release();
            }
            return cancelled;
        }

        @Override
        public Executor defaultExecutor() {
            return POLLERS;
        }

        @Override
        public <U> CompletableFuture<U> newIncompleteFuture() {
            return new CompletableFuture<>();
        }
    }
}
