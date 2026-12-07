# Requirements (summary and traceability)

Source documents (owner, outside the repo):
`REQHELME_CLAUDE_CODE_MASTER_PROMPT.md` (R01–R15, sections 1–14),
`ADDITIONAL_PROMPT.md` (scoped exception management, R02-X),
`ADDITIONAL_PROMPT_INTEGRATION.md` (extensibility, R16; the file ends mid-sentence at line 254),
`THREAD_SAFETY_PROMPT.md` (R17), the architecture clarification of 2026-12-07 (R18),
`CONFIGURATION_PROMPT.md` (R19), `CONFIGURATION_PROMPT_2.md` (R20) and
`ANSWERS.md` (decisions; R16 restored sections 8-18; R21-R22), `DASHBOARD_PROMPT.md` (R11 path), `TEST_PROMPT.md` (R23), `DEPENDENCY_MANAGEMENT_PROMPT.md` and the owner's dashboard access decision (R24) and
`DOCUMENTATION_PROMPT.md` (to be read after all phases are finished, per the owner).

Status: **W** written, **T** tested, **P** planned (phase), **—** not started.

| ID | Requirement | Phase | Status | Where |
|---|---|---|---|---|
| R01.1 | Per-request total deadline from terminal call/submission | 2–3 | W | `ExecutionContext`, `DefaultRequestSpec` |
| R01.2 | Phase limits capped by remaining deadline (connect, read inactivity) | 2 | W | `JdkHttpTransport`, `PublisherInputStream` |
| R01.3 | Trickle body cannot evade total deadline | 2 | W | `DeadlineAndCancellationTest.trickleBody*` |
| R01.4 | Independent deadline scheduler, not starved by user executors | 1 | W | `DeadlineScheduler` |
| R01.5 | Cancel queued work, transport, body; release exactly once | 2–3 | W | `Cancellation`, `HandedOverResponse` |
| R01.6 | Requested vs confirmed termination reporting; per-phase timings | 5 | P | |
| R02.1 | Normalized exception hierarchy with remote outcome | 2 | W | `io.github.reqhelme.core.exception`, `error.*` |
| R02.2 | Custom status acceptance, status handlers | 2 | W | `ResponseSpec.onStatus/acceptStatus` |
| R02.3 | Business body classifiers, outcome model (CONTINUE/DEGRADED...) | 3 | P | |
| R02-X | Scoped handlers request/endpoint/client/host/global, advice annotations, safe host matching | 3 | W | `ExceptionHandlers`, ADR-0006 |
| R02-X.8 | Handler selection events and dashboard display | 5/10 | P | |
| R03.1 | Same pipeline sync/async; virtual-thread default; no common pool | 3 | W | `VirtualThreadExecutor`, `ReqHelmeFuture` |
| R03.2 | Future cancel wired to real work | 3 | W | `ReqHelmeFuture` |
| R03.3 | Context propagation into async (ThreadLocal, MDC-style maps), restore previous | 3 | W | `ContextPropagator` |
| R03.4 | MDC-to-header mapping, incoming header allowlists | 5 | P | |
| R04 | Orchestration (sequences, scopes, parallel, ordered keys) | 11 | W | ADR-0015 |
| R05.1 | Bounded admission and queue per client | 4 | W (per client) | `ConcurrencyLimiter` |
| R05.2 | Resource groups (pool, executor, limits), resolver, global limiter | 4 | W | `ResourceGroup`, `AdmissionPermits` |
| R05.2b | Per-origin limits, priority queues, adaptive concurrency | 4, 13 | W | ADR-0017 |
| R05.3 | Single-flight dedup | 8 | W | ADR-0013 |
| R06 | Native retry, breaker, bulkhead, rate limiter, fallback; Resilience4j adapter | 6 | W: retry, retry budget, per-attempt timeout, breaker, rate limiter, typed fallback, recovery budget, Resilience4j adapter (breaker, bulkhead, rate limiter) | ADR-0011 |
| R07 | GET-only cache and cache fallback with explicit TTL | 8 | W | ADR-0013 |
| R08 | Authentication and token lifecycle | 7 | W: providers, scoping, token cache, OAuth2 CC, custom JSON login, 401 replay, HMAC signing, certificate rotation; P: Spring Security adapter (deferred by owner), distributed tokens | ADR-0012 |
| R09 | Remote async operations, reconciliation, idempotency | 12 | W (webhooks/persistence out of scope, see ADR) | ADR-0016 |
| R10 | Lifecycle events, formats, masking, Micrometer/OTel | 5 | W: summaries, formats, redaction, Micrometer, Observation (tracing via Micrometer Tracing/OTel bridge); P: sampling, direct OTel without Micrometer | ADR-0009 |
| R11 | Dashboard at `/reqhelme` (path `reqhelme.dashboard.path`, off by default, read-only, no ReqHelme auth; supersedes `/http-requests-info` per `DASHBOARD_PROMPT.md`, no alias) | 10 | W | architecture.md "Dashboard endpoints" |
| R12 | Mocking, OpenAPI, JUnit | 9 | W: in-memory MockHttp (stubs, sequences, delays, trickle, faults, verification, fail closed), OpenAPI 3 / Swagger 2 examples + generated responses + request validation, local-only $refs; P: embedded HTTP server mode, JUnit/Spring test annotations, response schema validation | README "Testing" |
| R13 | Streaming (SSE/NDJSON), routing, governance | 13 | W: SSE/NDJSON streams with first-event/idle/size limits, load balancing, hedging, shadow traffic; P: WebSocket, runtime policy updates | ADR-0017 |
| R14 | AI ecosystem | 14–15 | P | |
| R15.1 | RestClient parity | 2, 5 | partial W | `restclient-parity.md` |
| R15.2 | Pluggable converters, directional/per-request mappers | 2 | W | ADR-0004, `reqhelme-jackson` |
| R15.3 | Inherit Boot 4 JsonMapper | 5 | W | `ReqHelmeAutoConfiguration.JacksonConfiguration` |
| R15.4 | Spring HttpMessageConverter / interceptor / request factory adapters | 5 | P | |
| R02.4 | Opt-in RequestResult with outcome, timing, original failure | 3 | W | `RequestResult` |
| R16 | Extensibility: documented SPIs, composition, scoped extensions, deterministic registration | all | partial W | architecture.md "Public API, SPI and internals" |
| R17 | Thread safety: immutable builders/templates, isolated execution, stress tests | 1–3 | W | ADR-0005, `ThreadSafetyTest` |
| R19 | Configuration: YAML/Java/beans mixable, injectable immutable builder, customizers, named clients, bean refs, precedence | 5 | W (core); P (inspection, retry/logging/auth properties) | ADR-0007 |
| R20 | Namespace independence, absolute URLs without base URL, TLS/mTLS/verification switches/pins/SSL bundles, proxy, redirects, body size, pool compatibility, capability matrix | 2-5 | W (HTTPS wire tests P) | ADR-0008 |
| R16.R | Restored extensibility sections 8-18 (reuse, typed provider config, ownership, failure isolation, performance, extension observability, compatibility, third-party ecosystem) | all | partial; gaps in `docs/extensibility.md` | `docs/extensibility.md` |
| R21 | Identity `io.github.reqhelme`, Central Portal publishing (signed, sources, javadoc, SBOM, manual publish), DCO, repository hygiene | 16 (infra now) | W | ADR-0010 |
| R22 | Transport spike: JDK vs OkHttp vs Apache HC5 with capability matrix and benchmarks before choosing the default | 13 (before alpha) | P | ADR-0002 |
| R06.F | Fallback at deadline: immediate/preloaded only; optional recovery budget reserved inside the total deadline | 6, 8 | W (cache fallback P in Phase 8) | ADR-0011 |
| R23 | Independent consumer validation: `examples/` with reqhelme-demo-service (8080, starter from the local Maven repo, later Central) and downstream-test-service (8081, deterministic fault/auth/cache/async/streaming/AI endpoints), IntelliJ `.http` files + env, scenario catalog with feature combinations, automated end-to-end tests, local load tests, DX review, run configurations; not published | 16 | W (examples/ written: both apps, e2e tests, .http files, scenario catalog, k6 scripts, run configurations, TLS script); not yet run | examples/README.md |
| R24 | No Spring Security dependency or interference (enforcer ban); dashboard on the app server at `/reqhelme`, no ReqHelme auth, network-level restriction by the operator, startup warning + README note | 1, 10 | W | ADR-0014 |
| R18 | Own pipeline, no RestTemplate/RestClient/WebClient underneath, no Reactor, pluggable transport, Spring reuse via adapters only | all | W | ADR-0003 |

Acceptance criteria per area follow master prompt section 10 and `docs/testing/test-matrix.md`.
