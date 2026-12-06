# Benchmarks

No measurements yet. Nothing in this repository claims a performance result.

Planned, before the private alpha:

1. JMH: allocation and latency overhead of the pipeline versus raw `java.net.http.HttpClient`
   against a loopback server, with optional features disabled.
2. Deadline overshoot distribution (P50/P95/P99/max) for delayed headers and trickle bodies under
   CPU load.
3. Cancellation-to-termination latency.
4. Transport spike: JDK HttpClient vs OkHttp 5 vs Apache HttpClient 5 for the same scenarios.

Every result will record JDK, OS, CPU, heap, payload size, HTTP version, concurrency, warmup,
iterations and the raw distributions.
