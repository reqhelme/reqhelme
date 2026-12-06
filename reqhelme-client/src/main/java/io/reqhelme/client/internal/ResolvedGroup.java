package io.reqhelme.client.internal;

import io.reqhelme.client.transport.HttpTransport;
import io.reqhelme.core.ConcurrencyLimiter;

import java.util.concurrent.Executor;

/** Physical resources of a resource group, created once per client. */
record ResolvedGroup(String name, HttpTransport transport, Runnable release, Executor executor,
                     ConcurrencyLimiter limiter) {
}
