# Decisions and open questions

Legend: **Approved** (final), **Provisional** (default pending measurement), **Awaiting evidence**
(decision depends on an experiment), **Open**, **Future proposal**.

## Resolved (ANSWERS.md, 2026-12-07)

| # | Topic | Status | Decision and implications |
|---|---|---|---|
| 1 | Maven namespace | Approved | `io.github.reqhelme` for group id and Java root package (verified in the Central Portal). Migrated repository-wide; configuration namespace stays `reqhelme`. ADR-0010. |
| 2 | Default transport | Awaiting evidence | Owner leans towards OkHttp, with Apache HC5 and JDK `HttpClient` as alternatives. A comparable spike (capabilities, benchmarks, failure behavior) decides the default; the JDK adapter stays during evaluation. ADR-0002 updated. |
| 3 | Fallback at deadline expiry | Approved with conditions | After expiry only immediate or preloaded values. No new HTTP, Redis, DB or token work. GET-only cached fallback keeps its original timestamp and TTL and is reported as cached recovery. Optional `recoveryBudget` is reserved inside the total deadline, never added to it. Implemented in Phase 6/8. |
| 4 | Advice with hosts and clients | Approved | Combining them stays a validation error (already implemented). Multiple hosts or multiple clients per advice are supported. |
| 5 | `maxQueuedRequests` default | Provisional | 1000 until overload and memory benchmarks; `0` already means fail-fast. Queues stay bounded across the application. |
| 6 | 1.0 scope | Approved | 1.0.0 includes all approved phases. Alpha/beta/RC releases are allowed with owner approval and must state what is missing. No Central release without explicit approval. |
| 7 | Contributions | Approved | DCO with Apache-2.0, no CLA. `DCO`, `CONTRIBUTING.md` and a PR check are in place. |
| 8 | AI modules | Approved in scope | Same repository, optional modules, detailed work in Phases 14–15. No generic POST caching; AI caching needs a separate proposal. |
| 9 | Truncated `ADDITIONAL_PROMPT_INTEGRATION.md` | Approved | Sections 8 (rest) to 18 restored from ANSWERS.md Part III. Gap analysis in `docs/extensibility.md`. |

Earlier decisions that still hold: Apache-2.0 license, hybrid thread safety (ADR-0005), no
RestTemplate/RestClient/WebClient/Reactor underneath (ADR-0003), `master` branch.

## Open

| Topic | Notes | Recommendation |
|---|---|---|
| Canonical remote | Pushes currently go to `AbiyevKamil/reqhelme`; POM metadata points to `reqhelme/reqhelme`, which exists with one initial commit on `main` | Push `master` to the org repository and make it the default branch |
| GitHub Pages URL | `reqhelme.github.io` is not live yet, so it is not in published metadata | Add once the site exists |
| Recovery deadline beyond the total deadline | ANSWERS.md allows proposing a separate API | Not proposed; reserved budget covers the known cases |
