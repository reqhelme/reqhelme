package io.github.reqhelme.test;

import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.observe.RequestSummary;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Keeps the summary of every completed request, so tests can assert on what the caller could not
 * see directly: attempts (retries), outcome, cache or fallback source, remote outcome and timings.
 *
 * <pre>{@code
 * RecordingObserver recorder = new RecordingObserver();
 * ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).observer(recorder).retry().build();
 * ...
 * RequestSummary last = recorder.last();
 * assertThat(last.attempts()).isEqualTo(3);
 * assertThat(last.outcome()).isEqualTo(RequestSummary.Outcome.RECOVERED);
 * }</pre>
 *
 * Thread-safe. Summaries arrive when a request completes, which for async requests can be after the
 * returned future completes; prefer synchronous calls in tests that inspect them.
 */
public final class RecordingObserver implements RequestObserver {

    private final List<RequestSummary> summaries = new CopyOnWriteArrayList<>();

    @Override
    public void onComplete(RequestSummary summary) {
        summaries.add(summary);
    }

    /** All summaries in completion order. */
    public List<RequestSummary> summaries() {
        return List.copyOf(summaries);
    }

    /** Summaries matching {@code condition}, in completion order. */
    public List<RequestSummary> summaries(Predicate<RequestSummary> condition) {
        Objects.requireNonNull(condition, "condition");
        return summaries.stream().filter(condition).toList();
    }

    /** Summaries of requests built with this URI template, e.g. {@code /customers/{id}}. */
    public List<RequestSummary> forUriTemplate(String uriTemplate) {
        return summaries(summary -> uriTemplate.equals(summary.uriTemplate()));
    }

    /** The most recently completed request. */
    public RequestSummary last() {
        if (summaries.isEmpty()) {
            throw new AssertionError("No request has completed");
        }
        return summaries.getLast();
    }

    public void clear() {
        summaries.clear();
    }
}
