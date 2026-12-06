package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.transport.HttpTransport;
import io.github.reqhelme.core.ConcurrencyLimiter;

import java.util.concurrent.Executor;

/** Physical resources of a resource group, created once per client. */
record ResolvedGroup(String name, HttpTransport transport, Runnable release, Executor executor,
                     ConcurrencyLimiter limiter) {
}
