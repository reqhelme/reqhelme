# Changelog

All notable changes are listed here. The project follows [Semantic Versioning](https://semver.org/).
Each minor version targets one Spring Boot line (1.0.x: Spring Boot 4.1, 1.1.x: Spring Boot 4.2).

## [Unreleased]

### Fixed

- OkHttp transport with `ProxySettings.direct()` failed; it now connects without a proxy.
- OpenAPI mocks failed on `2XX` response keys; exact 2xx codes win, then `2XX` (answered with 200).
- `Sequence.executeAsync` reports a rejected executor as `ExecutorRejectedException`.
- Spring `auth.oauth2` token requests use the client's transport, TLS and proxy settings.
- `OperationCallbacks.register` no longer fails for operations that finished at submission.

### Added

- `ExceptionHandlers.Builder.client` and `endpoint` accept single-argument mappers.

### Changed

- Releases publish MD5/SHA-1 checksums and a JSON SBOM only (fewer files per release).

## [1.1.1] - 2026-12-08

### Added

- Configurable handling of rejected tokens: `TokenCacheOptions.onRejectedToken(RejectedTokenPolicy)`
  with `REFRESH_AND_RETRY` (default, unchanged behavior), `REFRESH` (fail this request, use a new
  token for the next) and `FAIL` (keep the token); `rejectionStatuses(...)` to treat for example
  `403` as a rejected token. Spring: `auth.oauth2.on-rejected-token` and
  `auth.oauth2.rejected-token-statuses`. Works with shared token caches.
- `AuthProvider.isRejection(int)` for custom providers.

### Fixed

- A rejected token is now dropped even when the request cannot be replayed (non-repeatable body),
  so the next request gets a new token.
- Documentation described a `WWW-Authenticate: invalid_token` requirement for token refresh that
  the code never had.

## [1.1.0] - 2026-12-07

Targets Spring Boot 4.2 (Spring Framework 7.1, Micrometer 1.18).

### Added

- Shared token caches: `Auth.sharedTokens` with a `SharedTokenStore` lets application instances
  reuse one access token; `SpringCacheTokenStore` and `auth.oauth2.shared-cache` for Spring.
- `RuntimePolicies`: change timeout, retry, circuit breaker, rate limit and concurrency limit of
  running clients with validated, atomic updates and change listeners; `runtime-policies` property.
- Webhooks: `WebhookVerifier` (HMAC signatures with key rotation, timestamp tolerance, replay
  protection, size limit), `OperationCallbacks` to settle remote operations from callbacks, and
  `OperationStore` to resume pending operations after a restart.
- WebSocket client: `WebSocketConnector` with handshake authentication, connect and idle timeouts,
  message size limits, backpressure and time-bounded sends.
- `AuthenticationException.getTokenEndpointStatus()` and `TokenEndpointException`.
- Test support: recorded requests carry attempt number, receive time and sequence;
  `MockHttp.inOrder()`; `auth.oauth2` clients fetch tokens through the configured `transport`.

## [1.0.0] - 2026-12-07

First release. Requires Java 21 or newer; the Spring integration targets Spring Boot 4.1.

### Client and execution

- `RestClient`-style fluent API: URI templates, headers, cookies, API versioning, interceptors,
  initializers, status handlers, `exchange`, `toEntity`, multipart, buffering, immutable builders and
  reusable request templates.
- One hard total deadline per request covering admission, serialization, network, body reading and
  conversion; real cancellation of synchronous, asynchronous and streaming calls.
- Bounded concurrency and queues per client and per origin, request priority, resource groups,
  a process-wide admission limit and adaptive concurrency.
- JDK `HttpClient` transport (HTTP/2 over TLS) and an optional OkHttp 5 transport, with TLS
  settings, certificate pinning and reloading, proxies, redirect policy and response size limits.
- Context propagation into asynchronous work; `RequestResult` for failure-as-value handling.

### Errors

- Typed exceptions with remote outcome (`NOT_SENT` / `UNKNOWN`) and execution phase.
- Exception handlers scoped per request, endpoint, client, host and application
  (`@ReqHelmeAdvice`), with deterministic precedence, attempt counts for mappers, and application
  overrides of shared-library handlers.

### Resilience

- Retry with backoff, jitter, replay-safety rules and a retry budget; circuit breaker; rate limiter;
  typed fallbacks with recovery budgets; hedged requests; load balancing; shadow traffic.
- Resilience4j adapter for existing breakers, bulkheads and rate limiters.
- Idempotency keys, polling of remote asynchronous operations and reconciliation of unknown outcomes.

### Authentication and caching

- Bearer, Basic, API key, OAuth2 client credentials and custom JSON token endpoints with cached,
  single-flight tokens renewed before expiry and one replay on 401; HMAC request signing.
- Cache-first GETs, cached fallback, ETag/Last-Modified revalidation, Spring Cache adapter and
  deduplication of identical concurrent GETs.

### Streaming and orchestration

- Server-Sent Events and NDJSON with first-event and idle timeouts and size limits.
- `RequestScope`, `Sequence`, `Parallel` and `OrderedExecutor` sharing one deadline.

### Observability

- Request logs (table, tree, compact, JSON) with mandatory redaction, `RequestObserver` SPI,
  Micrometer timers and Observation.
- Optional read-only diagnostics dashboard at `/reqhelme` for Spring MVC and WebFlux.

### Spring Boot

- Auto-configuration and starter: `reqhelme.*` properties, named clients injectable by qualifier,
  client `extends`, bean references (transport, header providers, interceptors, observers, exception
  handlers, executors, JSON mappers), customizers, SSL bundles and reuse of the application's
  Jackson `JsonMapper`.
- `HeaderProvider` for per-request headers from any context store, restricted by destination host.

### Testing

- `MockHttp` (in memory) and `MockServer` (real socket) with stubs, sequences, delays, faults and
  verification by header, query and body; `RecordingObserver`; token endpoint stubs; JUnit
  extension `@ReqHelmeMockTest`; OpenAPI/Swagger-driven mocks; a `transport` property to mock
  Spring-managed clients.
