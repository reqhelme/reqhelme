# Test matrix

Real-socket tests use a loopback `com.sun.net.httpserver` server (no network, no credentials).
Status: **W** written, **R** run and passing, **P** planned.

| Area | Scenario | Test | Status |
|---|---|---|---|
| Deadline | monotonic arithmetic, overflow, child cannot extend parent | `DeadlineTest` | W |
| Deadline | delayed headers hit total deadline (UNKNOWN outcome) | `DeadlineAndCancellationTest.delayedHeaders*` | W |
| Deadline | trickle body hits total deadline | `…trickleBody*` | W |
| Deadline | read inactivity reported separately | `…readInactivity*` | W |
| Deadline | async future completes at deadline | `…asyncFutureCompletes*` | W |
| Deadline | admission wait bounded by deadline | `ConcurrencyLimiterTest` | W |
| Races | cancel vs register exactly once (50 reps) | `CancellationTest` | W |
| Races | permits released after timeouts | `…permitsAreReleased*` | W |
| Races | watchdog removed on completion | `ExecutionContextTest.completionRemovesTheWatchdog` | W |
| Cancellation | future.cancel, interrupt keeps flag | `DeadlineAndCancellationTest` | W |
| Transport | connection refused = CONNECT/NOT_SENT | `…connectionRefused*` | W |
| Exceptions | typed 4xx/5xx, unknown status, bounded error body, no body in message | `ReqHelmeClientTest` | W |
| Exceptions | scope precedence, specificity, host safety, wildcard, origin, cancellation, duplicates, advice | `ExceptionHandlersTest` | W |
| Exceptions | end-to-end precedence, sync/async equivalence, failing handler | `ExceptionMappingTest` | W |
| Thread safety | builder immutability, concurrent fork, template header isolation (200 async), timeout and handler isolation | `ThreadSafetyTest` | W |
| Parity | URI templates/encoding, headers/cookies/conditional, API version, interceptors/initializers, buffering, exchange, toEntity, streaming upload | `ReqHelmeClientTest`, `UriBuilderFactoryTest` | W |
| Conversion | ServiceLoader JSON, generic lists, strings stay raw, client mapper, per-request directional mappers, error body conversion, malformed JSON | `JacksonJsonConverterTest` | W |
| Security | header injection, non-http schemes, secret-free toString | `MediaTypeAndHeadersTest`, `ReqHelmeClientTest` | W |
| Workload | group isolation, resolver, unknown group, shared global limiter | `WorkloadAndContextTest` | W |
| Context | ThreadLocal propagation into 50 async calls | `WorkloadAndContextTest` | W |
| Outcome | RequestResult success/4xx/timeout, async deadline | `WorkloadAndContextTest` | W |
| Parity | multipart with file part, API version path segment | `WorkloadAndContextTest` | W |
| Redirects | default off, same-origin keeps credentials, cross-origin strips them, same-origin policy, 307 unsafe not followed, 303 to GET, loop stop | `TransportSecurityTest` | W |
| Security | body size limit, direct proxy, contradictory TLS rejected, secrets not printed, insecure and secure never share a pool key, custom transport plus options rejected | `TransportSecurityTest` | W |
| TLS (wire) | valid/expired/untrusted/self-signed/hostname mismatch/mTLS/pins/SSL bundle against local HTTPS | — | P (needs a generated test keystore) |
| Spring Boot | no-config start, defaults + partial override, immutable injected builder, qualifier beans, user bean precedence, customizer order and scope, credential defaults rejected, missing bean ref, JsonMapper reuse, advice discovery | `ReqHelmeAutoConfigurationTest` | W |
| Observability | table shows measured phases only and no query, JSON single line, header redaction (built-in + custom + name fragments), slow threshold vs failures, per-request logging, observer isolation, sanitizing | `ObservabilityTest` | W |
| Metrics | one timer per logical request, template tag not raw IDs | `MicrometerObserverTest` | W |
| Tracing | observation key values, trace header propagation | `ObservationInterceptorTest` | W |
| Resilience | retries off by default, retry to success, exhaustion, POST not retried unless idempotent or Idempotency-Key, Retry-After limit, backoff never extends deadline, connect failure retried for POST, breaker opens and rejects unsent, 4xx does not open, rate limit rejection, fallback with original failure, recovery budget, overrun fallback discarded, cancellation never recovered | `ResilienceTest` | W |
| Breaker/limiter units | threshold after minimum calls, half-open trials and close, failed trial reopens, ignored trial returns permit, concurrent trials bounded (20 reps), token bucket burst and spacing, backoff growth/cap | `CircuitBreakerAndRateLimiterTest` | W |
| Authentication | host scoping and noAuth, base URL required, secrets never printed, 200 concurrent callers one acquisition, 401 invalidate + single replay, persistent 401 replayed once, failure backoff, refresh before expiry, OAuth2 client credentials, custom JSON login, token endpoint errors do not leak | `AuthTest` | W |
| JSON reader | nested paths, escapes, malformed input not echoed, depth limit | `SimpleJsonTest` | W |
| Caching | cache-first hit without network, expiry, timeout fallback reported RECOVERED, maxAge and no renewal, no entry -> normal failure, async fallback at deadline, identity and partition isolation, no-store, GET-only, gateway trigger opt-in, custom provider | `CachingTest` | W |
| Dedup | 50 concurrent identical GETs -> 1 call, independent waiter deadlines, cancelling a waiter keeps the shared call | `CachingTest` | W |
| Dependency isolation | build fails if Spring Security appears in any module (enforcer) | `pom.xml` enforcer | W |
| Dashboard (Phase 10) | startup warning, path customization, context path, path conflict, redaction, read-only, works with and without Spring Security | `DashboardTest` (routes, escaping, retention bounds, series cardinality, off by default, path conflict, custom path, no security beans); startup warning, context path, WebFlux routes and auto-config in `DashboardVariantsTest`; Spring Security case pending | W |
| Mocking | template/query/header matching and precedence, fail-closed mismatch, sequences with retry, refused/hang/5xx faults, delay and trickle bounded by deadline, recording after auth/interceptors | `MockHttpTest` | W |
| OpenAPI | examples and schema-generated responses, base path from servers, required header violation -> 400 + recorded, remote $ref rejected | `OpenApiMockTest` | W |
| Stress | JCStress for Cancellation/limiter; JMH allocation per request | — | P |
| All later phases | per master prompt section 10 | — | P |
| Orchestration (Phase 11) | scope deadline/headers/cancel, async capture, nested scopes, sequence recover and no step after deadline, parallel wall time, fail-fast partial results, optional steps, group deadline, nested groups without deadlock, per-key FIFO, queue timeout, halt policy, bounds, queued cancellation | `OrchestrationTest` | W |
| Remote operations (Phase 12) | 202 polling to result, no polling until asked, immediate success, budget ends as PENDING, no overlapping polls, foreign Location refused, local cancel, resume, transient poll failures, body classifier failure, stable idempotency key across retries, header injection, reconcile unknown outcome, absent rethrows, still unknown, definite failures not reconciled | `RemoteOperationTest` | W |
| Streaming (Phase 13) | SSE parsing (BOM, CRLF, multi-line, id/retry, comments), first-event and idle timeouts, delivered items kept, comments as heartbeat, oversized event, wrong content type, error status, early close, NDJSON lines and decoder failure | `StreamingTest` | W |
| Routing and admission (Phase 13) | weighted round robin, NOT_SENT failover and ejection, priority tiers, discovery allowlist, base path, hedge wins, unsafe requests not hedged, hedge budget, shadow safe-only without credentials, priority ordering, runtime limit change, per-origin limit, adaptive limit shrink/grow/latency | `RoutingAndAdmissionTest`, `AdaptiveLimitControllerTest` | W |
| End-to-end (Phase 16) | every implemented feature and the combinations in TEST_PROMPT.md §11, run against `examples/` apps on real sockets; automated vs manual vs untested reported separately | `examples/end-to-end-tests` (`ScenarioCatalogTest`), `examples/SCENARIOS.md` | W (not yet run) |
