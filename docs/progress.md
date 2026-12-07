# Progress

## 2026-12-07 — Batch 16: release infrastructure (DEPLOYMENT_PROMPT)

```text
Phase / status: written, not yet built. Nothing uploaded or published.
Covered: POM metadata (developer email/org, SCM tag v${project.version}, no artifactId suffix on
         inherited URLs); publishing plugins configured once in pluginManagement; profiles release,
         release-dry-run (skipUpload) and snapshot (parent and standalone BOM); enforcer release
         checks (no SNAPSHOT, no SNAPSHOT deps, one reactor version, metadata present) and snapshot
         check; versions-maven-plugin for versions:set; gpg key chosen by gpg.keyname in the
         maintainer's settings.xml; benchmarks skipPublishing; .run/ IntelliJ configurations;
         GitHub release workflow removed; docs/RELEASING.md; ADR-0010, SECURITY, CHANGELOG,
         CONTRIBUTING, README updated.
Not covered: owner run of Validate Release (needs a non-SNAPSHOT version), bundle inspection,
         signature check, Portal validation; japicmp (needs a first release); failsafe (no
         separate integration-test suite exists).
Next: owner build, then a dry run on a temporary release version.
```

## 2026-12-07 — Batch 15: documentation

```text
Phase / status: library build green on the owner's machine (all 13 modules; dashboard fixes in ef30678).
Covered: docs/GETTING_STARTED.md and docs/COMPLETE_REFERENCE.md written from the implementation
         (APIs, defaults and properties taken from the source); README links them.
Not covered: compiled/auto-tested doc examples, benchmark numbers, logos (waiting for files).
Next: logos in README, DEPLOYMENT_PROMPT.
```

## 2026-12-07 — Batch 13: revalidation, cache adapters, build fixes

```text
Phase / status: IN PROGRESS. Owner build of batches 10-12 ran: core green; client failures fixed in
         e35cdfb (stream close wake-up, logging redactor, immediate fallbacks, test server backlog,
         OAuth2 test body). Stream idle watchdog now armed at the earliest limit.
Covered: conditional revalidation (ETag / Last-Modified, 304 refresh, source REVALIDATED),
         CachedResponseCodec, SpringCacheResponseCache + reqhelme.cache.spring-cache / shared.
         MockServer (stubs served on loopback sockets, 501 + recording for unmatched, wire faults,
         delays and trickle), @ReqHelmeMockTest / MockHttpExtension (per-test MockHttp and MockServer
         parameters, fails on unmatched requests).
         Dashboard on WebFlux (shared JSON/headers), startup-warning, context-path and reactive tests.
         Sampling: LoggingOptions.sampleSuccesses(rate) and reqhelme.dashboard.success-sample-rate
         (failures and slow requests always kept; statistics count everything; sampled-out count shown).
         Spring properties: max-concurrent-requests-per-origin, adaptive-concurrency.*, hedging.*,
         logging.success-sample-rate. HmacRequestSigner, CertificateReloader.
         reqhelme-resilience4j (Resilience4jInterceptor).
         reqhelme-transport-okhttp (OkHttpTransport, TransportTls), reqhelme-benchmarks (-Pbenchmarks).
         examples/: downstream-test-service (8081 + raw fault socket 8082), reqhelme-demo-service (8080,
         starter + dashboard from ~/.m2), end-to-end-tests (both apps in-process, 22 scenarios),
         requests/*.http, SCENARIOS.md, k6 load scripts, IntelliJ run configurations, TLS script,
         optional Redis compose. Owner instruction: no unit tests inside examples/.
         Library fix found while writing the demo: Reconciliation recognizes unknown outcomes through
         exceptions mapped by exception handlers.
         Owner decision: examples/ and reqhelme-benchmarks/ stay local (git-ignored), not in the repository.
Next: owner builds library and examples; then DEPLOYMENT_PROMPT, then DOCUMENTATION_PROMPT.
```

## 2026-12-07 — Batch 12: Phase 13 streaming, routing and admission

