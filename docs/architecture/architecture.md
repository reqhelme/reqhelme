# Architecture

## Goals

ReqHelme owns the request lifecycle: deadlines, cancellation, admission, conversion, exception
mapping and (later) resilience, auth, caching and instrumentation. It does **not** implement
HTTP/TLS itself; a proven transport does that behind the `HttpTransport` SPI. It is not a wrapper
around RestTemplate, RestClient or WebClient (ADR-0003).

## Modules

```
reqhelme-bom        (version alignment only)

reqhelme-core       JDK only
   ^
reqhelme-client     core + JDK java.net.http
   ^
reqhelme-jackson    client + tools.jackson.core:jackson-databind
```

Planned, each optional: `reqhelme-spring-boot-autoconfigure` / `-starter` (bridges Spring
`HttpMessageConverters`, `UriBuilderFactory`, `ObservationRegistry`), resilience, auth, cache,
observability, mock/OpenAPI, dashboard, AI. A separate `reqhelme-spi` module is not needed yet:
SPIs live in the module that owns the concept (ADR-0001).

## Public API, SPI and internals

| Kind | Packages |
|---|---|
| Public API | `io.github.reqhelme.client` (`ReqHelmeClient`, `RequestTemplate`, `ConvertibleResponse`, `ApiVersionInserter`), `io.github.reqhelme.client.http`, `io.github.reqhelme.client.error`, `io.github.reqhelme.core.exception` |
| Public SPI | `io.github.reqhelme.client.transport` (`HttpTransport`), `io.github.reqhelme.client.convert` (`BodyConverter`, `BodyConverterProvider`), `io.github.reqhelme.client.interceptor`, `io.github.reqhelme.client.uri.UriBuilderFactory`, `io.github.reqhelme.core.event.LifecycleListener`, `io.github.reqhelme.core` primitives |
| Internal | `io.github.reqhelme.client.internal`, `io.github.reqhelme.client.transport.jdk` (except the `JdkHttpTransport` factory methods) |

Everything is experimental until 1.0.

## Execution pipeline (implemented)

```
terminal call / async submission
  -> ExecutionContext.start(deadline)      deadline clock starts here
  -> arm watchdog on DeadlineScheduler     independent of user executors
  [async] -> executor queue (QUEUED)       queue time counts
  -> ADMISSION   ConcurrencyLimiter        bounded concurrency + bounded wait queue
  -> PREPARE     URI, merged headers, cookies, API version, default Accept
  -> SERIALIZE   BodyConverter (bytes) / file / streaming writer; initializers
  -> AWAIT_RESPONSE  interceptor chain -> HttpTransport.execute
  -> READ_BODY   status handlers -> BodyConverter read (deadline-bound stream)
  -> deadline re-check (a result produced after expiry is discarded)
  -> on failure: normalize -> scoped exception mapping
  -> finally: close response, release permit, complete context (exactly once)
```

Planned stages slot in without changing the order guarantees: auth and cache eligibility after
PREPARE, retry/breaker around AWAIT_RESPONSE..READ_BODY, fallback before exception mapping.

## Deadlines and cancellation

- `Deadline` is monotonic, overflow-safe, and rounds remaining time down. `child()` can never
  extend a parent.
- Waits are bounded by `min(remaining deadline, phase limit)`: admission waits, the JDK
  `sendAsync` future, and every body chunk read (`PublisherInputStream`). Trickle bodies hit the
  total deadline even though each chunk arrives quickly.
- The watchdog cancels the context at the deadline. Cancellation callbacks abort the JDK future,
  the body subscription and streaming-upload pipes. For async calls the caller's future is
  completed at the deadline even if the worker is stuck in user code.
- Cancellation is not remote rollback. Timeouts report `NOT_SENT` only when the request provably
  never reached the transport; otherwise `UNKNOWN`.
- Known limit: CPU-bound user code (converters, interceptors) cannot be preempted; for sync calls
  the caller returns when that code returns, and the late result is discarded.

## State machines

Logical request: `QUEUED? -> ADMISSION -> PREPARE -> SERIALIZE -> AWAIT_RESPONSE -> READ_BODY -> COMPLETED`.
The first of {success, failure, deadline, caller cancel, interrupt} wins; `ExecutionContext.complete`
and `Cancellation.cancel` are atomic and idempotent.

Raw exchange without auto-close: the response is handed to the caller, who then owns the
admission permit and context completion. The deadline still applies to body reads.

## Thread safety (ADR-0005)

- `ReqHelmeClient`: immutable, thread-safe, reusable singleton.
- `ReqHelmeClient.Builder`: immutable; every method returns a new builder; state is published
  through a final field.
- `RequestTemplate`: immutable persistent list of customizations replayed onto a fresh spec.
- Request specs: single-use, request-local, never shared.
- Per-request `ExecutionContext`: isolated; phase is written by one thread at a time.
- Converters, interceptors, initializers, mappers and listeners supplied by users must be
  thread-safe; ReqHelme never mutates them.

## Exception management (ADR-0006)

One mechanism: normalized ReqHelme exceptions plus `ExceptionHandlers` scopes
(request > endpoint > client > host > global > default). Status handlers still run first inside the
pipeline (RestClient semantics). Final mapping happens after normalization and, once they exist,
after retries and fallbacks. Mappers can only change the thrown exception.

## Resource ownership

| Resource | Owner |
|---|---|
| `JdkHttpTransport.shared()` | process; never closed by clients |
| Transport built from `connectTimeout`/`readInactivityTimeout` | the client; closed by `client.close()` |
| User `HttpTransport`, `Executor`, `HttpClient` | the user; never closed |
| `DeadlineScheduler.shared()` | process (one daemon thread) |
| Response from `exchange(fn, false)` | the caller |

## Dashboard endpoints (Phase 10, planned)

Off by default. One base path, `/reqhelme` (configurable with `reqhelme.dashboard.path`), resolved
relative to the servlet context path, so `server.servlet.context-path=/app` serves it at
`/app/reqhelme`. Reverse proxies work through Spring's forwarded-header support; the UI only uses
relative links.

| Path (under the base) | Purpose |
|---|---|
| `/` | The dashboard page |
| `/assets/**` | Bundled static assets (cacheable, no CDN) |
| `/api/overview` | Throughput, latency percentiles, outcomes, active/queued/rejected, per client and endpoint |
| `/api/requests` | Paginated, filterable list of retained request summaries |
| `/api/requests/{id}` | One request's redacted timeline and details |
| `/api/config` | Effective, redacted client configuration and resource sharing |

Everything is `GET` and read-only, and all data is redacted. ReqHelme adds no authentication:
restricting who can reach the path is done at the network level by the operator, and enabling the
dashboard logs a warning saying so (ADR-0014). A base path that collides with an existing
application mapping fails at startup with the conflicting handler named. There is no alias for the
earlier `/http-requests-info` path.

