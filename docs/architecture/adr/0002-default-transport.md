# ADR-0002: JDK HttpClient as the default transport

Status: accepted for the alpha; to be confirmed by the transport spike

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

## Consequences

- Connect timeout is per transport instance; named pools in Phase 4 map to separate transport
  instances.
- An OkHttp adapter is planned for users who need per-phase timings. The comparison spike
  (`docs/benchmarks/`) must measure deadline overshoot, cancellation latency and allocation before
  1.0.
