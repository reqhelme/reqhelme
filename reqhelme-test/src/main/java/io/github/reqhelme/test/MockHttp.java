package io.github.reqhelme.test;

import io.github.reqhelme.client.http.ClientRequest;
import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpMethod;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.http.RequestBody;
import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.client.transport.TransportCapabilities;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.Registration;
import io.github.reqhelme.core.RemoteOutcome;
import io.github.reqhelme.core.exception.ReqHelmeException;
import io.github.reqhelme.core.exception.ReqHelmeIOException;
import io.github.reqhelme.core.exception.TransportException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * In-memory {@link HttpTransport} for tests and local development. Requests go through the real
 * ReqHelme pipeline (converters, retries, auth, caching), only the network is replaced.
 *
 * <pre>{@code
 * MockHttp mock = MockHttp.create();
 * mock.on(HttpMethod.GET, "/customers/{id}").respond(MockResponse.json(200, "{\"id\":7}"));
 * mock.on(HttpMethod.POST, "/payments").respond(MockResponse.status(503), MockResponse.json(201, "{}"));
 *
 * ReqHelmeClient client = ReqHelmeClient.builder().baseUrl("http://payments.test").transport(mock).build();
 * ...
 * mock.verify(HttpMethod.POST, "/payments").times(2);
 * }</pre>
 *
 * <p>Requests that match no stub fail with {@link MockMismatchException}; nothing ever reaches a real
 * network. Later stubs take precedence over earlier ones. Delays and faults honor the request
 * deadline and cancellation. Thread-safe.
 */
public final class MockHttp implements HttpTransport {

    private static final TransportCapabilities CAPABILITIES =
            new TransportCapabilities("mock", true, false, false, true, false);

    private final List<Stub> stubs = new CopyOnWriteArrayList<>();
    private final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();
    private final List<RecordedRequest> unmatched = new CopyOnWriteArrayList<>();
    private final AtomicLong sequence = new AtomicLong();

    private MockHttp() {
    }

    public static MockHttp create() {
        return new MockHttp();
    }

    /** Starts a stub for a method and a path template such as {@code /customers/{id}} ({@code *} matches one segment). */
    public StubBuilder on(HttpMethod method, String pathTemplate) {
        return new StubBuilder(Objects.requireNonNull(method, "method"), PathTemplate.parse(pathTemplate));
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(requests);
    }

    /** Requests that matched no stub (they failed instead of reaching any network). */
    public List<RecordedRequest> unmatchedRequests() {
        return List.copyOf(unmatched);
    }

    /** Serves these stubs on a loopback port for tests that need a real socket. */
    public MockServer startServer() {
        return MockServer.start(this);
    }

    public Verification verify(HttpMethod method, String pathTemplate) {
        PathTemplate template = PathTemplate.parse(pathTemplate);
        List<RecordedRequest> matching = requests.stream()
                .filter(r -> r.method().equals(method) && template.matches(r.uri().getRawPath()))
                .toList();
        return new Verification(method + " " + pathTemplate, matching);
    }

    /**
     * Checks that requests happened in a given order (other requests may come in between):
     * {@code mock.inOrder().verify(POST, "/orders").verify(GET, "/orders/{id}")}.
     */
    public InOrder inOrder() {
        return new InOrder(requests());
    }

    /** Removes all stubs and recorded requests. */
    public void reset() {
        stubs.clear();
        requests.clear();
        unmatched.clear();
        sequence.set(0);
    }

    @Override
    public boolean ignoresTransportOptions() {
        return true;
    }

    @Override
    public TransportCapabilities capabilities() {
        return CAPABILITIES;
    }

    @Override
    public void close() {
    }

    @Override
    public ClientResponse execute(ClientRequest request, ExecutionContext context) throws IOException {
        context.checkActive();
        RecordedRequest recorded = new RecordedRequest(request.method(), request.uri(), request.headers(),
                body(request.body()), context.attempts(), Instant.now(), 0);
        MockResponse response = resolve(recorded);
        if (response == null) {
            throw new MockMismatchException(mismatchMessage(recorded), context.requestId());
        }
        waitFor(response.delay(), context);
        if (response.fault() != null) {
            fail(response.fault(), context);
        }
        context.responseStatus(response.status());
        InputStream body = response.trickleInterval() == null
                ? new ByteArrayInputStream(response.body())
                : new TrickleStream(response.body(), response.trickleInterval(), context);
        return new MockClientResponse(HttpStatus.of(response.status()), response.headers(), body);
    }

    /** Records the request and returns the matching stub's next response, or {@code null} if none matches. */
    MockResponse resolve(RecordedRequest received) {
        RecordedRequest recorded = received.withSequence(sequence.incrementAndGet());
        requests.add(recorded);
        Stub stub = find(recorded);
        if (stub == null) {
            unmatched.add(recorded);
            return null;
        }
        return stub.next(recorded);
    }

    String mismatchMessage(RecordedRequest recorded) {
        return "No stub for " + recorded.method() + " " + recorded.uri().getRawPath() + "; registered: "
                + describeStubs();
    }

    private Stub find(RecordedRequest request) {
        for (int i = stubs.size() - 1; i >= 0; i--) {
            Stub stub = stubs.get(i);
            if (stub.matches(request)) {
                return stub;
            }
        }
        return null;
    }

    private String describeStubs() {
        List<String> descriptions = new ArrayList<>();
        for (Stub stub : stubs) {
            descriptions.add(stub.method + " " + stub.path);
        }
        return descriptions.toString();
    }

