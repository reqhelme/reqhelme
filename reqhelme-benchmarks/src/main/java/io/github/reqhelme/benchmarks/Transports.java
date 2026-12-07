package io.github.reqhelme.benchmarks;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.transport.TransportOptions;
import io.github.reqhelme.transport.okhttp.OkHttpTransport;

import java.time.Duration;

/** The transports under comparison, configured with the same pool-relevant settings. */
enum Transports {
    JDK,
    OKHTTP;

    static final int MAX_CONCURRENT = 256;

    ReqHelmeClient client(String baseUrl, Duration timeout) {
        ReqHelmeClient.Builder builder = ReqHelmeClient.builder().baseUrl(baseUrl).timeout(timeout)
                .maxConcurrentRequests(MAX_CONCURRENT).maxQueuedRequests(MAX_CONCURRENT * 4).http2(false);
        if (this == OKHTTP) {
            builder = builder.transport(OkHttpTransport.create(TransportOptions.DEFAULTS.withHttp2(false)));
        }
        return builder.build();
    }
}