```text
Phase / status: IN PROGRESS. Written, not yet built (batches 10-11 also unbuilt).
Covered: EventStream/ServerSentEvents/NdJson with StreamLimits (first-event, idle, size), new
         TimeoutKind STREAM_FIRST_EVENT/STREAM_IDLE; LoadBalancer (weights, tiers, strategies, passive
         ejection, NOT_SENT failover, discovery allowlist); hedging with child contexts and budget;
         ShadowTraffic; ConcurrencyLimiter rewrite (priority queues with aging, runtime limit);
         RequestPriority on requests; per-origin limits; adaptive concurrency (AIMD + latency gradient).
Not covered: WebSocket, runtime policy updates, transport spike measurements.
Next: OkHttp transport module and benchmark harness, then the owner's extra list (revalidation, cache
      adapters, embedded mock server, test annotations, dashboard tests/WebFlux, sampling), then Phase 6/7
      leftovers and Phase 16.
```

## 2026-12-07 — Batch 11: Phase 12 remote operations and idempotency

```text
Phase / status: IN PROGRESS. Written, not yet built (batch 10 also unbuilt).
Covered: idempotencyKey(..) on requests, RemoteOperation (submit/resume, policy-driven polling with
         Retry-After, backoff, jitter, per-poll and operation budgets, no overlapping polls, SSRF-safe
         Location handling, sync/async await, result fetch, local cancel), Reconciliation of UNKNOWN
         outcomes (lookup, budget, optional single resubmission), RetryAfter parser made public,
         RequestScope.within(..) public.
Not covered: webhook receivers and persistence (ADR-0016).
Next: Phase 13 streaming and advanced routing.
```

## 2026-12-07 — Batch 10: Phase 11 orchestration

```text
Phase / status: IN PROGRESS. Batch 9 builds (owner report). This batch is written, not yet built.
Covered: RequestScope (ScopedValue-bound shared deadline, cancellation, headers, attributes; wired into
         sync and async request execution), Sequence (immutable typed chains, recover), Parallel
         (required/optional steps, fail-fast, partial results, maxConcurrency, deadline wins),
         OrderedExecutor (per-key FIFO, bounded keys/queues, queue timeout, HALT_KEY, eviction).
Next: Phase 12 remote operations and idempotency.
```

## 2026-12-07 — Batch 9: Phase 10 dashboard

```text
Phase / status: IN PROGRESS. Written, not yet built.
Covered: reqhelme-dashboard (Spring MVC router functions): page + read-only JSON API at /reqhelme
         (overview, paginated/filtered requests, request detail, redacted config), bounded retention
         and series cardinality, max age, escaped output, CSP/nosniff/no-store, path conflict check
         at startup, startup warning about network-level access; no auth, filters or security beans.
         JSON log format now also escapes <, > and &.
Not covered: WebFlux variant, warning-capture and context-path tests.
Next: Phase 11 orchestration.
```

## 2026-12-07 — Batch 8: Phase 9 mocking and contracts

```text
Phase / status: IN PROGRESS. Written, not yet built.
Covered: reqhelme-test (MockHttp transport: stubs, sequences, delays, trickle, faults, verification,
         fail-closed mismatches), reqhelme-openapi (OpenAPI 3 / Swagger 2 stubs from examples or schemas,
         request validation, local-only $refs); magic strings replaced by constants across the client.
Next: Phase 10 dashboard.
```

## 2026-12-07 — Batch 7: Phase 8 caching and deduplication

```text
Phase / status: IN PROGRESS. Batch 6 builds (owner report). This batch is written, not yet built.
Covered: GET-only cache-first and network-first cached fallback with owner TTLs, identity-aware keys,
         no-store/Vary/private rules, RECOVERED outcome with original failure, async fallback at the
         deadline, in-memory LRU cache + ResponseCache SPI, single-flight deduplication with
         independent waiters; Spring Security ban in the enforcer; dashboard access decision (ADR-0014).
Next: Phase 9 mocking and contracts.
```

## 2026-12-07 — Batch 6: Phase 6 completion items and Phase 7 authentication (part 1)

```text
Phase / status: builds (owner report, 2026-12-07). Test counts not reported.
Covered: per-attempt timeout (response headers), retry budget (20 % + 10/s by default), AuthProvider SPI
         with credential host scoping, bearer/basic/API key, TokenCache (single-flight, background
         refresh, version-safe invalidation, failure backoff, 401 replay once), OAuth2 client
         credentials, JSON login endpoints, built-in JSON reader, reqhelme.clients.<name>.auth;
         ADR-0012; HostPattern moved to the public http package.
Next: Resilience4j adapter, Spring Security adapter and request signing, then Phase 8 caching.
```

## 2026-12-07 — Batch 5: Observation bridge and Phase 6 resilience (part 1)

