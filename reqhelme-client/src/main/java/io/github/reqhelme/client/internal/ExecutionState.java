package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.observe.RequestSummary;

/** Where the result of one logical request came from. Written by the executing thread only. */
final class ExecutionState {

    volatile RequestSummary.Source source = RequestSummary.Source.NETWORK;
    volatile RuntimeException recoveredFrom;

    boolean servedFallback() {
        return source == RequestSummary.Source.CACHE_FALLBACK;
    }
}
