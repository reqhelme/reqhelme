<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/reqhelme-wordmark-dark.png">
    <img alt="ReqHelme" src="docs/assets/reqhelme-wordmark-light.png" width="420">
  </picture>
</p>

<p align="center">
  <strong>Master every request. Simple by default. Powerful when needed.</strong>
</p>

<p align="center">
  <a href="https://central.sonatype.com/namespace/io.github.reqhelme"><img alt="Maven Central" src="https://img.shields.io/maven-central/v/io.github.reqhelme/reqhelme-client?label=Maven%20Central"></a>
  <a href="LICENSE"><img alt="License: Apache 2.0" src="https://img.shields.io/badge/license-Apache%202.0-blue.svg"></a>
  <img alt="Java 21+" src="https://img.shields.io/badge/Java-21%2B-orange.svg">
  <img alt="Spring Boot 4" src="https://img.shields.io/badge/Spring%20Boot-4.2-6db33f.svg">
</p>

<p align="center">
  <a href="https://reqhelme.github.io/reqhelme/">Documentation</a> ·
  <a href="docs/GETTING_STARTED.md">Getting started</a> ·
  <a href="docs/COMPLETE_REFERENCE.md">Reference</a> ·
  <a href="#installation">Installation</a> ·
  <a href="#modules">Modules</a>
</p>

---

ReqHelme is an HTTP client library for Java and Spring Boot. If you know Spring's `RestClient`, you
already know its API. What it adds is the part production integrations usually build by hand:
every request ends within a hard deadline, retries never duplicate a payment, tokens renew
themselves, a slow dependency can be answered from its last good response, and every call can be
explained afterwards.

```java
Customer customer = client.get()
        .uri("/customers/{id}", id)
        .timeout(Duration.ofSeconds(3))   // the whole request, not just the connect phase
        .retrieve()
        .body(Customer.class);
```

