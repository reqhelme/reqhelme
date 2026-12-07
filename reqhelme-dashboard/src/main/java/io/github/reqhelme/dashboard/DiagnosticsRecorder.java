package io.github.reqhelme.dashboard;

import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.observe.RequestSummary;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;

/**
 * Keeps recent request summaries and running statistics for the dashboard.
 *
 * <p>Memory is bounded: at most {@code maxRetained} summaries (oldest dropped first, also after
 * {@code maxAge}), and statistics for at most {@value #MAX_SERIES} client/endpoint series; further
 * series are counted under {@value #OTHER_SERIES}. Summaries never contain bodies, header values or
 * query strings. Recording is a short synchronized section with no I/O, so it never slows a request
 * noticeably. Drops are counted and shown.
 */
public final class DiagnosticsRecorder implements RequestObserver {

    static final int MAX_SERIES = 200;
    static final String OTHER_SERIES = "(other)";
    static final String NO_TEMPLATE = "(no template)";
    static final String UNNAMED_CLIENT = "(unnamed)";

    private final int maxRetained;
    private final Duration maxAge;
    private final Clock clock;
    private final Deque<RequestSummary> recent = new ArrayDeque<>();
    private final Map<String, Series> series = new LinkedHashMap<>();
    private final Series total = new Series(null, null);
    private long dropped;
    private long sampledOut;
    private final double successSampleRate;
    private final Instant startedAt;

    public DiagnosticsRecorder(int maxRetained, Duration maxAge, Clock clock) {
        this(maxRetained, maxAge, clock, 1.0);
    }

    /** @param successSampleRate share of successful requests kept in the list; statistics count all */
    public DiagnosticsRecorder(int maxRetained, Duration maxAge, Clock clock, double successSampleRate) {
        if (maxRetained < 1) {
            throw new IllegalArgumentException("maxRetained must be >= 1");
        }
        if (!(successSampleRate >= 0.0 && successSampleRate <= 1.0)) {
            throw new IllegalArgumentException("successSampleRate must be between 0.0 and 1.0");
        }
        this.maxRetained = maxRetained;
        this.maxAge = maxAge;
        this.clock = clock;
        this.successSampleRate = successSampleRate;
        this.startedAt = clock.instant();
    }

    @Override
    public void onComplete(RequestSummary summary) {
        String client = summary.clientName() == null ? UNNAMED_CLIENT : summary.clientName();
        String endpoint = summary.method() + " " + (summary.uriTemplate() == null ? NO_TEMPLATE : summary.uriTemplate());
        boolean keep = summary.outcome() != RequestSummary.Outcome.SUCCESS || successSampleRate >= 1.0
                || ThreadLocalRandom.current().nextDouble() < successSampleRate;
        synchronized (this) {
            if (keep) {
                recent.addFirst(summary);
                while (recent.size() > maxRetained) {
                    recent.removeLast();
                    dropped++;
                }
            } else {
                sampledOut++;
            }
            total.record(summary);
            String key = client + "|" + endpoint;
            Series target = series.get(key);
            if (target == null) {
                if (series.size() < MAX_SERIES) {
                    target = new Series(client, endpoint);
                    series.put(key, target);
                } else {
                    target = series.computeIfAbsent(OTHER_SERIES, k -> new Series(OTHER_SERIES, OTHER_SERIES));
                }
            }
            target.record(summary);
        }
    }

    /** Overview snapshot. */
    public synchronized Overview overview() {
        expire();
        List<SeriesView> views = new ArrayList<>();
        for (Series s : series.values()) {
            views.add(s.view());
        }
        return new Overview(startedAt, clock.instant(), total.view(), views, recent.size(), maxRetained, dropped,
                sampledOut, successSampleRate);
    }

    /** Newest first, filtered, paginated. */
    public synchronized List<RequestSummary> requests(int page, int size, Predicate<RequestSummary> filter) {
        expire();
        List<RequestSummary> result = new ArrayList<>(size);
        int skip = page * size;
        for (RequestSummary summary : recent) {
            if (!filter.test(summary)) {
                continue;
            }
            if (skip > 0) {
                skip--;
                continue;
            }
            result.add(summary);
            if (result.size() == size) {
                break;
            }
        }
        return result;
    }

    public synchronized Optional<RequestSummary> request(String requestId) {
        for (RequestSummary summary : recent) {
            if (summary.requestId().equals(requestId)) {
                return Optional.of(summary);
            }
        }
        return Optional.empty();
    }

    private void expire() {
        if (maxAge == null) {
            return;
        }
        Instant cutoff = clock.instant().minus(maxAge);
        Iterator<RequestSummary> oldest = recent.descendingIterator();
        while (oldest.hasNext() && oldest.next().startedAt().isBefore(cutoff)) {
            oldest.remove();
        }
    }

    /** Statistics of one client/endpoint pair (or the total). */
    public record SeriesView(String client, String endpoint, long count, Map<RequestSummary.Outcome, Long> outcomes,
                             long p50Millis, long p95Millis, long p99Millis, long maxMillis, long retries,
                             long cacheHits, long recovered) {
    }

    /** Dashboard overview. */
    public record Overview(Instant startedAt, Instant now, SeriesView total, List<SeriesView> series, int retained,
                           int maxRetained, long dropped, long sampledOut, double successSampleRate) {
    }

    private static final class Series {
        private final String client;
        private final String endpoint;
        private final LatencyHistogram latency = new LatencyHistogram();
        private final Map<RequestSummary.Outcome, Long> outcomes = new EnumMap<>(RequestSummary.Outcome.class);
        private long retries;
        private long cacheHits;
        private long recovered;

        Series(String client, String endpoint) {
            this.client = client;
            this.endpoint = endpoint;
        }

        void record(RequestSummary summary) {
            latency.record(summary.elapsed());
            outcomes.merge(summary.outcome(), 1L, Long::sum);
            retries += Math.max(0, summary.attempts() - 1);
            if (summary.source() == RequestSummary.Source.CACHE) {
                cacheHits++;
            }
            if (summary.outcome() == RequestSummary.Outcome.RECOVERED) {
                recovered++;
            }
        }

        SeriesView view() {
            return new SeriesView(client, endpoint, latency.count(), Map.copyOf(outcomes),
                    latency.percentileMillis(50), latency.percentileMillis(95), latency.percentileMillis(99),
                    latency.maxMillis(), retries, cacheHits, recovered);
        }
    }
}
