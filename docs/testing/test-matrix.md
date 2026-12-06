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
| Stress | JCStress for Cancellation/limiter; JMH allocation per request | — | P |
| All later phases | per master prompt section 10 | — | P |
