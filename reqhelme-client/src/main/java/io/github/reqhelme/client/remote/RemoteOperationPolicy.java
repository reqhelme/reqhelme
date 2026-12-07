package io.github.reqhelme.client.remote;

import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.http.HttpHeaders;
import io.github.reqhelme.client.http.HttpStatus;

import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * How to follow a remote asynchronous operation: where its status lives, how to read the state,
 * and how often and for how long to poll. Immutable and thread-safe; share one per API.
 *
 * <p>Defaults follow the common 202 pattern: a {@code 202 Accepted} with a {@code Location} header
 * starts the operation, {@code 202} while polling means pending, and any other 2xx or {@code 303}
 * means done (the result, if separate, is at the response's {@code Location}). A classifier can
 * report {@link RemoteState#FAILED} from the body. An error status on a status poll means the state
 * could not be read: 429 and 5xx are retried a few times, anything else ends polling. Polling starts at 1s, backs off by 1.5x with 20% jitter up to 10s, honours
 * {@code Retry-After}, and gives up after 30s.
 *
 * @param <S> status body type
 */
public final class RemoteOperationPolicy<S> {

    private static final int SEE_OTHER = 303;

    private final TypeRef<S> statusType;
    private final Function<RemoteResponse<S>, RemoteState> classifier;
    private final Function<RemoteResponse<S>, String> statusLocation;
    private final Function<RemoteResponse<S>, String> resultLocation;
    private final Duration interval;
    private final Duration maxInterval;
    private final double multiplier;
    private final double jitter;
    private final Duration operationTimeout;
    private final Duration pollTimeout;
    private final int maxPolls;
    private final int maxConsecutivePollFailures;
    private final boolean honorRetryAfter;
    private final Duration maxRetryAfter;
    private final Set<String> allowedHosts;

    private RemoteOperationPolicy(Builder<S> b) {
        this.statusType = b.statusType;
        this.classifier = b.classifier;
        this.statusLocation = b.statusLocation;
        this.resultLocation = b.resultLocation;
        this.interval = b.interval;
        this.maxInterval = b.maxInterval;
        this.multiplier = b.multiplier;
        this.jitter = b.jitter;
        this.operationTimeout = b.operationTimeout;
        this.pollTimeout = b.pollTimeout;
        this.maxPolls = b.maxPolls;
        this.maxConsecutivePollFailures = b.maxConsecutivePollFailures;
        this.honorRetryAfter = b.honorRetryAfter;
        this.maxRetryAfter = b.maxRetryAfter;
        this.allowedHosts = Set.copyOf(b.allowedHosts);
    }

    public static <S> Builder<S> builder(Class<S> statusType) {
        Objects.requireNonNull(statusType, "statusType");
        return new Builder<>(TypeRef.of(statusType));
    }

    public static <S> Builder<S> builder(TypeRef<S> statusType) {
        return new Builder<>(Objects.requireNonNull(statusType, "statusType"));
    }

    /** The default classification described in the class documentation. */
    public static RemoteState defaultState(HttpStatus status) {
        if (status.equals(HttpStatus.ACCEPTED)) {
            return RemoteState.PENDING;
        }
        if (status.is2xxSuccessful() || status.value() == SEE_OTHER) {
            return RemoteState.SUCCEEDED;
        }
        return RemoteState.FAILED;
    }

    TypeRef<S> statusType() {
        return statusType;
    }

    RemoteState classify(RemoteResponse<S> response) {
        return Objects.requireNonNull(classifier.apply(response), "classifier returned null");
    }

    String statusLocation(RemoteResponse<S> response) {
        return statusLocation.apply(response);
    }

    String resultLocation(RemoteResponse<S> response) {
        return resultLocation.apply(response);
    }

    Duration interval() {
        return interval;
    }

    Duration maxInterval() {
        return maxInterval;
    }

    double multiplier() {
        return multiplier;
    }

    double jitter() {
        return jitter;
    }

    Duration operationTimeout() {
        return operationTimeout;
    }

    Duration pollTimeout() {
        return pollTimeout;
    }

    int maxPolls() {
        return maxPolls;
    }

    int maxConsecutivePollFailures() {
        return maxConsecutivePollFailures;
    }

    boolean honorRetryAfter() {
        return honorRetryAfter;
    }

    Duration maxRetryAfter() {
        return maxRetryAfter;
    }

    /** Whether {@code target} may be polled for an operation that started at {@code origin}. */
    boolean allows(URI origin, URI target) {
        if (target.getHost() == null) {
            return false;
        }
        String host = target.getHost().toLowerCase(Locale.ROOT);
        if (allowedHosts.contains(host)) {
            return true;
        }
        return origin != null && origin.getHost() != null && host.equalsIgnoreCase(origin.getHost())
                && Objects.equals(origin.getScheme(), target.getScheme()) && origin.getPort() == target.getPort();
    }

    public static final class Builder<S> {

        private final TypeRef<S> statusType;
        private Function<RemoteResponse<S>, RemoteState> classifier = response -> defaultState(response.status());
        private Function<RemoteResponse<S>, String> statusLocation =
                response -> response.headers().getFirst(HttpHeaders.LOCATION);
        private Function<RemoteResponse<S>, String> resultLocation =
                response -> response.headers().getFirst(HttpHeaders.LOCATION);
        private Duration interval = Duration.ofSeconds(1);
        private Duration maxInterval = Duration.ofSeconds(10);
        private double multiplier = 1.5;
        private double jitter = 0.2;
        private Duration operationTimeout = Duration.ofSeconds(30);
        private Duration pollTimeout = Duration.ofSeconds(10);
        private int maxPolls = 1_000;
        private int maxConsecutivePollFailures = 3;
        private boolean honorRetryAfter = true;
        private Duration maxRetryAfter = Duration.ofMinutes(5);
        private Set<String> allowedHosts = Set.of();

        private Builder(TypeRef<S> statusType) {
            this.statusType = statusType;
        }

        /** Decides the state from a status response, e.g. from a {@code "state"} field in the body. */
        public Builder<S> state(Function<RemoteResponse<S>, RemoteState> classifier) {
            this.classifier = Objects.requireNonNull(classifier, "classifier");
            return this;
        }

        /** Extracts the status URI (absolute or relative) from the submission response. Default: {@code Location}. */
        public Builder<S> statusLocation(Function<RemoteResponse<S>, String> extractor) {
            this.statusLocation = Objects.requireNonNull(extractor, "extractor");
            return this;
        }

        /** Extracts the result URI from the final status response. Default: {@code Location}. */
        public Builder<S> resultLocation(Function<RemoteResponse<S>, String> extractor) {
            this.resultLocation = Objects.requireNonNull(extractor, "extractor");
            return this;
        }

        /** First delay between polls (default 1s). */
        public Builder<S> interval(Duration interval) {
            this.interval = positive(interval, "interval");
            return this;
        }

        /** Upper bound for backed-off delays (default 10s). */
        public Builder<S> maxInterval(Duration maxInterval) {
            this.maxInterval = positive(maxInterval, "maxInterval");
            return this;
        }

        /** Delay growth per poll, at least 1.0 (default 1.5). */
        public Builder<S> backoff(double multiplier) {
            if (multiplier < 1.0 || Double.isNaN(multiplier)) {
                throw new IllegalArgumentException("multiplier must be >= 1.0");
            }
            this.multiplier = multiplier;
            return this;
        }

        /** Random spread of each delay, 0.0 to 1.0 (default 0.2). */
        public Builder<S> jitter(double jitter) {
            if (jitter < 0.0 || jitter > 1.0 || Double.isNaN(jitter)) {
                throw new IllegalArgumentException("jitter must be between 0.0 and 1.0");
            }
            this.jitter = jitter;
            return this;
        }

        /** Total time to wait for the operation after submission (default 30s). */
        public Builder<S> operationTimeout(Duration operationTimeout) {
            this.operationTimeout = positive(operationTimeout, "operationTimeout");
            return this;
        }

        /** Limit for a single status request (default 10s), always capped by what is left of the operation. */
        public Builder<S> pollTimeout(Duration pollTimeout) {
            this.pollTimeout = positive(pollTimeout, "pollTimeout");
            return this;
        }

        public Builder<S> maxPolls(int maxPolls) {
            if (maxPolls < 1) {
                throw new IllegalArgumentException("maxPolls must be >= 1");
            }
            this.maxPolls = maxPolls;
            return this;
        }

        /** Transient poll failures (I/O, poll timeout, 429, 5xx) tolerated in a row (default 3). */
        public Builder<S> maxConsecutivePollFailures(int failures) {
            if (failures < 0) {
                throw new IllegalArgumentException("failures must be >= 0");
            }
            this.maxConsecutivePollFailures = failures;
            return this;
        }

        /** Whether to wait as long as {@code Retry-After} asks, up to {@code maxRetryAfter} (default on, 5 min). */
        public Builder<S> honorRetryAfter(boolean honor, Duration maxRetryAfter) {
            this.honorRetryAfter = honor;
            this.maxRetryAfter = positive(maxRetryAfter, "maxRetryAfter");
            return this;
        }

        /**
         * Hosts that status and result URIs may point to besides the submission's own origin.
         * Anything else is refused, so a hostile {@code Location} cannot redirect polling.
         */
        public Builder<S> allowedHosts(String... hosts) {
            Set<String> normalized = new HashSet<>();
            for (String host : hosts) {
                normalized.add(Objects.requireNonNull(host, "host").toLowerCase(Locale.ROOT));
            }
            this.allowedHosts = normalized;
            return this;
        }

        public RemoteOperationPolicy<S> build() {
            if (maxInterval.compareTo(interval) < 0) {
                throw new IllegalArgumentException("maxInterval must be >= interval");
            }
            return new RemoteOperationPolicy<>(this);
        }

        private static Duration positive(Duration value, String name) {
            Objects.requireNonNull(value, name);
            if (value.isNegative() || value.isZero()) {
                throw new IllegalArgumentException(name + " must be positive");
            }
            return value;
        }
    }
}
