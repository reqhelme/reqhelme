package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.stream.EventStream;
import io.github.reqhelme.client.stream.NdJson;
import io.github.reqhelme.client.stream.ServerSentEvent;
import io.github.reqhelme.client.stream.ServerSentEvents;
import io.github.reqhelme.client.stream.StreamLimits;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server-sent events and NDJSON with first-event and idle limits. */
@Service
public class StreamingDemoService {

    private final ReqHelmeClient customers;

    public StreamingDemoService(@Qualifier("customers") ReqHelmeClient customers) {
        this.customers = customers;
    }

    /** Reads up to {@code count} events; with {@code delayMs} above the idle limit the stream times out. */
    public DemoResult sse(int count, long delayMs, long idleMs) {
        long start = System.nanoTime();
        List<String> events = new ArrayList<>();
        Map<String, Object> value = new LinkedHashMap<>();
        StreamLimits limits = StreamLimits.DEFAULTS.withIdle(Duration.ofMillis(idleMs));
        try (EventStream<ServerSentEvent> stream = ServerSentEvents.open(customers.get()
                .uri("/stream/sse?count={count}&delayMs={delay}", count, delayMs)
                .timeout(Duration.ofMinutes(1)), limits)) {
            for (ServerSentEvent event : stream) {
                events.add(event.event() + ":" + event.data());
            }
            value.put("lastEventId", stream.lastEventId());
        } catch (ReqHelmeTimeoutException e) {
            value.put("stoppedBy", e.getKind().name());
        }
        value.put("events", events);
        return DemoResult.of("STREAM-001", start, value, "events delivered before a limit stay delivered");
    }

    public DemoResult ndjson(int count) {
        long start = System.nanoTime();
        try (EventStream<String> lines = NdJson.open(customers.get().uri("/stream/ndjson?count={n}", count)
                .timeout(Duration.ofSeconds(30)), line -> line)) {
            return DemoResult.of("STREAM-002", start, lines.stream().toList(), "one JSON document per line");
        }
    }
}
