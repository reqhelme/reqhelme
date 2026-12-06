package io.github.reqhelme.micrometer;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.github.reqhelme.client.observe.RequestObserver;
import io.github.reqhelme.client.observe.RequestSummary;

import java.util.Objects;

/**
 * Records one timer per logical request, {@code reqhelme.client.requests}, tagged with
 * {@code client}, {@code group}, {@code method}, {@code uri}, {@code status} and {@code outcome}.
 *
 * <p>{@code uri} is the URI template (e.g. {@code /customers/{id}}), or {@code none} when the request
 * used a concrete URI, so IDs never become tag values. Never exports anywhere by itself; it only
 * uses the registry it is given.
 */
public final class MicrometerObserver implements RequestObserver {

    public static final String DEFAULT_NAME = "reqhelme.client.requests";

    private final MeterRegistry registry;
    private final String name;

    private MicrometerObserver(MeterRegistry registry, String name) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.name = Objects.requireNonNull(name, "name");
    }

    public static MicrometerObserver create(MeterRegistry registry) {
        return new MicrometerObserver(registry, DEFAULT_NAME);
    }

    public static MicrometerObserver create(MeterRegistry registry, String meterName) {
        return new MicrometerObserver(registry, meterName);
    }

    @Override
    public void onComplete(RequestSummary summary) {
        Timer.builder(name)
                .description("ReqHelme logical requests (attempts are not counted separately)")
                .tag("client", orNone(summary.clientName()))
                .tag("group", orNone(summary.resourceGroup()))
                .tag("method", summary.method().name())
                .tag("uri", orNone(summary.uriTemplate()))
                .tag("status", summary.status() < 0 ? "NONE" : Integer.toString(summary.status()))
                .tag("outcome", summary.outcome().name())
                .register(registry)
                .record(summary.elapsed());
    }

    private static String orNone(String value) {
        return value == null ? "none" : value;
    }
}
