package io.github.reqhelme.benchmarks;

import io.github.reqhelme.client.ReqHelmeClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Measures what JMH does not: how late a request ends after its deadline, and how quickly a
 * cancelled request releases its caller, per transport. Also reports live threads after a
 * concurrent burst. Prints one row per transport.
 *
 * <p>Run: {@code java -cp reqhelme-benchmarks/target/benchmarks.jar io.github.reqhelme.benchmarks.TransportSpike}
 */
public final class TransportSpike {

    private static final Duration DEADLINE = Duration.ofMillis(200);
    private static final int SAMPLES = 200;
    private static final int BURST = 2_000;
    private static final long CANCEL_AFTER_MILLIS = 50;

    private TransportSpike() {
    }

    public static void main(String[] args) throws Exception {
        try (LocalServer server = new LocalServer()) {
            System.out.printf(Locale.ROOT, "%-8s %14s %14s %14s %14s %10s%n", "transport", "overshoot p50",
                    "overshoot p99", "cancel p50", "cancel p99", "threads");
            for (Transports transport : Transports.values()) {
                try (ReqHelmeClient client = transport.client(server.baseUrl(), DEADLINE)) {
                    List<Long> overshoot = deadlineOvershoot(client);
                    List<Long> cancel = cancellationLatency(client);
                    int threads = threadsAfterBurst(client);
                    System.out.printf(Locale.ROOT, "%-8s %11.2f ms %11.2f ms %11.2f ms %11.2f ms %10d%n", transport,
                            millis(percentile(overshoot, 50)), millis(percentile(overshoot, 99)),
                            millis(percentile(cancel, 50)), millis(percentile(cancel, 99)), threads);
                }
            }
        }
    }

    /** Time from the deadline until the caller sees the timeout. */
    private static List<Long> deadlineOvershoot(ReqHelmeClient client) {
        List<Long> samples = new ArrayList<>(SAMPLES);
        for (int i = 0; i < SAMPLES; i++) {
            long start = System.nanoTime();
            try {
                client.get().uri(LocalServer.SLOW).retrieve().body(String.class);
            } catch (RuntimeException expected) {
                // the timeout is the point
            }
            samples.add(Math.max(0L, System.nanoTime() - start - DEADLINE.toNanos()));
        }
        return samples;
    }

    /** Time from {@code cancel()} until the future is done. */
    private static List<Long> cancellationLatency(ReqHelmeClient client) throws InterruptedException {
        List<Long> samples = new ArrayList<>(SAMPLES);
        for (int i = 0; i < SAMPLES; i++) {
            CompletableFuture<String> future = client.get().uri(LocalServer.SLOW).timeout(Duration.ofSeconds(30))
                    .retrieve().bodyAsync(String.class);
            Thread.sleep(CANCEL_AFTER_MILLIS);
            long start = System.nanoTime();
            future.cancel(true);
            try {
                future.get(5, TimeUnit.SECONDS);
            } catch (Exception expected) {
                // cancelled
            }
            samples.add(System.nanoTime() - start);
        }
        return samples;
    }

    private static int threadsAfterBurst(ReqHelmeClient client) {
        List<CompletableFuture<String>> futures = new ArrayList<>(BURST);
        for (int i = 0; i < BURST; i++) {
            futures.add(client.get().uri(LocalServer.SMALL).timeout(Duration.ofSeconds(30)).retrieve()
                    .bodyAsync(String.class));
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).exceptionally(t -> null).join();
        return Thread.activeCount();
    }

    private static long percentile(List<Long> values, int percentile) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = Math.min(sorted.size() - 1, (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1);
        return sorted.get(Math.max(0, index));
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }
}
