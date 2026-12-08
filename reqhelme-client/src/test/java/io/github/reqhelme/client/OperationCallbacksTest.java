package io.github.reqhelme.client;

import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.remote.RemoteOperation;
import io.github.reqhelme.client.remote.RemoteOperationPolicy;
import io.github.reqhelme.client.webhook.OperationCallbacks;
import io.github.reqhelme.client.webhook.OperationStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class OperationCallbacksTest {

    private static final String TEXT = "text/plain";

    private LoopbackServer server;
    private ReqHelmeClient client;
    private final AtomicBoolean finished = new AtomicBoolean();
    private final AtomicInteger polls = new AtomicInteger();

    static final class MapStore implements OperationStore {
        final Map<String, PendingOperation> entries = new ConcurrentHashMap<>();

        @Override
        public void save(PendingOperation operation) {
            entries.put(operation.key(), operation);
        }

        @Override
        public void remove(String key) {
            entries.remove(key);
        }

        @Override
        public List<PendingOperation> pending() {
            return List.copyOf(entries.values());
        }
    }

    @BeforeEach
    void setUp() throws IOException {
        server = new LoopbackServer();
        server.on("/jobs", exchange -> {
            exchange.getResponseHeaders().set(HttpHeaders.LOCATION, "/jobs/1/status");
            LoopbackServer.respond(exchange, 202, TEXT, "accepted");
        });
        server.respond("/sync", 200, TEXT, "done at once");
        server.on("/jobs/1/status", exchange -> {
            polls.incrementAndGet();
            boolean done = finished.get();
            LoopbackServer.respond(exchange, done ? 200 : 202, TEXT, done ? "done" : "running");
        });
        client = ReqHelmeClient.builder().baseUrl(server.baseUrl()).build();
    }

    @AfterEach
    void tearDown() {
        client.close();
        server.close();
    }

    private static RemoteOperationPolicy<String> slowPolling() {
        return RemoteOperationPolicy.builder(String.class).interval(Duration.ofSeconds(30))
                .maxInterval(Duration.ofSeconds(30)).operationTimeout(Duration.ofMinutes(5)).build();
    }

    private static void awaitDone(RemoteOperation<?> operation) throws InterruptedException {
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!operation.isDone() && System.nanoTime() < until) {
            Thread.sleep(10);
        }
    }

    @Test
    void callbackSettlesTheOperationFromItsStatusResource() throws Exception {
        MapStore store = new MapStore();
        OperationCallbacks callbacks = OperationCallbacks.create(store);
        RemoteOperation<String> operation = RemoteOperation.submit(client, client.post().uri("/jobs"), slowPolling());
        callbacks.register("job-1", operation);
        assertThat(store.entries).containsKey("job-1");

        assertThat(callbacks.signal("job-1")).isTrue();
        Thread.sleep(300);
        assertThat(operation.isDone()).isFalse();

        finished.set(true);
        callbacks.signal("job-1");
        awaitDone(operation);
        assertThat(operation.isDone()).isTrue();
        assertThat(polls).hasValue(2);
        Thread.sleep(100);
        assertThat(callbacks.pendingCount()).isZero();
        assertThat(store.entries).isEmpty();
        assertThat(callbacks.signal("job-1")).isFalse();
    }

    @Test
    void storedOperationsAreResumedAfterARestart() throws Exception {
        MapStore store = new MapStore();
        OperationCallbacks before = OperationCallbacks.create(store);
        before.register("job-1", RemoteOperation.submit(client, client.post().uri("/jobs"), slowPolling()));

        OperationCallbacks after = OperationCallbacks.create(store);
        assertThat(after.restore(client, slowPolling())).isEqualTo(1);
        finished.set(true);
        assertThat(after.signal("job-1")).isTrue();
        RemoteOperation<?> resumed = after.operation("job-1").orElseThrow();
        awaitDone(resumed);
        assertThat(resumed.isDone()).isTrue();
    }

    @Test
    void operationsThatFinishedAtSubmissionAreNotRegistered() {
        MapStore store = new MapStore();
        OperationCallbacks callbacks = OperationCallbacks.create(store);
        RemoteOperation<String> done = RemoteOperation.submit(client, client.post().uri("/sync"), slowPolling());
        callbacks.register("sync-1", done);
        assertThat(done.isDone()).isTrue();
        assertThat(callbacks.pendingCount()).isZero();
        assertThat(store.entries).isEmpty();
        assertThat(callbacks.signal("sync-1")).isFalse();
    }
}
