# Scenario catalog

Each scenario has an executable request in `requests/` and a demo endpoint in `reqhelme-demo-service`.
"Downstream calls" refers to the counters at `GET http://localhost:8081/scenario/counters`. Reset with
`POST /scenario/reset` before each scenario.

Verification column:
- **E2E**: covered by `end-to-end-tests` (`ScenarioCatalogTest`).
- **Manual**: run the request and check the listed evidence.
- **Not yet run**: written, never executed. As of this writing nothing has been executed; every
  scenario is unverified until the owner's first run.

| ID | Feature | Request | Expected response | Downstream calls | Evidence | Verification |
|---|---|---|---|---|---|---|
| BASIC-001 | URI variable, JSON → record | `GET /demo/basic/customers/1` | 200, `value.name = Aysel Mammadova` | `customers` +1 | log line, dashboard SUCCESS | E2E |
| BASIC-002 | Query param, generic list | `GET /demo/basic/customers?tier=gold` | 200, 1 customer | `customers` +1 | | Manual |
| BASIC-003 | POST JSON, ResponseEntity | `POST /demo/basic/customers` | `value.status = 201`, Location | `customers` +1 | | Manual |
| BASIC-004 | PATCH | `PATCH /demo/basic/customers/2` | 200, tier changed | `customers` +1 | | Manual |
| BASIC-005 | DELETE, accepted 404 | `DELETE /demo/basic/customers/3` | `value = 204` (or 404 when repeated) | `customers` +1 | no exception on 404 | Manual |
| BASIC-006 | Template header, cookie, YAML default header | `GET /demo/basic/echo` | tenant `acme`, cookie `session=local`, header `X-Client` | `echo` +1 | | E2E |
| BASIC-007 | Absolute URL, general client | `GET /demo/basic/absolute` | 200 | `echo` +1 | client name empty in dashboard | Manual |
| BASIC-008 | byte[] and XML text | `GET /demo/basic/content-types` | 256 bytes, XML string | `binary` +1, `xml` +1 | | Manual |
| BASIC-009 | Multipart and form | `GET /demo/basic/upload` | file size 17, form echoed | `files` +1, `forms` +1 | | Manual |
| ASYNC-001 | Async on virtual threads | `GET /demo/async` | 2 customers, elapsed ≈ one call | `customers` +2 | MDC carried (customizer) | Manual |
| ERR-001 | Global advice mapping | `GET /demo/basic/customers/999` | 404 problem detail "Not found" | `customers` +1 | | E2E |
| TIME-001 | Hard deadline | `GET /demo/timeouts/deadline?delayMs=2000&timeoutMs=500` | 503 within ~0.5 s | `faults.delay` +1, no retry | dashboard TIMEOUT, phase AWAIT_RESPONSE | E2E |
| TIME-002 | Deadline vs trickling body | `GET /demo/timeouts/trickle?timeoutMs=1000` | 503 within ~1 s | `faults.trickle` +1 | phase READ_BODY | E2E |
| RES-001 | Retry 503, 503, 200 | `GET /demo/resilience/retry/{name}` | 200 | `faults.sequence.{name}` = 3 | attempts=3 | E2E |
| RES-002 | Typed fallback | `GET /demo/resilience/fallback` | `value.fallback = true` | `faults.status.500` +1 (500 not retried) | outcome RECOVERED-style fallback in log | E2E |
| RES-003 | Circuit breaker | `GET /demo/resilience/circuit-breaker?calls=10` | `failedFast > 0`, `reachedServer = 5` | `faults.status.500` = 5 | open-circuit failures | Manual |
| RES-004 | Retry-After | `GET /demo/resilience/retry-after` | gave up after 3 attempts | `faults.status.429` = 3, ≥1 s apart | | Manual |
| RES-005 | Dropped connection | `GET /demo/resilience/connection-reset` | 502, `remoteOutcome` UNKNOWN | `faults.connection-reset` ≥ 1 | transport IO failure | E2E |
| AUTH-001 | OAuth2 client credentials | `GET /demo/auth/oauth2` | 200 | `auth.token` ≤ 1, `auth.protected` +1 | Authorization masked in logs | E2E |
| AUTH-002 | Single-flight token use | `GET /demo/auth/concurrent` | 200 | `auth.token` ≤ 1, `auth.protected` +20 | | E2E |
| AUTH-003 | Custom JSON login | `GET /demo/auth/custom-login` | subject present | `auth.login` ≤ 1 | | E2E |
| AUTH-004 | Revocation → 401 → refresh → replay | revoke-all, then AUTH-001 | 200 | `auth.token` +1, `auth.protected` +2 | | Manual |
| CACHE-001 | Cache-first | `GET /demo/cache/first` twice | same body | `cache.rates` ≤ 1 | source CACHE | E2E |
| CACHE-003 | Cached fallback at deadline | fallback, mode slow, fallback | same version, ≈1 s | `cache.rates` +2 | RECOVERED / CACHE_FALLBACK with original timeout | E2E |
| CACHE-004 | Revalidation | `GET /demo/cache/revalidate/3` twice | same customer | `customers.not-modified` = 1 | source REVALIDATED | E2E |
| CACHE-005 | Deduplication | `GET /demo/cache/deduplicate` | 10 equal answers | `cache.shared` = 1 | | E2E |
| ORCH-001 | Request scope | `GET /demo/orchestration/scope` | tenant `scoped` | `echo` +1 | | Manual |
| ORCH-002 | Sequence | `GET /demo/orchestration/sequence` | echo with customer id | `customers` +1, `echo` +1 | | Manual |
| ORCH-003 | Parallel, partial result | `GET /demo/orchestration/parallel?slowMs=3000` | both customers, slow CANCELLED, ≈1 s | `customers` +2, `faults.delay` +1 | | E2E |
| ORCH-004 | Per-key order | `GET /demo/orchestration/ordered` | entries 1..5 in order | `echo` +5 | | E2E |
| REMOTE-001 | 202 polling | `GET /demo/remote/operation?pollsUntilDone=3` | result report | `operations.submit` 1, `operations.poll` 3 | | E2E |
| REMOTE-002 | Reconciliation | `GET /demo/remote/reconciliation` | path RECONCILED | `payments.submit` = 1 | original timeout kept | E2E |
| STREAM-001 | SSE | `GET /demo/streaming/sse?count=5` | 5 events, lastEventId 5 | `stream.sse` +1 | | E2E |
| STREAM-002 | Idle limit | `...&delayMs=1500&idleMs=300` | stoppedBy STREAM_IDLE | `stream.sse` +1 | | E2E |
| STREAM-003 | NDJSON | `GET /demo/streaming/ndjson` | 5 lines | `stream.ndjson` +1 | | Manual |
| ROUTE-001 | Load balancing failover | `GET /demo/routing/load-balancer` | 200, primaryEjected true | `echo` +1 | | E2E |
| ROUTE-002 | Hedging | `GET /demo/routing/hedging` | `value.call = 2`, ≈0.3 s | `faults.slow-first.*` = 2 | attempts 2 | E2E |
| ROUTE-003 | Shadow traffic | `GET /demo/routing/shadow` | primary answer | `echo` +2 | shadow request without Authorization | Manual |
| ROUTE-004 | Priority | `GET /demo/routing/priority` | 200 | `echo` +1 | | Manual |
| OBS-001 | Dashboard | `GET /reqhelme/api/overview` | totals > 0 | – | page at `/reqhelme` | E2E |

