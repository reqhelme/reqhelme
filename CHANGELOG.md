# Changelog

All notable changes are listed here. The project follows [Semantic Versioning](https://semver.org/).
Each minor version targets one Spring Boot line (1.0.x: Spring Boot 4.1, 1.1.x: Spring Boot 4.2).

## [Unreleased] - 1.1.0

Targets Spring Boot 4.2.

### Added

- Core execution primitives: monotonic deadlines, cancellation, execution context, bounded admission.
- RestClient-style client with URI templates, converters, interceptors, status handlers, exchange,
  multipart, API versioning, immutable builders and request templates.
- JDK `HttpClient` transport with deadline-bound streaming, TLS settings (independent verification
  switches, stores, pins), proxies, response size limits and shared connection pools.
- Redirect policy, resource groups, global admission limit, context propagation, `RequestResult`.
- Scoped exception handlers (request, endpoint, client, host, global) and `@ReqHelmeAdvice`.
- Request summaries, logging formats with mandatory redaction, Micrometer timers.
- Jackson 3 converter and Spring Boot 4 auto-configuration and starter.

- Release infrastructure for Maven Central: `release`, `release-dry-run` and `snapshot` profiles,
  release checks, IntelliJ run configurations and `docs/RELEASING.md`. Nothing is published yet.

- `HeaderProvider` for per-request headers from any context store, restricted by destination host.
- Named clients can `extend` other clients; properties can reference transport, header provider,
  interceptor, observer and exception handler beans.
- Exception mappers see the attempt count; a higher-precedence `@ReqHelmeAdvice` replaces a shared
  library's handlers.
- Test support: verification filters, `RecordingObserver`, `MockResponse.oauth2Token`, and a
  `transport` property to put a `MockHttp` behind Spring-managed clients.
- `Sequence.executeAsync` with context propagators.
- Shared token caches: `Auth.sharedTokens` with a `SharedTokenStore` (and `SpringCacheTokenStore`,
  `auth.oauth2.shared-cache`) lets application instances reuse one access token.
- `RuntimePolicies`: change timeout, retry, circuit breaker, rate limit and concurrency limit of
  running clients with validated, atomic updates and change listeners.
- Webhooks: `WebhookVerifier` (HMAC signatures with key rotation, timestamp tolerance, replay
  protection, size limit), `OperationCallbacks` to settle `RemoteOperation`s from callbacks, and
  `OperationStore` to resume pending operations after a restart.
- WebSocket client: `WebSocketConnector` with handshake authentication, connect and idle timeouts,
  message size limits, backpressure and serialized, time-bounded sends.
- `AuthenticationException.getTokenEndpointStatus()`; recorded mock requests carry attempt,
  time and sequence; `MockHttp.inOrder()`; `auth.oauth2` clients fetch tokens through the
  configured `transport`.

### Changed

- Minimum Java version lowered from 25 to 21. `RequestScope` methods take a `ScopeBody` instead of
  `ScopedValue.CallableOp`.
- Plain `http://` requests use HTTP/1.1; HTTP/2 is used over TLS only.
- A duplicate request-level exception handler fails when it is added.

- Publishing is done locally by the maintainer; the GitHub Actions release workflow was removed.
- Maven group id and Java root package are `io.github.reqhelme`.