```text
Phase / status: builds (owner report, 2026-12-07).
Covered: ObservationInterceptor (http.client.requests conventions, trace header propagation) wired in
         Spring Boot ahead of the plain timer; native retry (backoff + jitter, Retry-After, replay
         safety), circuit breaker (client or origin scope), rate limiter, typed fallbacks, recovery
         budget inside the total deadline, attempts in summaries; reqhelme.*.retry / circuit-breaker /
         rate-limit properties; ADR-0011.
Next: retry budget and per-attempt timeout, Resilience4j adapter, then Phase 7 authentication.
```

## 2026-12-07 — ANSWERS.md integration

```text
Phase / status: builds (owner report, 2026-12-07).
Done: namespace migrated to io.github.reqhelme (POMs, packages, ServiceLoader file, auto-configuration
      imports, module names, docs); POM metadata, SCM and a Central Portal release profile
      (sources, javadoc, SBOM, GPG, autoPublish=false); BOM publishing profile; DCO, CONTRIBUTING,
      SECURITY, CHANGELOG, issue/PR templates, Dependabot; CI on push/PR; DCO check; manual release
      workflow; ADDITIONAL_PROMPT_INTEGRATION.md sections 8-18 restored; open questions resolved;
      ADR-0002 and ADR-0010; docs/extensibility.md with gap analysis.
Not done: transport spike (scheduled before the default is finalized), recovery budget (Phase 6),
      japicmp (needs a first release).
Evidence: none yet for this batch.
```

## 2026-12-07 — Batch 3: Phase 5 observability (part 1)

```text
Phase / status: builds (owner report, 2026-12-07). Test counts not reported.
Covered: RequestSummary + RequestObserver, logging (TABLE/TREE/COMPACT/JSON/PRETTY_JSON, BASIC/HEADERS,
         slow threshold, custom sink), mandatory redaction and log-injection sanitizing,
         reqhelme-micrometer timer, Spring Boot wiring (MeterRegistry) and reqhelme.*.logging properties
Evidence: none yet for this batch.
Next: OpenTelemetry/Observation bridge, then Phase 6 resilience.
```

## 2026-12-07 — Batch 2: Phase 2b, Phase 3/4 slices, transport security, Spring Boot module

```text
Phase / status: builds (owner report, 2026-12-07). Test counts not reported.
Requirements covered:
  Phase 2b  multipart (streamed file parts), API version via path segment and media type parameter
  Phase 3   ContextPropagator (ThreadLocal, MDC-style maps), RequestResult (toResult/toResultAsync)
  Phase 4   ResourceGroup (own pool/executor/limits), ResourceGroupResolver, global limiter (500/5000)
  Config    reqhelme-spring-boot-autoconfigure + starter: defaults, named clients, customizers,
            bean references, SSL bundles, application JsonMapper reuse, @ReqHelmeAdvice discovery
  Security  TlsSettings (independent verification switches, stores, protocols, pins), ProxySettings,
            RedirectPolicy, max response body size, TransportRegistry pool sharing
Evidence: owner reports the batch 1 build succeeded. Test results not reported yet.
Known limitations: see ADR-0008 capability matrix; no effective-config inspection yet; no HTTPS
            integration tests yet (need a generated test keystore, which needs keytool).
Next: owner builds -> fix compile errors -> run tests -> record counts; then Phase 5 observability.
```

## 2026-12-07 — Batch 1: Phases 0–2 (first vertical slice)

```text
Phase / status: code written; the owner later reported a successful build. Test results not reported.
Covered: R01.1–R01.5, R02.1–R02.2, R02-X, R03.1–R03.2, R05.1, R15.1 (partial), R15.2, R17, R18
```

### Environment

- JDK 25 at `C:\Program Files\Microsoft\jdk-25.0.0.36-hotspot` (default `java` on PATH is 21).
  Maven 3.9.11. Spring Boot 4.2.0, Spring Framework 7.1.0, Jackson 3.1.8, JUnit 6.1.3.

### Deferred owner instruction

- Phase 16: build the consumer validation environment from `documentations/TEST_PROMPT.md`. Its dashboard URL
  (`/http-requests-info`) is superseded by `DASHBOARD_PROMPT.md`: use `/reqhelme`.
- After implementation is finished, read `documentations/DEPLOYMENT_PROMPT.md` and apply it.
- After all phases are finished, read `documentations/DOCUMENTATION_PROMPT.md` and apply it,
  including `GETTING_STARTED.md` and `COMPLETE_REFERENCE.md` (CONFIGURATION_PROMPT_2 §22).