## Feature combinations

| ID | Combination | How |
|---|---|---|
| COMBO-001 | Timeout + retry + fallback | RES-002 with a delay endpoint and a short timeout on the resilient client |
| COMBO-002 | Timeout + cached fallback | CACHE-003 |
| COMBO-003 | Auth + refresh + replay | AUTH-004 |
| COMBO-004 | Retry + rate limit | run RES-001 in a loop; the resilient client allows 20/s |
| COMBO-005 | Retry + idempotency | REMOTE-002: POST with an idempotency key is replay-safe |
| COMBO-006 | Dedup + different caller deadlines | CACHE-005 with mixed timeouts (library test `CachingTest`) |
| COMBO-007 | Async + MDC | ASYNC-001 with an MDC value set by a servlet filter (not wired in the demo yet) |
| COMBO-008 | Parallel + shared deadline | ORCH-003 |
| COMBO-009 | Streaming + timeout + cancellation | STREAM-002 |
| COMBO-010 | Remote operation + reconciliation | REMOTE-001 and REMOTE-002 |
| COMBO-011 | Exception mapping + reconciliation | REMOTE-002: the global advice maps the timeout and reconciliation still sees the unknown outcome |

## Not covered here

- AI scenarios: AI modules are out of scope for now (owner decision).
- TLS and mTLS: run `tls/generate-certs.sh`, then see "HTTPS" in README.md. Manual only.
- Resilience4j adapter, OkHttp transport, OpenAPI mocks: covered by library tests, not by the demo.
