package io.github.reqhelme.client.routing;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.interceptor.ClientInterceptor;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Copies a sample of safe requests to a second target (for example a new version of a service) and
 * reports how its answers compare, without touching the primary call.
 *
 * <pre>{@code
 * ReqHelmeClient shadow = ReqHelmeClient.builder().timeout(Duration.ofSeconds(2)).build();
 * ShadowTraffic mirror = ShadowTraffic.builder(shadow, URI.create("https://orders-v2.internal"))
 *         .sampleRate(0.05)
 *         .onResult(r -> metrics.record(r.matches()))
 *         .build();
 * ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(mirror).build();
 * }</pre>
 *
 * <p>Rules that cannot be switched off:
 * <ul>
 *   <li>Only {@code GET}, {@code HEAD} and {@code OPTIONS} are mirrored, so side effects are never duplicated.</li>
 *   <li>Credential headers ({@code Authorization}, {@code Proxy-Authorization}, {@code Cookie}) are never
 *       copied; the shadow client authenticates on its own if it needs to.</li>
 *   <li>The copy is sent after the primary response arrives, on its own virtual thread and through the
 *       separate shadow client, so it shares no pool, limiter, cache or metrics with the primary.</li>
 *   <li>At most {@code maxConcurrent} copies are in flight; extra samples are dropped and counted.</li>
 *   <li>Failures of the copy are reported to the callback and otherwise ignored.</li>
 * </ul>
 *
 * <p>Thread-safe. The shadow client is not closed by this class.
 */
public final class ShadowTraffic implements ClientInterceptor {

    private static final Set<HttpMethod> SAFE_METHODS = Set.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS);
    private static final ThreadFactory THREADS = Thread.ofVirtual().name("reqhelme-shadow-", 0).factory();

    /** Comparison of one mirrored request. {@code shadowStatus} is {@code null} if the copy failed. */
    public record Result(HttpMethod method, String uriTemplate, HttpStatus primaryStatus, HttpStatus shadowStatus,
                         Duration shadowElapsed, Throwable shadowFailure) {

        /** Whether both sides answered with the same status. */
        public boolean matches() {
            return shadowStatus != null && shadowStatus.equals(primaryStatus);
        }
    }

    private final ReqHelmeClient shadow;
    private final Endpoint target;
    private final double sampleRate;
    private final Semaphore slots;
    private final Predicate<ClientRequest> filter;
    private final Consumer<Result> onResult;
    private final AtomicLong mirrored = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    private ShadowTraffic(Builder builder) {
        this.shadow = builder.shadow;
        this.target = new Endpoint(builder.target, 1, 0);
        this.sampleRate = builder.sampleRate;
        this.slots = new Semaphore(builder.maxConcurrent);
        this.filter = builder.filter;
        this.onResult = builder.onResult;
    }

    public static Builder builder(ReqHelmeClient shadowClient, URI target) {
        return new Builder(shadowClient, target);
    }

    @Override
    public ClientResponse intercept(ClientRequest request, Chain chain) throws IOException {
        ClientResponse response = chain.proceed(request);
        if (sampled(request)) {
            if (slots.tryAcquire()) {
                mirrored.incrementAndGet();
                HttpStatus primaryStatus = response.status();
                THREADS.newThread(() -> mirror(request, primaryStatus)).start();
            } else {
                dropped.incrementAndGet();
            }
        }
        return response;
    }

    /** Copies sent so far. */
    public long mirroredCount() {
        return mirrored.get();
    }

    /** Samples skipped because {@code maxConcurrent} copies were already in flight. */
    public long droppedCount() {
        return dropped.get();
    }

    private boolean sampled(ClientRequest request) {
        if (!SAFE_METHODS.contains(request.method()) || !filter.test(request)) {
            return false;
        }
        return sampleRate >= 1.0 || ThreadLocalRandom.current().nextDouble() < sampleRate;
    }

    private void mirror(ClientRequest request, HttpStatus primaryStatus) {
        long start = System.nanoTime();
        HttpStatus shadowStatus = null;
        Throwable failure = null;
        try {
            URI uri = LoadBalancer.rewrite(request.uri(), target);
            HttpHeaders headers = new HttpHeaders();
            request.headers().forEach((name, values) -> {
                if (!HttpHeaders.CREDENTIAL_HEADER_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                    headers.set(name, values);
                }
            });
            shadowStatus = shadow.method(request.method()).uri(uri).headers(h -> h.setAll(headers))
                    .exchange((shadowRequest, shadowResponse) -> shadowResponse.status());
        } catch (Throwable t) {
            failure = t;
        } finally {
            slots.release();
        }
        Object template = request.attributes().get(ClientRequest.URI_TEMPLATE_ATTRIBUTE);
        Result result = new Result(request.method(), template == null ? null : template.toString(), primaryStatus,
                shadowStatus, Duration.ofNanos(System.nanoTime() - start), failure);
        try {
            onResult.accept(result);
        } catch (RuntimeException ignored) {
            // a failing callback must not affect anything else
        }
    }

    public static final class Builder {

        private final ReqHelmeClient shadow;
        private final URI target;
        private double sampleRate = 0.01;
        private int maxConcurrent = 10;
        private Predicate<ClientRequest> filter = request -> true;
        private Consumer<Result> onResult = result -> { };

        private Builder(ReqHelmeClient shadow, URI target) {
            this.shadow = Objects.requireNonNull(shadow, "shadowClient");
            this.target = Objects.requireNonNull(target, "target");
        }

        /** Share of eligible requests to mirror, 0.0 to 1.0 (default 0.01). */
        public Builder sampleRate(double sampleRate) {
            if (!(sampleRate >= 0.0 && sampleRate <= 1.0)) {
                throw new IllegalArgumentException("sampleRate must be between 0.0 and 1.0");
            }
            this.sampleRate = sampleRate;
            return this;
        }

        /** Copies in flight at once (default 10). */
        public Builder maxConcurrent(int maxConcurrent) {
            if (maxConcurrent < 1) {
                throw new IllegalArgumentException("maxConcurrent must be >= 1");
            }
            this.maxConcurrent = maxConcurrent;
            return this;
        }

        /** Narrows which safe requests may be mirrored, e.g. by path. */
        public Builder filter(Predicate<ClientRequest> filter) {
            this.filter = Objects.requireNonNull(filter, "filter");
            return this;
        }

        /** Receives each comparison on the mirroring thread; keep it fast. */
        public Builder onResult(Consumer<Result> onResult) {
            this.onResult = Objects.requireNonNull(onResult, "onResult");
            return this;
        }

        public ShadowTraffic build() {
            return new ShadowTraffic(this);
        }
    }
}
