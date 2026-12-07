<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/reqhelme-wordmark-dark.png" width="420">
    <img alt="ReqHelme" src="docs/assets/reqhelme-mark.png" width="140">
  </picture>
</p>

# ReqHelme

**Master every request. Simple by default. Powerful when needed.**

ReqHelme is an HTTP integration library for Java 25 and Spring Boot 4. It gives every request a
hard deadline, real cancellation, bounded resource usage and a consistent exception model behind a
fluent API that will feel familiar to anyone who has used Spring's `RestClient`.

> **Status: pre-alpha.** All module tests pass locally; nothing is published to Maven Central yet.
> Group id: `io.github.reqhelme`. See [docs/progress.md](docs/progress.md).

**Documentation:** [Getting started](docs/GETTING_STARTED.md) (five minutes) ·
[Complete reference](docs/COMPLETE_REFERENCE.md) (every feature, option and extension point)

## Quick start (plain Java)

```java
ReqHelmeClient client = ReqHelmeClient.create("https://api.example.com");

Customer customer = client.get()
        .uri("/customers/{id}", id)
        .timeout(Duration.ofSeconds(3))
        .retrieve()
        .body(Customer.class);
```

Add `reqhelme-jackson` for JSON. It registers itself, so no configuration is needed.

```java
CompletableFuture<Customer> async = client.get()
        .uri("/customers/{id}", id)
        .retrieve()
        .bodyAsync(Customer.class);   // virtual threads, never the common pool
```

## Quick start (Spring Boot 4)

Add `reqhelme-spring-boot-starter` and inject the preconfigured, immutable builder:

```java
@Bean
ReqHelmeClient customerClient(ReqHelmeClient.Builder builder,
                              @Value("${external.customer-service.base-url}") String baseUrl) {
    return builder.baseUrl(baseUrl).timeout(Duration.ofSeconds(3)).build();
}
```

Or declare clients in configuration and inject them by name:

```yaml
reqhelme:
  defaults:
    timeout: 5s
  clients:
    payment-service:
      base-url: https://payment.example.com
      ssl:
        bundle: payment-api
```

```java
PaymentService(@Qualifier("payment-service") ReqHelmeClient client) { ... }
```

The application's Jackson `JsonMapper` is reused automatically.

## What you get today

| Area | Behaviour |
|---|---|
| Deadline | One hard total deadline (default 30s) covering admission, serialization, network, body reading and conversion. Slow "trickle" bodies cannot evade it. Async futures complete on time even when the worker is stuck. |
| Cancellation | `Future.cancel`, interruption and the deadline abort the in-flight exchange and body stream. |
| Admission | Bounded concurrency and a bounded wait queue per client. |
| Errors | Typed `HttpClientErrorException` / `HttpServerErrorException`, `ReqHelmeTimeoutException` (with `NOT_SENT` vs `UNKNOWN` remote outcome), `TransportException` (DNS/connect/TLS/IO), `ConversionException`. |
| Exception mapping | Scoped handlers: request, endpoint, client, host and global, plus `@ReqHelmeAdvice` for plain Java. |
| Conversion | Pluggable `BodyConverter` SPI; Jackson 3 module with per-client and per-request, per-direction mappers. |
| Thread safety | Immutable client builders, immutable `RequestTemplate`s, isolated per-request state. |
| Workloads | Resource groups with their own connection pool, executor and limits; process-wide admission limit. |
| Transport security | Secure TLS by default; trust/key stores, mTLS, pins, SSL bundles; independent certificate and hostname verification switches; proxies; redirect policy with credential stripping; response size limit. Equal settings share one pool. |
| Context | Context propagation (ThreadLocal, MDC) into async calls; opt-in `RequestResult` that never throws. |
| Observability | `.logging()` with table/tree/compact/JSON output and mandatory secret redaction; `RequestObserver` SPI; Micrometer timers and Observation (tracing). |
| Resilience | Built-in retry with replay-safety rules and a retry budget, per-attempt timeouts, circuit breaker, rate limiter, typed fallbacks and recovery budgets, all inside the deadline. |
| Caching | GET-only cache-first and cached fallback with your TTL, identity-aware keys, recovery reported as such; deduplication of identical concurrent GETs. |
| Authentication | Bearer, basic, API key, OAuth2 client credentials and custom JSON login endpoints; cached tokens fetched once for concurrent callers, refreshed before expiry and replayed once on 401; credentials only sent to allowed hosts. |
| RestClient parity | URI templates, headers, cookies, API versioning, interceptors, initializers, status handlers, `exchange`, `toEntity`, buffering. See [the parity matrix](docs/spec/restclient-parity.md). |

## Modules

| Artifact | Purpose | Dependencies |
|---|---|---|
| `reqhelme-core` | Deadlines, cancellation, execution context, admission, exception model | none |
| `reqhelme-client` | Fluent API, converters, transport SPI, JDK `HttpClient` transport | core |
| `reqhelme-jackson` | Jackson 3 JSON converter | client, jackson-databind |
| `reqhelme-micrometer` | Request timers for an existing `MeterRegistry` | client, micrometer-core |
| `reqhelme-transport-okhttp` | Optional OkHttp 5 transport | client, okhttp |
| `reqhelme-resilience4j` | Existing Resilience4j breakers, bulkheads and rate limiters around requests | client, resilience4j |
| `reqhelme-test` | In-memory mock transport for tests (stubs, faults, verification) | client |
| `reqhelme-openapi` | Mocks from OpenAPI/Swagger documents with request validation | test, jackson (YAML) |
| `reqhelme-spring-boot-autoconfigure` | Properties, injectable builder, customizers, named clients | client, Spring Boot |
| `reqhelme-spring-boot-starter` | One dependency for Boot apps | all of the above |
| `reqhelme-dashboard` | Optional read-only diagnostics page at `/reqhelme` (Spring MVC or WebFlux) | autoconfigure |
| `reqhelme-bom` | Version alignment | — |

AI modules are planned; see the [roadmap](docs/roadmap.md).

## Building

Requires JDK 25.

```bash
./mvnw verify
```

Ordinary builds need no signing key or credentials. Releases are made locally by the maintainer;
see [docs/RELEASING.md](docs/RELEASING.md).

## Documentation

- [Getting started](docs/GETTING_STARTED.md) and the [complete reference](docs/COMPLETE_REFERENCE.md)
- [Architecture](docs/architecture/architecture.md) and [ADRs](docs/architecture/adr/)
- [Requirements](docs/spec/requirements.md)
- [API and defaults](docs/spec/api-and-defaults.md)
- [RestClient parity](docs/spec/restclient-parity.md)
- [Roadmap](docs/roadmap.md), [progress](docs/progress.md), [open questions](docs/open-questions.md)
- [Test matrix](docs/testing/test-matrix.md)
- [Releasing](docs/RELEASING.md)

## Dashboard access

The diagnostics dashboard (`reqhelme-dashboard`) is off by default and served by your application
at `/reqhelme` when `reqhelme.dashboard.enabled=true`. ReqHelme does not add authentication to it:
**restrict access at the network level** (firewall, ingress or reverse-proxy rules) so the path is
reachable only from where you need it. A warning is logged at startup whenever it is enabled. It
never requires Spring Security and never changes your application's security configuration.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Commits are signed off under the [DCO](DCO).

## License

Apache License 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
