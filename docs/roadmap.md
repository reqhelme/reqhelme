# Roadmap

Phases follow master prompt section 9. Each phase ends with a build, tests, a resource and
security review, and a report in `progress.md`.

| Phase | Scope | State |
|---|---|---|
| 0 | Discovery and design | done (this repo's docs; RestClient 7.1.0 audit) |
| 1 | Foundation: Maven multi-module, wrapper, BOM, core primitives | code written, not built |
| 2 | Real HTTP: fluent API, conversion, JDK transport, deadlines, parity slice | code written, not built |
| 2b | Remaining parity: multipart, native request hook, path/media-type version inserters | next |
| 3 | Execution engine: outcome model, advice events, MDC/context propagation | exception scopes written; rest next |
| 4 | Pools and resource groups, global/origin admission, priority | — |
| 5 | Observability and Spring Boot 4 starter (converter and JsonMapper reuse, properties) | — |
| 6 | Resilience (native + Resilience4j adapter) | — |
| 7 | Authentication | — |
| 8 | GET cache and dedup | — |
| 9 | Mocking and contracts | — |
| 10 | Dashboard (public beta gate) | — |
| 11 | Orchestration | — |
| 12 | Remote operations and idempotency | — |
| 13 | Streaming and advanced routing | — |
| 14–15 | AI foundation and expansion | needs owner confirmation |
| 16 | Hardening, release, adoption; then read `DOCUMENTATION_PROMPT.md` | — |

Before 1.0 the owner will decide which phases are required for 1.0 and which come after.