> [!NOTE]
> ReqHelme follows [Semantic Versioning](https://semver.org/). Each minor version targets one
> Spring Boot line; see [Compatibility](#compatibility).

## Why ReqHelme

| Problem | What ReqHelme does |
|---|---|
| A request hangs long after its timeout, because the timeout only covered connecting | One **total deadline** per request (default 30 s) covering queueing, authentication, sending, waiting, reading and conversion. A body that trickles in byte by byte cannot escape it. |
| A retry pays an invoice twice | Retries are off until you enable them, and a request that may have reached the server is retried only when it is marked replay-safe, for example with an idempotency key. |
| Access tokens expire mid-traffic | Tokens are cached, renewed before expiry, fetched once for all concurrent callers, and a rejected token triggers one refresh and replay. |
| A slow dependency drags your service down | Concurrency limits, circuit breaker, rate limiter, fallbacks, hedging and the last good GET response as a fallback. |
| Nobody can tell why a call was slow | One readable log line per request with timings per phase, Micrometer metrics, tracing and an optional diagnostics page. |

## Requirements

- Java 21 or newer (tested on 21 and 25)
- Spring Boot 4.2 for the Spring integration (optional: the client works in any Java application)

## Compatibility

| ReqHelme | Java | Spring Boot | Spring Framework | Jackson |
|---|---|---|---|---|
| 1.1.x | 21+ | 4.2.x | 7.1.x | 3.x |
| 1.0.x | 21+ | 4.1.x | 7.0.x | 3.x |

The client, Jackson, Micrometer, OkHttp, Resilience4j and test modules do not depend on Spring and
work in any Java 21+ application.

## Installation

ReqHelme is published as a set of modules under the group id `io.github.reqhelme`. Import the BOM
once and add modules without versions.

### Spring Boot

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.reqhelme</groupId>
            <artifactId>reqhelme-bom</artifactId>
            <version>1.1.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.reqhelme</groupId>
        <artifactId>reqhelme-spring-boot-starter</artifactId>
    </dependency>
</dependencies>
```

Gradle (Kotlin DSL):

```kotlin
dependencies {
    implementation(platform("io.github.reqhelme:reqhelme-bom:1.1.1"))
    implementation("io.github.reqhelme:reqhelme-spring-boot-starter")
}
```

### Plain Java

```xml
<dependency>
    <groupId>io.github.reqhelme</groupId>
    <artifactId>reqhelme-client</artifactId>
</dependency>
<dependency>
    <groupId>io.github.reqhelme</groupId>
    <artifactId>reqhelme-jackson</artifactId>
</dependency>
```

`reqhelme-jackson` adds JSON support and is picked up automatically.

## Quick start

### Plain Java

```java
ReqHelmeClient client = ReqHelmeClient.create("https://api.example.com");

Customer customer = client.get()
        .uri("/customers/{id}", 42)
        .retrieve()
        .body(Customer.class);

CompletableFuture<Customer> later = client.get()
        .uri("/customers/{id}", 42)
        .retrieve()
        .bodyAsync(Customer.class);      // runs on a virtual thread
later.cancel(true);                      // aborts the HTTP exchange too
```

### Spring Boot

Declare clients in configuration:

```yaml
reqhelme:
  defaults:
    timeout: 5s
  clients:
    payment-service:
      base-url: https://payment.example.com
      retry:
        enabled: true
```

and inject them by name:

```java
@Service
class PaymentGateway {

    private final ReqHelmeClient payments;

    PaymentGateway(@Qualifier("payment-service") ReqHelmeClient payments) {
        this.payments = payments;
    }

    Receipt pay(Order order) {
        return payments.post()
                .uri("/payments")
                .idempotencyKey(order.id())
                .body(order)
                .retrieve()
                .body(Receipt.class);
    }
}
```

Or build one in code from the injected, preconfigured builder:

```java
@Bean
ReqHelmeClient customerClient(ReqHelmeClient.Builder builder) {
    return builder.baseUrl("https://customers.example.com").timeout(Duration.ofSeconds(3)).build();
}
```

Your application's Jackson `JsonMapper`, `MeterRegistry` and SSL bundles are used automatically.

## Features

**Reliability**
- Hard total deadline per request, with nested deadlines that can only shrink
- Real cancellation of synchronous, asynchronous and streaming calls
- Retry with backoff, jitter and a retry budget; replay-safety rules for non-idempotent requests
- Circuit breaker, rate limiter, concurrency limits with request priority, typed fallbacks
- Cache-first GETs, cached fallback, ETag revalidation and deduplication of identical concurrent GETs
- Hedged requests, load balancing across instances, shadow traffic
- Timeouts, retries, circuit breaker, rate and concurrency limits changeable at runtime

**Security**
- Secure TLS by default; trust and key stores, mutual TLS, certificate pinning, Spring SSL bundles
- Bearer, Basic, API key, OAuth2 client credentials and custom login endpoints, with token renewal
- Your choice when an API rejects a token: new token and retry, new token for the next request, or fail
- Tokens shared between application instances through Redis or any cache you run
- Webhook verification: signatures with key rotation, replay protection, timestamp checks
- Credentials are sent only to the hosts they belong to, and never appear in logs or exceptions
- Redirects are off by default; when enabled, credentials are dropped on cross-origin hops

**Clean code at the call site**
- Fluent `RestClient`-style API: URI templates, headers, cookies, interceptors, status handlers,
  `exchange`, `toEntity`
- Reusable request templates and immutable builders that are safe to share
- Exception handlers scoped per request, endpoint, client, host or application (`@ReqHelmeAdvice`)
- Orchestration helpers for sequential and parallel calls that share one deadline
- Server-Sent Events and NDJSON streams with idle and first-event timeouts
- WebSocket client with the same timeouts, limits and credentials as HTTP
- Headers from your request context (correlation ids, tenants) sent only to the hosts you choose
- Client types defined once (`extends`) and reused by every service
- Polling of long-running remote operations (`202 Accepted`) with reconciliation of uncertain outcomes

**Visibility**
- Request logs as a table, tree, compact line or JSON, with mandatory redaction
- Micrometer timers with low-cardinality tags, and Micrometer Observation for tracing
- MDC and context propagation into asynchronous calls
- Optional read-only diagnostics page at `/reqhelme` (Spring MVC or WebFlux)

**Testing**
- In-memory mock transport with stubs, delays, faults and call verification
- A real-socket mock server and the `@ReqHelmeMockTest` JUnit extension
- Mocks generated from OpenAPI 3 or Swagger 2 documents, with request validation

```java
MockHttp mock = MockHttp.create();
mock.on(HttpMethod.GET, "/customers/{id}").respond(MockResponse.json(200, "{\"id\":1,\"name\":\"Aysel\"}"));

ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl("http://customers").build();
```

## Modules

| Module | Use it for |
|---|---|
| `reqhelme-spring-boot-starter` | Spring Boot applications: client, JSON and auto-configuration in one dependency |
| `reqhelme-client` | The client itself, with the JDK `HttpClient` transport. No third-party dependencies. |
| `reqhelme-jackson` | JSON bodies with Jackson 3 |
| `reqhelme-micrometer` | Request metrics for an existing `MeterRegistry` |
| `reqhelme-resilience4j` | Running requests through your existing Resilience4j circuit breakers, bulkheads and rate limiters |
| `reqhelme-transport-okhttp` | OkHttp 5 as the transport instead of the JDK client |
| `reqhelme-dashboard` | Diagnostics page for Spring MVC or WebFlux applications |
| `reqhelme-test` | Mock transport, mock server and JUnit extension (test scope) |
| `reqhelme-openapi` | Mocks from OpenAPI and Swagger documents (test scope) |
| `reqhelme-spring-boot-autoconfigure` | Auto-configuration only, if you do not want the starter |
| `reqhelme-core` | Deadline, cancellation and admission primitives used by all modules |
| `reqhelme-bom` | Version alignment for all of the above |

Optional modules are never pulled in by the client or the starter.

### Diagnostics dashboard

Add `reqhelme-dashboard` and set `reqhelme.dashboard.enabled=true` to get a read-only page at
`/reqhelme` with per-endpoint statistics, the latest requests and a phase-by-phase view of each one.

<p align="center">
  <img alt="Dashboard: endpoint statistics" src="docs/assets/dashboard-endpoints.png" width="900">
</p>
<p align="center">
  <img alt="Dashboard: recent requests" src="docs/assets/dashboard-requests.png" width="900">
</p>
<p align="center">
  <img alt="Dashboard: request detail" src="docs/assets/dashboard-detail.png" width="900">
</p>

> [!IMPORTANT]
> The diagnostics dashboard is off by default. When you enable it
> (`reqhelme.dashboard.enabled=true`), ReqHelme does not add authentication: restrict `/reqhelme`
> at the network level (firewall, ingress or reverse proxy).

## Documentation

- [Getting started](docs/GETTING_STARTED.md): installation, the essential features and practical
  scenarios in a few minutes, including migrating from `RestClient`
- [Complete reference](docs/COMPLETE_REFERENCE.md): every option, default, configuration property
  and extension point
- [Changelog](CHANGELOG.md)

## Building from source

Requires JDK 21 or newer. The Maven wrapper is included.

```bash
./mvnw install
```

This installs all modules into your local Maven repository, so the dependencies above resolve.

## Contributing

Contributions are welcome. Please read [CONTRIBUTING.md](CONTRIBUTING.md) first; commits are signed
off under the [Developer Certificate of Origin](DCO). Maintainers: the release process is described
in [docs/RELEASING.md](docs/RELEASING.md).

To report a security vulnerability, follow [SECURITY.md](SECURITY.md) instead of opening an issue.

## License

ReqHelme is licensed under the [Apache License 2.0](LICENSE).