    private static byte[] body(RequestBody body) {
        return body instanceof RequestBody.Bytes bytes ? bytes.bytes().clone() : new byte[0];
    }

    private static void fail(MockFault fault, ExecutionContext context) throws IOException {
        switch (fault) {
            case CONNECTION_REFUSED -> throw new TransportException(TransportException.Kind.CONNECT,
                    "simulated connection refused", null, context.requestId(), context.phase(), RemoteOutcome.NOT_SENT);
            case CONNECTION_RESET -> throw new TransportException(TransportException.Kind.IO,
                    "simulated connection reset", null, context.requestId(), context.phase(), RemoteOutcome.UNKNOWN);
            case NO_RESPONSE -> {
                waitFor(Duration.ofNanos(Long.MAX_VALUE), context);
                throw new IllegalStateException("unreachable");
            }
        }
    }

    /** Waits up to {@code duration}, ending early with the right failure on deadline or cancellation. */
    static void waitFor(Duration duration, ExecutionContext context) throws IOException {
        if (duration.isZero()) {
            return;
        }
        CountDownLatch wake = new CountDownLatch(1);
        Registration registration = context.cancellation().onCancel(wake::countDown);
        try {
            long wanted = duration.toNanos();
            long allowed = context.responseDeadline().remainingNanos();
            wake.await(Math.min(wanted, allowed), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            context.cancellation().cancel(CancellationReason.INTERRUPTED);
        } finally {
            registration.unregister();
        }
        if (context.isAttemptExpired()) {
            throw context.attemptTimeout(null);
        }
        context.checkActive();
    }

    /** Fluent stub definition. */
    public final class StubBuilder {
        private final HttpMethod method;
        private final PathTemplate path;
        private String host;
        private final List<Predicate<RecordedRequest>> conditions = new ArrayList<>();

        private StubBuilder(HttpMethod method, PathTemplate path) {
            this.method = method;
            this.path = path;
        }

        public StubBuilder host(String value) {
            this.host = Objects.requireNonNull(value, "host");
            return this;
        }

        public StubBuilder query(String name, String value) {
            conditions.add(r -> QueryString.values(r.uri(), name).contains(value));
            return this;
        }

        public StubBuilder header(String name, String value) {
            conditions.add(r -> r.headers().get(name).contains(value));
            return this;
        }

        public StubBuilder body(Predicate<String> condition) {
            conditions.add(r -> condition.test(r.bodyAsString()));
            return this;
        }

        /** Responds with the given responses in order, repeating the last one. */
        public void respond(MockResponse first, MockResponse... then) {
            List<MockResponse> sequence = new ArrayList<>();
            sequence.add(Objects.requireNonNull(first, "response"));
            sequence.addAll(List.of(then));
            stubs.add(new Stub(method, path, host, List.copyOf(conditions), new Sequence(sequence)));
        }

        /** Computes the response from the request. */
        public void respond(Function<RecordedRequest, MockResponse> responder) {
            Objects.requireNonNull(responder, "responder");
            stubs.add(new Stub(method, path, host, List.copyOf(conditions), responder));
        }
    }

    private static final class Stub {
        final HttpMethod method;
        final PathTemplate path;
        final String host;
        final List<Predicate<RecordedRequest>> conditions;
        final Function<RecordedRequest, MockResponse> responder;

        Stub(HttpMethod method, PathTemplate path, String host, List<Predicate<RecordedRequest>> conditions,
             Function<RecordedRequest, MockResponse> responder) {
            this.method = method;
            this.path = path;
            this.host = host;
            this.conditions = conditions;
            this.responder = responder;
        }

        boolean matches(RecordedRequest request) {
            if (!method.equals(request.method()) || !path.matches(request.uri().getRawPath())) {
                return false;
            }
            if (host != null && !host.equalsIgnoreCase(request.uri().getHost())) {
                return false;
            }
            for (Predicate<RecordedRequest> condition : conditions) {
                if (!condition.test(request)) {
                    return false;
                }
            }
            return true;
        }

        MockResponse next(RecordedRequest request) {
            return Objects.requireNonNull(responder.apply(request), "responder returned null");
        }
    }

    private static final class Sequence implements Function<RecordedRequest, MockResponse> {
        private final List<MockResponse> responses;
        private int next;

        Sequence(List<MockResponse> responses) {
            this.responses = responses;
        }

        @Override
        public synchronized MockResponse apply(RecordedRequest request) {
            MockResponse response = responses.get(Math.min(next, responses.size() - 1));
            next++;
            return response;
        }
    }

    private record MockClientResponse(HttpStatus status, HttpHeaders headers, InputStream body)
            implements ClientResponse {
        @Override
        public void close() {
            try {
                body.close();
            } catch (IOException ignored) {
                // in-memory streams cannot fail to close
            }
        }
    }

    /** Delivers one byte per interval while honoring the request deadline and cancellation. */
    private static final class TrickleStream extends InputStream {
        private final byte[] content;
        private final Duration interval;
        private final ExecutionContext context;
        private int position;

        TrickleStream(byte[] content, Duration interval, ExecutionContext context) {
            this.content = content;
            this.interval = interval;
            this.context = context;
        }

        @Override
        public int read() throws IOException {
            if (position >= content.length) {
                return -1;
            }
            try {
                waitFor(interval, context);
            } catch (RuntimeException e) {
                throw e instanceof ReqHelmeException reqHelme
                        ? new ReqHelmeIOException(reqHelme) : new IOException(e);
            }
            return content[position++] & 0xFF;
        }
    }
}
