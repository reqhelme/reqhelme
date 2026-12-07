# ADR-0002: JDK HttpClient as the default transport

Status: provisional. Owner preference is OkHttp; the default is decided by the spike below (ANSWERS.md Q2)

## Context

The spec names OkHttp as the initial candidate and asks to validate it against Apache HttpClient 5,
Armeria and JDK options.

## Decision

Use `java.net.http.HttpClient` (JDK 25) as the default transport for the first vertical slice.

| Criterion | JDK HttpClient | OkHttp 5.5 | Apache HttpClient 5.6 |
|---|---|---|---|
| Extra dependencies | none | okio + kotlin-stdlib (~2 MB) | httpcore5 (+h2) |
| HTTP/2 | yes | yes | yes |
| Active cancellation | `CompletableFuture.cancel` aborts the exchange | `Call.cancel` | async `Future.cancel` |
| Per-phase events (DNS/connect/TLS) | no | `EventListener`, rich | partial |
| Per-request connect timeout | no (per client) | yes via `newBuilder()` | yes |
| Backpressure body | `Flow.Publisher` | okio `Source` | async consumers |

## Why

- Zero dependencies matches "one dependency, minimal footprint".
- Cancellation and the `Flow.Publisher` body let ReqHelme bound every wait itself, which is the
  property the deadline design depends on.
- Missing DNS/connect/TLS timings are reported as unavailable, which the spec allows.

## Spike (required before the default is final)

Comparable prototypes of JDK `HttpClient`, OkHttp and Apache HttpClient 5 behind the same SPI,
against local HTTP and HTTPS servers with equal pool sizes, timeouts and concurrency. Measured:
throughput, mean/P95/P99 latency, allocation rate, heap, thread count, deadline overshoot,
cancellation latency, connection reuse, behavior under slow servers, failures, TLS errors and
failure storms. Capabilities are recorded as native, emulated by ReqHelme, or unavailable. The
JDK's missing per-phase timings and per-request connect timeout count against it; dependency size
alone does not decide. Results and the recommendation go to the owner before switching.

## Consequences

- Connect timeout is per transport instance; named pools in Phase 4 map to separate transport
  instances.
- An OkHttp adapter is planned for users who need per-phase timings. The comparison spike
  (`docs/benchmarks/`) must measure deadline overshoot, cancellation latency and allocation before
  1.0.

## Spike tooling (written; results pending owner runs)

- `reqhelme-transport-okhttp`: an OkHttp 5.5.1 transport behind the same SPI.
  - OkHttp's call timeout is set to the remaining deadline, which bounds connect, send, wait and the
    whole body read. Cancellation calls `Call.cancel()`.
  - OkHttp's own redirects and connection retries are off.
  - TLS reuses ReqHelme's trust policy through `TransportTls`. A custom `SSLContext` is not supported
    because OkHttp needs the trust manager.
  - Adds okio and kotlin-stdlib (about 2 MB).
- `reqhelme-benchmarks` (`-Pbenchmarks`, never published):
  - JMH `TransportBenchmark`: throughput and sampled latency for small bodies with 1 and 64 threads
    and 256 KiB bodies with 16 threads. Run with `-prof gc` for allocation.
  - `TransportSpike`: deadline overshoot p50/p99, cancellation latency p50/p99, and live threads
    after a 2000-request burst.

Run:

```bash
./mvnw -Pbenchmarks -pl reqhelme-benchmarks -am package -DskipTests
java -jar reqhelme-benchmarks/target/benchmarks.jar TransportBenchmark -prof gc
java -cp reqhelme-benchmarks/target/benchmarks.jar io.github.reqhelme.benchmarks.TransportSpike
```

The default stays JDK `HttpClient` until the owner has run these on representative hardware and
compared the results, together with the capability differences above (OkHttp: per-phase
`EventListener` timings and per-request connect timeouts are available but not wired yet).
