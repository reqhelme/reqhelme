package io.github.reqhelme.examples.demo.service;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.convert.TypeRef;
import io.github.reqhelme.client.routing.Endpoint;
import io.github.reqhelme.client.routing.LoadBalancer;
import io.github.reqhelme.client.routing.ShadowTraffic;
import io.github.reqhelme.core.RequestPriority;
import io.github.reqhelme.examples.demo.dto.DemoResult;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Load balancing with failover, hedging, shadow traffic and request priority. */
@Service
public class RoutingDemoService {

    private static final TypeRef<Map<String, Object>> JSON_OBJECT = new TypeRef<>() {
    };
    private static final String SERVICE = "downstream";

    private final ReqHelmeClient balanced;
    private final ReqHelmeClient tuned;
    private final ReqHelmeClient shadowed;
    private final ReqHelmeClient shadowTarget;
    private final LoadBalancer loadBalancer;
    private final List<ShadowTraffic.Result> shadowResults = new CopyOnWriteArrayList<>();

    public RoutingDemoService(ReqHelmeClient.Builder builder, @Qualifier("tuned") ReqHelmeClient tuned,
                              @Value("${external.downstream.base-url}") String downstreamUrl) {
        this.tuned = tuned;
        // A closed port refuses the connection, so the request was definitely not sent: safe to fail over.
        this.loadBalancer = LoadBalancer.builder(SERVICE)
                .endpoint(Endpoint.of("http://127.0.0.1:1", 1, 0))
                .endpoint(Endpoint.of(downstreamUrl, 1, 1))
                .ejection(1, Duration.ofSeconds(30))
                .build();
        this.balanced = builder.name("balanced").requestInterceptor(loadBalancer).build();
        this.shadowTarget = builder.name("shadow-target").timeout(Duration.ofSeconds(2)).build();
        this.shadowed = builder.name("shadowed").baseUrl(downstreamUrl)
                .requestInterceptor(ShadowTraffic.builder(shadowTarget, URI.create(downstreamUrl))
                        .sampleRate(1.0).onResult(shadowResults::add).build())
                .build();
    }

    /** Primary tier is down (connection refused): failover to the backup tier, then ejection. */
    public DemoResult loadBalancing() {
        long start = System.nanoTime();
        Map<String, Object> echo = balanced.get().uri("http://" + SERVICE + "/echo").retrieve().body(JSON_OBJECT);
        return DemoResult.of("ROUTE-001", start, Map.of("answer", echo, "primaryEjected",
                loadBalancer.isEjected(loadBalancer.endpoints().getFirst())), "refused endpoint ejected for 30s");
    }

    /**
     * The "tuned" client hedges after 300ms (YAML). The first copy waits 2s on the server, the second
     * is answered at once and wins; the first is cancelled.
     */
    public DemoResult hedging() {
        long start = System.nanoTime();
        Map<String, Object> body = tuned.get().uri("/faults/slow-first/{name}?ms=2000", UUID.randomUUID())
                .retrieve().body(JSON_OBJECT);
        return DemoResult.of("ROUTE-002", start, body, "answer from call 2 after ~300ms instead of 2s");
    }

    public DemoResult shadow() {
        long start = System.nanoTime();
        Map<String, Object> body = shadowed.get().uri("/echo?shadow=demo").retrieve().body(JSON_OBJECT);
        return DemoResult.of("ROUTE-003", start, Map.of("primary", body, "shadowResultsSoFar", shadowResults.size()),
                "a copy went to the shadow target without credentials; primary unaffected");
    }

    public DemoResult priority() {
        long start = System.nanoTime();
        Map<String, Object> body = tuned.get().uri("/echo").priority(RequestPriority.CRITICAL).retrieve()
                .body(JSON_OBJECT);
        return DemoResult.of("ROUTE-004", start, body, "CRITICAL waits ahead of NORMAL when permits are short");
    }

    @PreDestroy
    void close() {
        balanced.close();
        shadowed.close();
        shadowTarget.close();
    }
}
