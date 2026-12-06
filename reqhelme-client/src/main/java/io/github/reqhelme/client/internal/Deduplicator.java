package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.Deadline;
import io.github.reqhelme.core.DeadlineScheduler;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.ExecutionPhase;
import io.github.reqhelme.core.exception.ReqHelmeException;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Shares one execution among identical concurrent GET requests (same identity-aware key).
 *
 * <p>The shared execution runs on its own thread with its own context, so a waiter that is
 * cancelled or times out leaves without affecting the others. Each waiter waits only as long as its
 * own deadline allows and gets its own copy of the buffered response, so converted results are
 * never shared. At most {@value #MAX_KEYS} keys are in flight; beyond that requests run on their own.
 */
final class Deduplicator {

    static final int MAX_KEYS = 1000;
    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(50);

    private record Shared(int status, HttpHeaders headers, byte[] body) {
    }

    private final Map<String, CompletableFuture<Shared>> inflight = new ConcurrentHashMap<>();

    ClientResponse execute(String key, ExecutionContext waiter, ResponseCaching.Network network) throws IOException {
        CompletableFuture<Shared> shared = inflight.get(key);
        if (shared == null) {
            if (inflight.size() >= MAX_KEYS) {
                return network.send(waiter);
            }
            CompletableFuture<Shared> created = new CompletableFuture<>();
            shared = inflight.putIfAbsent(key, created);
            if (shared == null) {
                shared = created;
                start(key, created, waiter, network);
            }
        }
        Shared result = await(shared, waiter);
        return BufferedClientResponse.of(HttpStatus.of(result.status()), result.headers(), result.body());
    }

    private void start(String key, CompletableFuture<Shared> future, ExecutionContext leader,
                       ResponseCaching.Network network) {
        Duration budget = Duration.ofNanos(Math.max(1L, leader.deadline().remainingNanos()));
        Thread.ofVirtual().name("reqhelme-dedup").start(() -> {
            ExecutionContext context = ExecutionContext.start(Deadline.after(budget, leader.clock()), null,
                    ExecutionPhase.AWAIT_RESPONSE);
            context.armWatchdog(DeadlineScheduler.shared());
            Throwable failure = null;
            try (ClientResponse response = network.send(context)) {
                byte[] body = response.body().readNBytes(BufferedClientResponse.MAX_BUFFERED_BYTES + 1);
                if (body.length > BufferedClientResponse.MAX_BUFFERED_BYTES) {
                    throw new ReqHelmeException("Response too large to share between deduplicated requests");
                }
                future.complete(new Shared(response.status().value(), response.headers(), body));
            } catch (Throwable t) {
                failure = t;
                future.completeExceptionally(t);
            } finally {
                inflight.remove(key, future);
                context.complete(failure);
            }
        });
    }

    private static Shared await(CompletableFuture<Shared> future, ExecutionContext waiter) throws IOException {
        while (true) {
            waiter.checkActive();
            long wait = Math.min(POLL_NANOS, waiter.deadline().remainingNanos());
            try {
                return future.get(Math.max(1L, wait), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                // keep waiting while this caller's deadline allows
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                waiter.cancellation().cancel(CancellationReason.INTERRUPTED);
                throw waiter.failureFor(e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException io) {
                    throw io;
                }
                if (cause instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IOException("Shared request failed", cause);
            }
        }
    }
}
