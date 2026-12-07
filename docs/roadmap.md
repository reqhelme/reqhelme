# Roadmap

Phases follow master prompt section 9. Each phase ends with a build, tests, a resource and
security review, and a report in `progress.md`.

| Phase | Scope | State |
|---|---|---|
| 0 | Discovery and design | done (this repo's docs; RestClient 7.1.0 audit) |
| 1 | Foundation: Maven multi-module, wrapper, BOM, core primitives | builds (owner report) |
| 2 | Real HTTP: fluent API, conversion, JDK transport, deadlines, parity slice | builds (owner report); tests not reported |
| 2b | Remaining parity: multipart, native request hook, path/media-type version inserters | written (native hook pending) |
| 3 | Execution engine: outcome model, advice events, MDC/context propagation | scopes, propagation, RequestResult written; business classifiers pending |
| 4 | Pools and resource groups, global/origin admission, priority | groups, global limiter, pool sharing written; origin limits and priority pending |
| 5 | Observability and Spring Boot 4 starter (converter and JsonMapper reuse, properties) | done except sampling and Spring converter/interceptor adapters |
| 6 | Resilience (native + Resilience4j adapter) | written |
| 7 | Authentication | providers, token cache, OAuth2, custom login, HMAC signing, certificate rotation written; Spring Security adapter deferred by owner |
| 8 | GET cache and dedup | written (revalidation and cache adapters pending) |
| 9 | Mocking and contracts | MockHttp and OpenAPI mock written; embedded server mode and test annotations pending |
| 10 | Dashboard (public beta gate): `/reqhelme`, read-only, redacted, startup warning about network-level access, README note, path conflict detection | written (Spring MVC and WebFlux) |
| 11 | Orchestration | written: RequestScope, Sequence, Parallel, OrderedExecutor (ADR-0015) |
| 12 | Remote operations and idempotency | written: idempotency keys, RemoteOperation polling, Reconciliation (ADR-0016) |
| 13 | Streaming and advanced routing | written: SSE/NDJSON, LoadBalancer, hedging, shadow, adaptive concurrency, priority, per-origin limits (ADR-0017); transport spike tooling written (OkHttp transport, JMH + spike runner); measurements pending owner runs |
| 14–15 | AI foundation and expansion | needs owner confirmation |
| 16 | Hardening, release, adoption: security/performance verification, `examples/` consumer and downstream apps with end-to-end, scenario and load tests (TEST_PROMPT.md), DX review, Central dry run, approval before publishing; then read `DEPLOYMENT_PROMPT.md` and `DOCUMENTATION_PROMPT.md` | local release infrastructure written (profiles, checks, IntelliJ run configurations, docs/RELEASING.md); dry run pending; nothing published; examples/ environment written, not yet run |

Before 1.0 the owner will decide which phases are required for 1.0 and which come after.
