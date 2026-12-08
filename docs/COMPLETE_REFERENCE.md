# ReqHelme complete reference

The authoritative description of ReqHelme `1.1.0`: every module, feature, configuration
property, default and extension contract. It is written from the implementation. Where something
is planned but not implemented, this document says so.

New to ReqHelme? Start with [GETTING_STARTED.md](GETTING_STARTED.md).

## Contents

- [1. Overview](#1-overview)
  - [Design principles](#design-principles)
  - [Modules](#modules)
  - [Architecture](#architecture)
  - [Public API and SPI boundaries](#public-api-and-spi-boundaries)
  - [Thread safety](#thread-safety)
  - [Resource ownership](#resource-ownership)
- [2. The HTTP client](#2-the-http-client)
  - [Creating clients](#creating-clients)
  - [Builder reference](#builder-reference)
  - [Request specification reference](#request-specification-reference)
  - [Response reference](#response-reference)
  - [URIs, headers, cookies, attributes](#uris-headers-cookies-attributes)
  - [API versioning](#api-versioning)
  - [Bodies and content types](#bodies-and-content-types)
  - [Conversion and Jackson](#conversion-and-jackson)
  - [Interceptors and initializers](#interceptors-and-initializers)
  - [Status handlers](#status-handlers)
  - [Redirects](#redirects)
  - [Request templates](#request-templates)
- [3. Execution](#3-execution)
  - [Request lifecycle](#request-lifecycle)
  - [Deadlines and timeouts](#deadlines-and-timeouts)
  - [Execution: sync, async and cancellation](#execution-sync-async-and-cancellation)
  - [Context propagation](#context-propagation)
  - [Outcomes and results](#outcomes-and-results)
- [4. Exception handling](#exception-handling)
- [5. Resources and admission](#5-resources-and-admission)
  - [Transport and connection pools](#transport-and-connection-pools)
  - [Resource groups](#resource-groups)
  - [Admission: concurrency, priority, adaptive limits](#admission-concurrency-priority-adaptive-limits)
  - [TLS, proxies and certificates](#tls-proxies-and-certificates)
- [6. Resilience](#6-resilience)
  - [Retry](#retry)
  - [Circuit breaker](#circuit-breaker)
  - [Rate limiting](#rate-limiting)
  - [Fallbacks](#fallbacks)
  - [Hedging](#hedging)
  - [Resilience4j](#resilience4j)
- [7. Authentication](#authentication)
- [8. Caching, cached fallback and revalidation](#caching-cached-fallback-and-revalidation)
- [9. Observability](#9-observability)
  - [Logging](#logging)
  - [Request summaries and observers](#request-summaries-and-observers)
  - [Metrics and tracing](#metrics-and-tracing)
  - [Lifecycle events](#lifecycle-events)
  - [Dashboard](#dashboard)
- [10. Orchestration](#orchestration)
- [11. Remote asynchronous operations](#remote-asynchronous-operations)
- [12. Streaming](#streaming)
- [13. Routing: load balancing and shadow traffic](#13-routing-load-balancing-and-shadow-traffic)
- [14. Testing and mocking](#14-testing-and-mocking)
- [15. Spring Boot integration](#15-spring-boot-integration)
- [16. Configuration reference](#16-configuration-reference)
- [17. Feature interactions](#17-feature-interactions)
- [18. Extension development](#18-extension-development)
- [19. Performance](#19-performance)
- [20. Production guide](#20-production-guide)
- [21. Troubleshooting](#21-troubleshooting)
- [22. Not implemented](#22-not-implemented)
- [Appendix: documentation coverage](#appendix-documentation-coverage)

---

## 1. Overview

ReqHelme runs every HTTP call through its own pipeline: admission, preparation, authentication,
resilience, transport, conversion, classification and observation, all under one hard deadline.
The API mirrors Spring Framework 7 `RestClient`. Underneath it does not use `RestTemplate`,
`RestClient`, `WebClient` or Reactor. The default transport is the JDK `HttpClient`.

### Design principles

- **One hard deadline per request.** It starts at the terminal call, counts every phase and can
  only be shortened by inner scopes.
- **Safe by default.** Retries, caching, redirects, hedging and the dashboard are off until asked
  for. TLS verification is on. Credentials go only to allowed hosts. Secrets never appear in
  logs or exception messages.
- **Bounded everything.** Queues, caches, retained diagnostics, buffers and series cardinality
  have hard limits.
- **Honest outcomes.** A request is classified with what is known about its remote effect
  (`NOT_SENT`, `UNKNOWN`, `SUCCESS`, ...) and never reported as successful from local evidence.
- **Framework independence.** `reqhelme-core` and `reqhelme-client` depend only on the JDK.
  Spring support is a separate module, and Spring Security is never a dependency (enforced at
  build time).

Supported: Java 21 and newer (built and tested on 21 and 25), Spring Boot 4.2 / Spring Framework 7.1, Jackson 3.1, Micrometer 1.18.

### Modules

| Artifact | Purpose | Depends on |
|---|---|---|
| `reqhelme-bom` | Version alignment | – |
| `reqhelme-core` | Deadlines, cancellation, execution context, admission, exceptions | JDK |
| `reqhelme-client` | Fluent API, pipeline, JDK transport, resilience, auth, cache, orchestration, remote operations, streaming, routing | core |
| `reqhelme-jackson` | Jackson 3 JSON converter (found through `ServiceLoader`) | client, jackson-databind |
| `reqhelme-micrometer` | Timer observer and `Observation` interceptor | client, micrometer |
| `reqhelme-test` | `MockHttp`, `MockServer`, JUnit `@ReqHelmeMockTest` | client (JUnit API optional) |
| `reqhelme-openapi` | Mocks and request validation from OpenAPI 3 / Swagger 2 | test, jackson (YAML) |
| `reqhelme-resilience4j` | Existing Resilience4j breakers, bulkheads, rate limiters | client, resilience4j |
| `reqhelme-transport-okhttp` | OkHttp 5 transport | client, okhttp |
| `reqhelme-spring-boot-autoconfigure` | Properties, injectable builder, named clients, advice discovery, Spring Cache adapter | client, Spring Boot |
| `reqhelme-spring-boot-starter` | One dependency for Spring Boot apps | autoconfigure, jackson, micrometer |
| `reqhelme-dashboard` | Read-only diagnostics page and JSON API (Spring MVC or WebFlux) | autoconfigure |

```mermaid
graph TD
  core[reqhelme-core]
  client[reqhelme-client] --> core
  jackson[reqhelme-jackson] --> client
  micrometer[reqhelme-micrometer] --> client
  test[reqhelme-test] --> client
  openapi[reqhelme-openapi] --> test
  openapi --> jackson
  r4j[reqhelme-resilience4j] --> client
  okhttp[reqhelme-transport-okhttp] --> client
  auto[reqhelme-spring-boot-autoconfigure] --> client
  auto -.optional.-> jackson
  auto -.optional.-> micrometer
  starter[reqhelme-spring-boot-starter] --> auto
  starter --> jackson
  starter --> micrometer
  dash[reqhelme-dashboard] --> auto
```

### Architecture

```mermaid
flowchart LR
  A[terminal call\nbody / toEntity / exchange] --> B[ExecutionContext\ndeadline + cancellation]
  B --> C[Admission\nclient/group + global limiter]
  C --> D[Prepare\nURI, headers, cookies, scope]
  D --> E[Serialize body]
  E --> F[Initializers]
  F --> G[Interceptors]
  G --> H[Auth]
  H --> I[Cache / dedup]
  I --> J[Hedging]
  J --> K[Attempts\nretry, breaker, rate limit]
  K --> L[Redirects]
  L --> M[Origin limit]
  M --> N[Transport]
  N --> O[Status handlers]
  O --> P[Convert body]
  P --> Q[Exception mapping\nfallbacks]
  Q --> R[Observers\nlogs, metrics, dashboard]
```

### Public API and SPI boundaries

- **Public API:** everything in `io.github.reqhelme.core` and its sub-packages, and in
  `io.github.reqhelme.client` and its sub-packages except `...client.internal`, plus the optional
  modules' packages.
- **Not public:** `io.github.reqhelme.client.internal`. It can change in any release.
- **Stable extension contracts (SPIs):** `HttpTransport`, `BodyConverter`, `BodyConverterProvider`,
  `ClientInterceptor`, `ClientRequestInitializer`, `AuthProvider`, `TokenSource`, `ResponseCache`,
  `RequestObserver`, `LifecycleListener`, `ContextPropagator`, `ExceptionMapper`,
  `ResponseErrorHandler`, `ApiVersionInserter`, `UriBuilderFactory`, `ResourceGroupResolver`.
  See [extension development](#18-extension-development).

### Thread safety

The design is a "hybrid" model:

| Object | Guarantee |
|---|---|
| `ReqHelmeClient` | Immutable, thread-safe; share one instance |
| `ReqHelmeClient.Builder` | Immutable: every method returns a new builder, so a builder can be shared and reused (Spring injects one) |
| `RequestTemplate` | Immutable, thread-safe; each verb call starts an independent request |
| Request specs (`get()`, `post()`, ...) | Single-use, **not** thread-safe; use on one thread and call one terminal method |
| Policies (`RetryPolicy`, `CircuitBreakerPolicy`, ...) | Immutable records |
| `ExecutionContext` | Per request; phases are written by the executing thread only |
| `EventStream` | One reading thread; `close()` from any thread |
| `OrderedExecutor`, `LoadBalancer`, `ShadowTraffic`, `RemoteOperation`, `CertificateReloader` | Thread-safe |

Request bodies are the caller's objects. Do not mutate a body object while its request runs.

```java
// Safe: one client, many threads
ReqHelmeClient client = ReqHelmeClient.create(url);
executor.submit(() -> client.get().uri("/a").retrieve().body(A.class));

// Unsafe: a spec shared between threads
var spec = client.get().uri("/a");            // do not hand this to other threads
```

### Resource ownership

| Resource | Owner | Closed when |
|---|---|---|
| Connection pool of the default transport | Shared registry, reference-counted per configuration | the last client using it closes |
| Transport passed to `builder.transport(...)` | You | never by ReqHelme |
| Executor passed to `builder.executor(...)` | You | never by ReqHelme |
| Default async executor | ReqHelme (a virtual thread per task) | – |
| Deadline timer | One shared daemon thread (`reqhelme-deadline-*`) | JVM exit |
| Response from `exchange(fn, false)` or an `EventStream` | You | you call `close()` |

ReqHelme never uses the common `ForkJoinPool`.

---

## 2. The HTTP client

### Creating clients

```java
ReqHelmeClient a = ReqHelmeClient.create();                       // no base URL
ReqHelmeClient b = ReqHelmeClient.create("https://api.example.com");
ReqHelmeClient c = ReqHelmeClient.builder()
        .name("orders")                                           // used in logs, metrics, handlers
        .baseUrl("https://orders.internal")
        .timeout(Duration.ofSeconds(5))
        .build();
ReqHelmeClient d = c.mutate().timeout(Duration.ofSeconds(1)).build();   // a new client from c's settings
```

`close()` releases the client's connection pool reference. Requests started after `close()` fail.

### Builder reference

| Method | Default | Notes |
|---|---|---|
| `name(String)` | none | Client name for logs, metrics, the dashboard and client-scoped exception handlers |
| `baseUrl(String / URI)` | none | Base for relative URIs |
| `defaultUriVariables(Map)` | none | |
| `uriBuilderFactory(UriBuilderFactory)` | encoding factory | |
| `defaultHeader(name, values...)`, `defaultHeaders(consumer)` | none | |
| `defaultCookie(name, values...)`, `defaultCookies(consumer)` | none | |
| `defaultApiVersion(Object)`, `apiVersionInserter(ApiVersionInserter)` | none | [API versioning](#api-versioning) |
| `defaultRequest(Consumer<RequestHeadersSpec<?>>)` | none | Runs for every request before your own settings |
| `defaultStatusHandler(predicate, handler)` | none | [Status handlers](#status-handlers) |
| `requestInterceptor(...)`, `requestInterceptors(consumer)` | none | |
| `requestInitializer(...)`, `requestInitializers(consumer)` | none | |
| `converters(consumer)`, `requestConverter(...)`, `responseConverter(...)` | discovered | |
| `discoverConverters(boolean)` | `true` | `ServiceLoader` discovery of `BodyConverterProvider` |
| `bufferContent(BiPredicate<URI, HttpMethod>)` | none | Buffer matching responses fully so they can be read more than once |
| `transport(HttpTransport)` | JDK `HttpClient` | Not closed by ReqHelme |
| `timeout(Duration)` | 30 s | Total deadline per request |
| `connectTimeout(Duration)` | 5 s | |
| `readInactivityTimeout(Duration)` | 15 s | Maximum gap between body chunks |
| `ssl(UnaryOperator<TlsSettings>)`, `sslContext(SSLContext)` | JDK defaults, verification on | [TLS](#tls-proxies-and-certificates) |
| `proxy(ProxySettings)` | JVM proxy settings | |
| `http2(boolean)` | `true` (HTTP/2 with HTTP/1.1 fallback) | HTTPS only; plain `http://` always uses HTTP/1.1 |
| `maxResponseBodySize(long)` | unlimited | Larger bodies fail with `ResponseTooLargeException` |
| `transportOptions(TransportOptions)` | | All transport settings at once |
| `redirects(RedirectPolicy)` | `RedirectPolicy.NONE` | |
| `maxConcurrentRequests(int)` | 100 | |
| `maxQueuedRequests(int)` | 1000 | 0 = reject immediately when full |
| `maxConcurrentRequestsPerOrigin(int)` | off | |
| `adaptiveConcurrency(AdaptiveConcurrencyPolicy)` | off | |
| `globalLimiter(ConcurrencyLimiter)` | shared: 500 concurrent / 5000 queued | Limits all clients together |
| `executor(Executor)` | virtual thread per task | For async requests |
| `resourceGroup(ResourceGroup)`, `resourceGroupResolver(...)` | none | |
| `contextPropagator(ContextPropagator)` | none | |
| `retry()`, `retry(RetryPolicy)` | off | |
| `circuitBreaker()`, `circuitBreaker(CircuitBreakerPolicy)` | off | |
| `rateLimit(RateLimitPolicy)` | off | |
| `hedging(HedgePolicy)` | off | |
| `auth(AuthProvider)`, `auth(AuthProvider, String... hosts)` | none | Credentials only to the base URL's host, or the listed hosts |
| `responseCache(ResponseCache)` | in-memory LRU per client | |
| `exceptionHandler(type, mapper)`, `exceptionHandlers(ExceptionHandlers)` | none | |
| `observer(RequestObserver)`, `lifecycleListener(LifecycleListener)` | none | |
| `logging()`, `logging(LoggingOptions)` | off | |
| `clock(MonotonicClock)` | system | For tests |
| `apply(Function<Builder, Builder>)` | | Reusable customizations, e.g. `ReqHelmeJackson.jsonMapper(m)` |
| `build()` | | |

### Request specification reference

Start a request with `get()`, `head()`, `delete()`, `options()`, `post()`, `put()`, `patch()` or
`method(HttpMethod)`. Then set the URI, optional settings and finally one **terminal** call.

| Method | Effect |
|---|---|
| `uri(...)` | [URIs](#uris-headers-cookies-attributes) |
| `header`, `headers`, `removeHeader`, `accept`, `acceptCharset`, `ifModifiedSince`, `ifNoneMatch` | Headers |
| `cookie`, `cookies` | Cookies |
| `attribute`, `attributes` | Request attributes for interceptors and handlers; not sent |
| `apiVersion(Object)` | Version for this request |
| `timeout(Duration)` | Total deadline for this request |
| `executor(Executor)` | Executor for this async request |
| `resourceGroup(String)` | Run in a named group |
| `priority(RequestPriority)` | Local admission priority |
| `auth(AuthProvider)`, `noAuth()` | Override or switch off the client's auth |
| `retry(RetryPolicy)` | Override the client's retry policy |
| `idempotent()`, `idempotencyKey(String)` | Declare replay safety |
| `hedge(HedgePolicy)`, `noHedge()` | Hedging for this request |
| `cache(Duration)`, `cacheFallback(Duration[, triggers])`, `cachePartition(String)`, `deduplicate()` | GET only |
| `recoveryBudget(Duration)` | Reserve part of the deadline for a fallback |
| `logging()`, `logging(LoggingOptions)` | Log this request |
| `converter`, `responseConverter`, (body specs) `requestConverter`, `hint(key, value)` | Conversion |
| `exceptionHandler(type, mapper)` | Request-scoped exception mapping |
| Body specs: `body(Object)`, `body(T, TypeRef<T>)`, `body(StreamingBody)`, `contentType`, `contentLength` | [Bodies](#bodies-and-content-types) |
| **Terminal:** `retrieve()` then a response method; `exchange(fn[, close])`, `exchangeForRequiredValue(...)`, `exchangeAsync(fn)` | Starts execution |

> Settings methods only record values. Nothing is sent and the deadline does not start until a
> terminal response method (`body`, `toEntity`, `bodyAsync`, `exchange`, ...) is called.

### Response reference

`retrieve()` returns a `ResponseSpec`:

| Method | Returns | Notes |
|---|---|---|
| `onStatus(predicate, handler)` | `ResponseSpec` | Request-level status handler, checked before client defaults |
| `acceptStatus(int...)` | `ResponseSpec` | Treat these statuses as normal answers, e.g. `acceptStatus(404)` |
| `hint(key, value)` | `ResponseSpec` | Conversion hint |
| `body(Class / TypeRef)` | `T` or `null` | |
| `requiredBody(...)` | `T` | Throws if there is no body |
| `toEntity(...)`, `toBodilessEntity()` | `ResponseEntity` | Status, headers, body |
| `bodyAsync`, `toEntityAsync`, `toBodilessEntityAsync` | `CompletableFuture` | Cancelling the future cancels the request |
| `bodyOrElse(type, fallback)`, `bodyOrDefault(type, value)`, `bodyAsyncOrElse` | `T` | [Fallbacks](#fallbacks) |
| `toResult(...)`, `toResultAsync(...)` | `RequestResult<T>` | Never throws for request failures |

`exchange((request, response) -> ...)` gives raw access: the status is not checked and no handlers
run. The response is closed after the function returns. With `exchange(fn, false)` the caller owns
the response (and its admission permit) until it is closed. `exchangeAsync(fn)` runs the exchange
asynchronously.

`ResponseEntity<T>` is a record: `status()`, `headers()`, `body()`, `hasBody()`.

### URIs, headers, cookies, attributes

```java
client.get().uri("/customers/{id}", 7);                               // positional variables
client.get().uri("/customers/{id}", Map.of("id", 7));                 // named variables
client.get().uri(b -> b.path("/search").queryParam("q", "a b").build());
client.get().uri("/search", b -> b.queryParam("page", 2).build());    // template plus builder
client.get().uri(URI.create("https://other.example.com/x"));          // absolute: base URL ignored
```

Variables in the path and in query parameters are strictly encoded, so `/` and `?` inside values
cannot change the URL structure. The URI template (`/customers/{id}`) is kept for logs, metrics,
the dashboard and endpoint-scoped exception handlers. The expanded URI is not used there, which
keeps metric cardinality low.

Header precedence, from lowest to highest: client default headers, [request scope](#orchestration)
headers, request headers. `removeHeader` removes a default.

### API versioning

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .baseUrl(url)
        .apiVersionInserter(ApiVersionInserter.header("API-Version"))   // or queryParam, pathSegment(i), mediaTypeParameter
        .defaultApiVersion("2")
        .build();
client.get().uri("/orders").apiVersion("3").retrieve().body(Orders.class);
```

### Bodies and content types

| Body | How it is sent |
|---|---|
| Any object | Converted by the first matching converter for the content type (JSON by default with Jackson) |
| `String`, `byte[]` | As is |
| `FormData` | `application/x-www-form-urlencoded` |
| `MultipartData` | `multipart/form-data`; file parts are streamed from disk |
| `StreamingBody` (`out -> ...`) | Streamed; **not repeatable**, so it is never resent by retries or hedging |
| `body(value, TypeRef)` | Generic types keep their type for serialization |

```java
client.post().uri("/files").body(MultipartData.create()
        .file("file", Path.of("report.pdf"), MediaType.APPLICATION_OCTET_STREAM)
        .part("description", "Q3"));
client.post().uri("/login").body(FormData.of("user", "a").add("password", secret));
```

### Conversion and Jackson

Converters implement `BodyConverter` (`canRead`, `canWrite`, `read`, `write`,
`supportedMediaTypes`). Built in: `String`, `byte[]`, forms and multipart. `reqhelme-jackson`
adds JSON through `ServiceLoader` (`BodyConverterProvider`).

```java
JsonMapper mapper = JsonMapper.builder().addModule(myModule).build();
ReqHelmeClient client = ReqHelmeClient.builder()
        .apply(ReqHelmeJackson.jsonMapper(mapper))              // both directions
        // .apply(ReqHelmeJackson.requestJsonMapper(writeMapper))
        // .apply(ReqHelmeJackson.responseJsonMapper(readMapper))
        .build();
```

In Spring Boot the application's `JsonMapper` bean is used automatically. For one client,
`reqhelme.clients.<name>.json-mapper: <beanName>` selects another bean. Per request:
`.converter(c)`, `.responseConverter(c)`, `.requestConverter(c)` and `.hint(key, value)`
(available to converters as `ConversionHints`).

Conversion runs inside the deadline. A failure raises `ConversionException`, which keeps the
original cause.

### Interceptors and initializers

```java
ClientInterceptor timing = (request, chain) -> {
    long start = System.nanoTime();
    ClientResponse response = chain.proceed(request);
    log.debug("{} took {} ms", request.uri(), (System.nanoTime() - start) / 1_000_000);
    return response;
};
ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(timing).build();
```

- **Initializers** (`ClientRequestInitializer`) adjust the request once, after serialization and
  before interceptors.
- **Interceptors** wrap the call in registration order. They run once per logical request:
  retries, redirects and hedging happen inside the chain after the last interceptor.
- Authentication is applied after interceptors, against the final target host.
- `request.mutate()` returns a builder for a modified request.

### Status handlers

`retrieve()` throws `HttpClientErrorException` (4xx), `HttpServerErrorException` (5xx) or
`UnknownHttpStatusException` (unknown series). Each keeps the status, the redacted headers and up
to 64 KiB of the body (`getResponseBodyAsString()`, `getResponseBodyAs(Type)`). Handlers replace
this behavior:

```java
builder.defaultStatusHandler(HttpStatus::is4xxClientError, (request, response) -> {
    throw new BadRequestException(new String(response.body().readNBytes(1024)));
});
client.get().uri("/x").retrieve().onStatus(s -> s.value() == 409, (req, res) -> { throw new Conflict(); });
```

Request handlers are checked first, then client defaults. The first match wins.

### Redirects

Off by default (`RedirectPolicy.NONE`). `RedirectPolicy.standard()` follows up to 5 redirects for
safe methods, also to other origins, and never from https to http. On a cross-origin hop it drops
`Authorization`, `Cookie` and `Proxy-Authorization`, and the client's auth is only reapplied if the
new host is allowed. `sameOrigin()` never leaves the origin. Further options: `maxRedirects(n)`,
`allowHttpsToHttp(boolean)` (default false), `followUnsafeMethods(boolean)` (POST and similar are
not followed by default) and `sensitiveHeaders(...)`.

### Request templates

```java
RequestTemplate base = client.template()
        .header("X-Tenant", tenant)
        .timeout(Duration.ofSeconds(2))
        .retry(RetryPolicy.defaults())
        .customize(spec -> spec.attribute("feature", "checkout"));

base.get().uri("/cart").retrieve().body(Cart.class);
```

Every template method returns a new template, so templates are safe to share. Available settings:
`header`, `removeHeader`, `accept`, `cookie`, `attribute`, `apiVersion`, `timeout`, `executor`,
`resourceGroup`, `logging`, `retry`, `auth`, `cachePartition`, `recoveryBudget`, converters,
`exceptionHandler` and `customize`.

---

## 3. Execution

### Request lifecycle

```mermaid
sequenceDiagram
  participant App
  participant Ctx as ExecutionContext
  participant Adm as Admission
  participant Pipe as Pipeline
  participant T as Transport
  App->>Ctx: terminal call (deadline starts)
  Ctx->>Adm: acquire client/group + global permit
  Adm-->>Ctx: permit (or wait until deadline / reject)
  Ctx->>Pipe: prepare, serialize, initializers, interceptors
  Pipe->>T: send attempt (auth, retries, redirects inside)
  T-->>Pipe: response headers
  Pipe->>Pipe: status handlers, read and convert body
  Pipe-->>App: value or mapped exception
  Note over Ctx: watchdog cancels at the deadline; observers get one summary
```

Phases (`ExecutionPhase`): `QUEUED` (async only), `ADMISSION`, `PREPARE`, `SERIALIZE`,
`AWAIT_RESPONSE`, `READ_BODY`, `COMPLETED`. Each request records the time spent in each phase.

### Deadlines and timeouts

| Limit | Default | Covers |
|---|---|---|
| Total `timeout` | 30 s | Everything from the terminal call to the converted result: queueing, admission, auth (token fetch included), serialization, all attempts and backoffs, redirects, reading and converting the body |
| `connectTimeout` | 5 s | TCP plus TLS of one connection (capped by what is left) |
| `readInactivityTimeout` | 15 s | Longest silence between body chunks |
| `RetryPolicy.attemptTimeout` | none | Wait for one attempt's response headers |
| Stream limits | 30 s / 60 s | [Streaming](#streaming) |

- An **independent watchdog** (one shared daemon thread) cancels the request at the deadline even
  if your thread is stuck. Transport calls are aborted, and blocked body reads end.
- Expired work never starts another attempt, poll or step.
- A trickling body that keeps the read-inactivity timer happy still ends at the total deadline.
- Inner scopes can only **shorten** a deadline. This applies to a request inside a
  [`RequestScope`](#orchestration), a parallel step, or a retry's attempt timeout.
- Only monotonic time (`System.nanoTime`) is used.

What cannot be bounded: your own code inside interceptors, converters or callbacks that ignores
interruption, DNS resolution inside the JDK, and GC pauses. ReqHelme still completes the caller at
the deadline (async) or as soon as control returns (sync), and reports the timeout.

On expiry: `ReqHelmeTimeoutException` with `getKind()` (`TOTAL`, `CONNECT`, `READ_INACTIVITY`,
`ATTEMPT`, `ADMISSION_QUEUE`, `EXECUTOR_QUEUE`, `STREAM_FIRST_EVENT`, `STREAM_IDLE`),
`getLimit()`, `getElapsed()`, `getPhase()` and `getRemoteOutcome()`.

### Execution: sync, async and cancellation

- **Sync** calls run on the caller's thread.
- **Async** calls (`bodyAsync`, ...) run on a new virtual thread by default, or on
  `builder.executor(...)` / `.executor(...)` if set. The deadline starts at submission, so queue
  time counts.
- **Cancellation:** `future.cancel(true)` cancels the request with reason `CALLER`. Transport
  calls, retries' backoffs, body reads and child work stop. Fallbacks are not run for caller
  cancellation. Interrupting a sync caller cancels with reason `INTERRUPTED`.
- Cancellation stops local work only; it does not undo anything the server already did. That is
  why exceptions carry `getRemoteOutcome()`.

### Context propagation

```java
builder.contextPropagator(ContextPropagator.ofMap(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear))
       .contextPropagator(ContextPropagator.threadLocal(TENANT));
```

Context is captured when an async request is submitted and restored around the work on the worker
thread, then removed. Previous values are restored afterwards. `Parallel`, `OrderedExecutor` and
`Sequence.executeAsync(timeout, executor, propagators)` accept propagators as well. A failing propagator never stops the others from being restored.

### Header providers

A `HeaderProvider` adds headers to each request from wherever your application keeps request
information: MDC, a `ThreadLocal`, a `ScopedValue`, servlet request attributes or your own context
object. ReqHelme does not depend on any of them.

```java
HeaderProvider correlation = (destination, headers) -> {
    headers.accept("X-Correlation-Id", MDC.get("correlationId"));
    headers.accept("X-Tenant-Id", TenantContext.currentId());
};

ReqHelmeClient internal = ReqHelmeClient.builder()
        .contextPropagator(ContextPropagator.ofMap(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear))
        .headerProvider(correlation, "*.internal.example.com")   // only these destinations
        .build();
```

- One provider instance can be shared by any number of clients; it must be thread-safe.
- It runs once per request (retries reuse the result) on the thread that executes the request. For
  async requests, register a context propagator so the provider sees the caller's context.
- Host patterns restrict where headers go; without patterns, every destination gets them.
- `null` values are skipped. Credential headers (`Authorization`, `Proxy-Authorization`, `Cookie`)
  are rejected, so request context is never turned into credentials by accident; use `auth(...)`.
- With Spring, reference provider beans per client: `reqhelme.clients.<name>.header-providers`.

### Outcomes and results

Each request ends with a caller outcome (`RequestSummary.Outcome`): `SUCCESS`, `HTTP_ERROR`,
`TIMEOUT`, `CANCELLED`, `REJECTED`, `FAILED` or `RECOVERED` (a fallback answered). It also gets a
remote outcome (`RemoteOutcome`):

| Remote outcome | Meaning |
|---|---|
| `NOT_SENT` | Definitely not handed to the network; safe to retry |
| `SUCCESS` / `FAILED` | The server answered |
| `ACCEPTED` / `PENDING` | Accepted for later processing / still in progress |
| `UNKNOWN` | May or may not have been processed: reconcile before resending |
| `CANCELLED` | Cancelled locally |

`toResult(Type)` returns a `RequestResult<T>` (`body`, `status`, `headers`, `failure`, request id,
timings) and never throws for request failures: `isSuccess()`, `bodyIfPresent()`, `orElseThrow()`.

---

## Exception handling

All failures are `ReqHelmeException`s (unchecked) carrying `getRequestId()`, `getPhase()` and
`getRemoteOutcome()`:

| Exception | When |
|---|---|
| `HttpClientErrorException`, `HttpServerErrorException`, `UnknownHttpStatusException` | Error status (subtypes of `HttpStatusException`) |
| `ReqHelmeTimeoutException` | A limit expired (`getKind()`) |
| `ReqHelmeCancelledException` | Cancelled (`getReason()`: `CALLER`, `DEADLINE`, `INTERRUPTED`, `SHUTDOWN`, `PARENT`) |
| `TransportException` | DNS, connect, TLS, I/O or protocol failure (`getKind()`) |
| `AdmissionRejectedException` | A limiter's queue was full |
| `ExecutorRejectedException` | The async executor refused the task |
| `ConversionException` | (De)serialization failed |
| `ResponseTooLargeException` | Body above `maxResponseBodySize` |
| `CircuitBreakerOpenException` | Breaker open; request not sent |
| `AuthenticationException` | Token acquisition failed |
| `ReqHelmeConfigurationException` | Invalid configuration |
| `RemoteOperationException`, `UnknownOutcomeException`, `ParallelFailureException`, `StreamFormatException` | Feature-specific; see their sections |

Messages never contain credentials, header values or query strings.

### Mapping failures to your exceptions

Handlers are scoped. **Resolution order: request → endpoint → client → host → global.** The first
scope with a matching handler wins. Within a scope, the handler for the closest superclass wins.

```java
// Global, client and host scopes
ExceptionHandlers handlers = ExceptionHandlers.builder()
        .global(ReqHelmeTimeoutException.class, e -> new UpstreamTimeout(e))
        .host("*.payments.example.com", HttpServerErrorException.class, e -> new PaymentsDown(e))
        .client("customers", HttpClientErrorException.class, (e, ctx) -> new CustomerApiError(ctx.uriTemplate(), e))
        .endpoint(HttpMethod.GET, "/customers/{id}", HttpClientErrorException.class, e -> new CustomerNotFound(e))
        .build();
ReqHelmeClient client = ReqHelmeClient.builder().exceptionHandlers(handlers).build();

// Client scope on the builder, request scope on the spec
builder.exceptionHandler(HttpClientErrorException.class, e -> new MyException(e));
client.get().uri("/x").exceptionHandler(ReqHelmeTimeoutException.class, e -> new Slow(e)).retrieve().body(X.class);
```

With Spring, annotate beans:

```java
@Component
@ReqHelmeAdvice(hosts = "api.partner.com")       // or clients = "customers", or nothing for global
public class PartnerErrors {
    @ReqHelmeExceptionHandler
    public RuntimeException onError(HttpStatusException e, RequestContext ctx) { ... }
}
```

Rules:
- A handler method takes `(E)` or `(E, RequestContext)` and returns the exception to throw. It may
  return the original. `@ReqHelmeAdvice` beans must not be proxied.
- Host patterns: `api.example.com`, `*.example.com`, or an origin (`https://api.example.com:8443`).
  An advice can't combine hosts and clients.
- Handlers registered for a supertype never receive `ReqHelmeCancelledException`. Register for it
  explicitly.
- Duplicate registrations for the same scope, selector and type are rejected: at startup for
  client and shared handlers, and as soon as a second request-level handler is added.
- Mapping happens after retries, circuit breaker, authentication replay and cached fallback, so a
  mapper never prevents them. Fallbacks such as `bodyOrElse` receive the mapped exception, whose
  cause is the original.
- `RequestContext` gives `requestId()`, `clientName()`, `method()`, `uri()`, `uriTemplate()`,
  `host()`, `phase()`, `elapsed()`, `remaining()`, `responseStatus()`, `attributes()` and
  `attempts()`. More than one attempt on a failure means retries were exhausted.

What a mapper can inspect:

| Failure | Exception | Useful details |
|---|---|---|
| HTTP status | `HttpClientErrorException`, `HttpServerErrorException`, `UnknownHttpStatusException` | `getStatus()`, `getResponseHeaders()`, `getResponseBodyAsString()`, `getResponseBodyAs(Type.class)` (body kept up to 64 KiB) |
| Timeout | `ReqHelmeTimeoutException` | `getKind()`, `getLimit()`, `getElapsed()`, `getRemoteOutcome()` (`NOT_SENT` or `UNKNOWN`) |
| Network | `TransportException` | `getKind()` (DNS, connect, TLS, I/O), `getRemoteOutcome()` |
| Body conversion | `ConversionException` | `getDirection()` (serialize or deserialize) |
| Token endpoint | `AuthenticationException` | `getTokenEndpointStatus()` (e.g. 400, 429), the failure as `getCause()` |
| Circuit breaker open | `CircuitBreakerOpenException` | `getBreakerName()` |
| Rate limit, admission | `RateLimitedException`, `AdmissionRejectedException` | `getLimiterName()` on admission rejections |

### Handlers from a shared library

A company library can ship `@ReqHelmeAdvice` beans for all its services. An application replaces a
library handler by declaring an advice with a higher precedence for the same scope and exception
type; handlers it does not redeclare stay in place:

```java
// In the shared library
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@ReqHelmeAdvice
public class CompanyErrors {
    @ReqHelmeExceptionHandler
    public RuntimeException http(HttpStatusException e, RequestContext ctx) { return CompanyException.from(e, ctx); }
}

// In one application
@Component
@Order(0)
@ReqHelmeAdvice
public class OrderServiceErrors {
    @ReqHelmeExceptionHandler
    public RuntimeException http(HttpStatusException e, RequestContext ctx) { return OrderException.from(e); }
}
```

Advice beans with the same order are combined, and a conflict between them fails at startup. In
plain Java the same is available as `libraryHandlers.overriddenBy(applicationHandlers)`.

---

## 5. Resources and admission

### Transport and connection pools

The default transport is the JDK `HttpClient`, one per distinct transport configuration (connect
timeout, TLS, proxy, HTTP/2). Clients with equal settings **share** a pool through a
reference-counted registry, and different TLS or proxy settings never share one. Pass your own
transport with `builder.transport(...)`: the OkHttp transport, a `MockHttp`, or your own
`HttpTransport`. The transport reports its features via `capabilities()` (`TransportCapabilities`:
active cancellation, HTTP/2, connect-phase timings, per-request connect timeout, write timeout).

### Resource groups

A resource group gives some requests their own limits, executor and (optionally) their own
connection pool:

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .resourceGroup(ResourceGroup.named("bulk")
                .maxConcurrentRequests(4).maxQueuedRequests(20)
                .executor(bulkExecutor)
                .connectTimeout(Duration.ofSeconds(10)))         // transport overrides give it its own pool
        .resourceGroupResolver((method, uri, attributes) -> uri.getPath().startsWith("/export") ? "bulk" : null)
        .build();
client.get().uri("/reports").resourceGroup("bulk").retrieve().body(byte[].class);
```

`sharedConnections()` keeps the client's pool while still isolating limits. An unknown group name
is a configuration error.

### Admission: concurrency, priority, adaptive limits

Every request takes a permit from its client (or group) limiter **and** from the global limiter
(500 concurrent, 5000 queued, shared by all clients in the JVM) before anything is prepared.
Waiting counts against the deadline. When a queue is full the request fails at once with
`AdmissionRejectedException`, so there are no unbounded queues.

- **Priority:** `.priority(RequestPriority.CRITICAL | HIGH | NORMAL | LOW)`. When permits are short,
  higher priority goes first, first-come first-served within a level. Every 500 ms of waiting
  counts as one level higher, so low priority is delayed but never starved. Priority is local
  only; the server never sees it.
- **Per-origin limit:** `maxConcurrentRequestsPerOrigin(n)` caps concurrent sends to one
  `scheme://host:port`, counting every physical send (retries, redirects, load-balanced
  endpoints). The permit is held until the response is closed. At most 1000 origins are tracked;
  beyond that they share one overflow limit.
- **Adaptive concurrency:** `adaptiveConcurrency(AdaptiveConcurrencyPolicy.defaults())` replaces the
  fixed client limit:
  - The limit starts at 20 and stays between 1 and 200.
  - It shrinks by 10 % on a timeout, a 429, a 503, or latency above 2 × the best recent latency,
    at most once per best-latency interval.
  - It grows by about 1 per round while at least half of it is in use.
  - Use `withLimits(min, initial, max)` to change the bounds.

### TLS, proxies and certificates

```java
builder.ssl(tls -> tls.trustStore(trustStore)
                      .keyStore(clientKeys, password)          // mutual TLS
                      .protocols("TLSv1.3")
                      .pins("sha256/AAAA..."));                // public key pinning
builder.proxy(ProxySettings.http("proxy.corp", 3128).credentials("user", secret));
```

- Certificate and host name verification are **on** by default. `verifyCertificates(false)` and
  `verifyHostname(false)` exist for controlled test environments; their use is logged as a
  warning.
- In Spring Boot: `reqhelme.clients.<name>.ssl.bundle: <spring.ssl bundle>`.
- **Certificate rotation without restart:**

```java
CertificateReloader certificates = CertificateReloader.builder()
        .keyStore(Path.of("/etc/certs/client.p12"), () -> password.toCharArray())
        .trustStore(Path.of("/etc/certs/ca.p12"), () -> trustPassword.toCharArray())
        .checkInterval(Duration.ofMinutes(1))
        .build();
builder.sslContext(certificates.sslContext());
```

Files are re-read when their modification time or size changes. Checks happen during handshakes
at most once per interval, or on `reload()`. A broken file keeps the previous material in use and
is reported by `lastError()`. Pooled connections keep their certificate until they close. Write
new files with an atomic move.

---

## 6. Resilience

All resilience features are **off by default** and run inside the total deadline.

### Retry

**Purpose:** recover from transient failures (connection resets, 502/503/504, 429).

**When not to use:** non-idempotent operations without an idempotency key. ReqHelme refuses to
replay those once they may have been sent.

```java
builder.retry();                                              // RetryPolicy.defaults()
builder.retry(RetryPolicy.defaults()
        .maxAttempts(4)
        .backoff(Duration.ofMillis(100), 2.0, Duration.ofSeconds(1))
        .jitter(0.3)
        .retryStatuses(429, 503)
        .honorRetryAfter(true, Duration.ofSeconds(10))
        .attemptTimeout(Duration.ofSeconds(2))
        .budget(0.1, 5));
client.get().uri("/x").retry(RetryPolicy.NONE).retrieve().body(X.class);   // off for one request
```

| `RetryPolicy` component | Default (`defaults()`) | Meaning |
|---|---|---|
| `maxAttempts` | 3 | Total attempts including the first |
| `initialBackoff`, `multiplier`, `maxBackoff` | 200 ms, ×2, 2 s | Delay between attempts |
| `jitter` | 0.5 | Random spread of each delay |
| `retryStatuses` | 429, 502, 503, 504 | Statuses that are retried |
| `honorRetryAfter`, `maxRetryAfter` | true, 30 s | Use the server's `Retry-After` |
| `attemptTimeout` | none | Max wait for one attempt's response headers |
| budget | 20 % of requests + 10/s | Retries per client; when exhausted, failures are returned instead |

**Rules that cannot be configured away:**
- A request that was provably not sent (connection refused, DNS, admission) may always be retried.
- One that may have reached the server is retried only if it is replay-safe: an idempotent
  method, an `Idempotency-Key` header (`.idempotencyKey(...)`), or `.idempotent()`.
- Non-repeatable bodies are never resent.
- The total deadline, caller cancellation and an open circuit breaker are never retried.
- A backoff that would not fit in the remaining deadline ends the retries.

YAML: `retry.enabled`, `retry.max-attempts`, `retry.initial-backoff`, `retry.max-backoff`.

```mermaid
sequenceDiagram
  participant P as Pipeline
  participant B as Breaker
  participant T as Transport
  loop until success, non-retryable, budget empty or deadline
    P->>B: permission?
    B-->>P: allowed
    P->>T: attempt n
    T-->>P: 503 / I/O error
    P->>P: replay-safe? budget? backoff fits deadline?
    P->>P: sleep(backoff or Retry-After)
  end
```

### Circuit breaker

```java
builder.circuitBreaker(CircuitBreakerPolicy.defaults()
        .failureRateThreshold(50)
        .slowCalls(Duration.ofSeconds(2), 80)
        .window(100, 20)
        .openDuration(Duration.ofSeconds(30))
        .halfOpenCalls(5)
        .scope(CircuitBreakerPolicy.Scope.ORIGIN));
```

| Setting | Default |
|---|---|
| failure rate threshold | 50 % |
| slow call rate threshold / duration | off |
| window size / minimum calls | 100 / 20 |
| open duration | 30 s |
| half-open trial calls | 5 |
| scope | `CLIENT` (one breaker per client) or `ORIGIN` (one per host) |

Failures: transport errors, timeouts and 5xx. While open, calls fail immediately with
`CircuitBreakerOpenException` (remote outcome `NOT_SENT`). YAML: `circuit-breaker.*`.

### Rate limiting

`builder.rateLimit(RateLimitPolicy.of(100, Duration.ofSeconds(1)))`. Requests over the rate wait for
a permit within their deadline; if none will be free in time they fail. YAML:
`rate-limit.permits` and `rate-limit.period` (both required).

### Fallbacks

```java
X x = client.get().uri("/x").retrieve().bodyOrElse(X.class, failure -> X.empty());
X y = client.get().uri("/x").retrieve().bodyOrDefault(X.class, X.empty());
X z = client.get().uri("/x").recoveryBudget(Duration.ofMillis(300)).retrieve()
        .bodyOrElse(X.class, failure -> backupClient.get().uri("/x").retrieve().body(X.class));
```

- The fallback receives the original (or mapped) failure. It is never called for caller
  cancellation or interruption.
- **Recovery budget:** without one, the fallback must be immediate: it may finish at most 10 ms
  after the deadline, otherwise its value is discarded and the original failure is thrown. With
  `recoveryBudget(d)`, the primary request gets `timeout − d` and the fallback may use `d`.
- If the fallback throws, its exception propagates with the original attached as suppressed.
- The outcome is `RECOVERED`, and the original failure stays visible in logs and summaries.

### Hedging

```java
builder.hedging(HedgePolicy.after(Duration.ofMillis(300)));       // client default
client.get().uri("/x").hedge(HedgePolicy.after(Duration.ofMillis(100)).withMaxHedges(2));
client.get().uri("/x").noHedge();
```

- If no response arrives after `delay`, the same request is sent again, up to `maxHedges` extra
  copies (default 1).
- The first copy to answer with anything other than 429 or 5xx wins, and the others are cancelled
  individually. If one copy fails while another is still running, the running one is awaited.
  A failed copy is not hedged again; retries inside each copy cover that.
- Only replay-safe requests with repeatable bodies are hedged. The client default silently skips
  others; an explicit `hedge(...)` on them throws `ReqHelmeConfigurationException`.
- A budget of `budgetRatio` (default 10 %) of requests, burst `maxTokens` 10, stops hedging from
  doubling load during an outage.
- YAML: `hedging.delay`, `hedging.max-hedges`.

### Resilience4j

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .requestInterceptor(Resilience4jInterceptor.builder()
                .rateLimiter(rateLimiterRegistry.rateLimiter("payments"))
                .bulkhead(bulkheadRegistry.bulkhead("payments"))
                .circuitBreaker(circuitBreakerRegistry.circuitBreaker("payments"))
                .failureStatus(HttpStatus::is5xxServerError)
                .build())
        .build();
```

- Applies an existing Resilience4j `RateLimiter`, `Bulkhead` and `CircuitBreaker`, in that order.
- Rejections are never sent and fail with Resilience4j's own exceptions (`RequestNotPermitted`,
  `BulkheadFullException`, `CallNotPermittedException`).
- Resilience4j's waits run outside ReqHelme's deadline control, so keep `timeoutDuration` and
  `maxWaitDuration` short (zero is safest).
- The bulkhead permit is released when response headers arrive.
- Use either these or the native breaker and rate limiter for the same concern, not both.

### Changing policies at runtime

`RuntimePolicies` lets you change a running client's timeout, retry, circuit breaker, rate limit and
concurrency limit, for example from a configuration service, an admin endpoint or a feature flag,
without rebuilding the client:

```java
RuntimePolicies policies = RuntimePolicies.create();
ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(url).runtimePolicies(policies).build();

policies.update(p -> p
        .timeout(Duration.ofSeconds(2))
        .retry(RetryPolicy.defaults().maxAttempts(2))       // RetryPolicy.NONE turns retries off
        .rateLimit(RateLimitPolicy.of(20, Duration.ofSeconds(1)))
        .maxConcurrentRequests(20));
policies.update(p -> p.noCircuitBreaker());
policies.reset();                                          // back to the client's own settings

policies.addListener((previous, current) -> audit.log("policies v" + current.version(), current));
```

- An update is validated completely and published as one immutable snapshot; a request never sees
  half of an update, and an invalid update publishes nothing.
- A request reads the timeout when it starts and the retry, breaker and rate limit when it is sent.
  Settings on a single request (`.timeout(...)`, `.retry(...)`) still take precedence.
- A new circuit breaker or rate limit starts with fresh state. A lower concurrency limit lets running
  requests finish; a higher one admits waiting requests right away. With adaptive concurrency, the
  controller continues from the new limit. Resource groups keep their own limits.
- One `RuntimePolicies` can drive several clients; each keeps its own breaker and limiter state.
- Listeners receive the previous and the new snapshot of every change, for audit logs and metrics.
- With Spring, declare a `RuntimePolicies` bean and reference it per client:
  `reqhelme.clients.<name>.runtime-policies: paymentPolicies`.

---

## Authentication

```java
builder.auth(Auth.bearer("token"));                       // or Auth.bearer(() -> currentToken())
builder.auth(Auth.basic("user", password));
builder.auth(Auth.apiKey("X-Api-Key", key));
builder.auth(Auth.tokens(tokenSource), "api.example.com", "*.files.example.com");
client.get().uri("/public").noAuth();                     // per request
client.get().uri("/other").auth(otherProvider);
```

**Host scoping:** credentials are applied only when the target host is allowed. By default that
is the host of the client's base URL; otherwise it is the hosts passed to `auth(provider, hosts...)`.
Auth runs after interceptors and on every redirect hop, so a redirect to another origin never
carries credentials. Headers you set yourself (`Authorization`, `Cookie`, `Proxy-Authorization`)
are removed on cross-origin redirects.

### Token caching and renewal

`Auth.tokens(TokenSource[, TokenCacheOptions])` returns a `TokenCache` that:
- fetches a token on first use and shares one fetch among concurrent callers (single flight);
- renews it `refreshBefore` (30 s) before expiry, in the background while the old one is still
  valid;
- allows for `clockSkew` (5 s);
- bounds each fetch by `fetchTimeout` (10 s) **and** the waiting request's deadline;
- backs off `failureBackoff` (1 s) after a failed fetch, so failures don't cause a stampede;
- handles a rejected token (by default a `401`) as configured, see below.

`TokenCacheOptions.defaults().header("X-Auth", "Token ")` changes where the token goes.

#### When the API rejects the token

A token can stop working before its expiry (revoked, rotated keys, server restart). What happens
when the API answers a request with a rejected-token status is up to you:

| `RejectedTokenPolicy` | Effect |
|---|---|
| `REFRESH_AND_RETRY` (default) | The rejected token is dropped, a new one is fetched and the request is replayed once. Only requests whose body can be sent again are replayed, and only within the deadline; others fail with the server's error, and the next request uses the new token. |
| `REFRESH` | The rejected token is dropped and a new one is fetched in the background. The request fails with the server's error (`HttpClientErrorException`, e.g. 401); the next request uses the new token. |
| `FAIL` | The token stays cached until it expires, and the request fails with the server's error. |

By default only `401 Unauthorized` means "token rejected". APIs that answer an expired or revoked
token with `403 Forbidden` can add it:

```java
TokenCacheOptions options = TokenCacheOptions.defaults()
        .onRejectedToken(RejectedTokenPolicy.REFRESH)
        .rejectionStatuses(401, 403);
builder.auth(Auth.tokens(oauth2Source, options));
```

```yaml
reqhelme.clients.partner.auth.oauth2:
  on-rejected-token: refresh          # refresh-and-retry (default), refresh, fail
  rejected-token-statuses: [401, 403]
```

Only the token version that was rejected is dropped: if another request already fetched a newer
token, it is kept. Only 4xx statuses are allowed. Providers other than token caches (`bearer`,
`basic`, `apiKey`) never refresh; implement `AuthProvider.isRejection` and `onUnauthorized` to do
your own.

### Token sources

```java
TokenSource oauth = OAuth2ClientCredentials.builder(URI.create("https://login.example.com/oauth/token"))
        .clientId("svc")
        .clientSecret(() -> vault.read("svc-secret"))    // read on each fetch
        .scope("orders.read", "orders.write")
        .audience("https://api.example.com")
        .clientAuthentication(OAuth2ClientCredentials.ClientAuthentication.BASIC_HEADER)
        .build();

TokenSource legacy = JsonTokenEndpoint.builder(URI.create("https://legacy.example.com/login"))
        .formField("user", "svc")
        .formField("password", () -> vault.read("legacy"))
        .accessTokenPath("data.session.token")
        .expiresIn("data.ttlMs", ChronoUnit.MILLIS)
        .build();
```

Custom sources implement `TokenSource.fetch(Deadline)` (and optionally `refresh(current, deadline)`)
and return an `AccessToken(value, expiresIn, refreshToken)`. Token endpoint responses are capped at
64 KiB. Error bodies, secrets and tokens never appear in exceptions or logs. Failures raise
`AuthenticationException`.

YAML (per client only; credentials are rejected in `reqhelme.defaults`):
`auth.bearer-token`, `auth.basic.username|password`,
`auth.oauth2.token-uri|client-id|client-secret|scopes|audience|on-rejected-token|rejected-token-statuses`,
`auth.provider` (an
`AuthProvider` bean name) and `auth.hosts`.

### Sharing tokens between instances

By default each application instance fetches and caches its own token. With many instances, or a
token endpoint with strict rate limits, they can share one token through a store you already run
(Redis, Hazelcast, a database):

```java
SharedTokenStore store = new SpringCacheTokenStore(cacheManager.getCache("tokens"));   // or your own
AuthProvider auth = Auth.sharedTokens(oauth2Source, store, "orders-client");
```

```yaml
reqhelme.clients.orders.auth.oauth2:
  token-uri: https://login.example.com/oauth/token
  client-id: ${ORDERS_CLIENT_ID}
  client-secret: ${ORDERS_CLIENT_SECRET}
  shared-cache: tokens            # a cache of the application's unique CacheManager
```

- A stored token is used while more than twice `refreshBefore` (60 s by default) of its lifetime
  remains; otherwise the instance fetches a new one and stores it for the others.
- A rejected token is removed from the store (only if no newer token replaced it) before
  the request is replayed.
- Only the access token and its expiry are stored, never refresh tokens or client secrets. The
  default key is a SHA-256 hash of token URI, client id, scopes and audience
  (`auth.oauth2.shared-cache-key` overrides it).
- Instances that fetch at the same moment may each get a token; there is no cross-instance lock.
- Store failures count as a miss, so an unavailable store never breaks requests.
- Tokens are bearer credentials: restrict and, where possible, encrypt the store.

### HMAC request signing

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .requestInterceptor(HmacRequestSigner.builder("key-1", () -> keyBytes)
                .hosts("api.partner.com")
                .build())                    // register last
        .build();
```

For each request to a listed host it adds:
- an RFC 9530 `Content-Digest` of the exact body;
- `X-Signature-Timestamp`, the epoch seconds;
- `X-Signature: keyId="..",algorithm="hmac-sha256",signature=".."`.

The HMAC covers method, path with query, host, timestamp and digest. Replace the signed string
with `canonicalString(fn)`, and the header names with `timestampHeader` and `signatureHeader`.
Streaming bodies are refused unless `allowUnsignedStreamingBodies()` is set. The key is read per
request, and only a copy of it is wiped.

### Spring Security

Spring Security is never a dependency of ReqHelme (the build bans it). Integration with Spring
Security's `OAuth2AuthorizedClientManager` is deferred. Use `Auth.tokens(...)` or a custom
`AuthProvider` for now.

---

## Caching, cached fallback and revalidation

GET only, opt-in per request. Nothing is cached unless you ask.

| Mode | Call | Behavior |
|---|---|---|
| Cache first | `.cache(ttl)` | A stored 200 younger than `min(ttl, max-age)` is returned without a network call (source `CACHE`). A stale entry with an ETag or Last-Modified is **revalidated**: a `304` refreshes it (source `REVALIDATED`) |
| Network first with fallback | `.cacheFallback(maxAge[, triggers])` | Always calls the server and stores 200s. On a trigger (default: timeouts), the newest stored response younger than `maxAge` is returned (outcome `RECOVERED`, source `CACHE_FALLBACK`) |
| Deduplication | `.deduplicate()` | Identical concurrent GETs share one call |
| Partition | `.cachePartition("tenant-42")` | Separates entries for data the request headers don't show |

Triggers (`CacheFallbackTrigger`): `TIMEOUT`, `CONNECTION_FAILURE`, `GATEWAY_ERROR` (502/503/504),
`CIRCUIT_OPEN`. Caller cancellation is never recovered.

**Rules:**
- Only 200 responses are stored, never fallbacks or failures.
- Serving an entry never makes it younger. Only a successful revalidation restarts its age.
- `no-store` and `Vary: *` responses are not stored. `no-cache` responses are stored for fallback
  only. Shared caches skip `private` responses.
- Keys contain the method, normalized URI, partition, the client's auth provider, a hash of any
  credential headers, `Accept`, and `Vary` header values. Different users never share entries.
- At the deadline only an already-stored local entry is used; a slow remote cache is never
  awaited.
- Requests you made conditional yourself (`ifNoneMatch`, `ifModifiedSince`) are not revalidated
  by ReqHelme.

**Storage:** each client has an in-memory LRU (1000 entries, 64 MiB total, 1 MiB per entry).
Replace it with `builder.responseCache(ResponseCache)`. In Spring Boot,
`reqhelme.cache.spring-cache=<cacheName>` stores entries in a Spring `Cache` (Caffeine, Redis,
...) as bytes via `CachedResponseCodec`. Set `reqhelme.cache.shared=true` for caches other
instances read.

**Deduplication** keeps each waiter's own deadline and cancellation. If the shared call fails, each
waiter gets the failure. Shared responses are buffered up to the buffer limit.

```mermaid
sequenceDiagram
  participant App
  participant C as Cache
  participant N as Network
  App->>C: GET /rates (cacheFallback 10m)
  App->>N: request (deadline 1s)
  N--xApp: timeout
  App->>C: entry younger than 10m?
  C-->>App: stored response (RECOVERED, original timeout kept)
```

---

## 9. Observability

### Logging

```java
builder.logging();                                        // table format, basic detail
builder.logging(LoggingOptions.defaults()
        .format(LogFormat.JSON)
        .detail(LoggingOptions.Detail.HEADERS)
        .slowThreshold(Duration.ofMillis(500))            // log successes only when slower
        .sampleSuccesses(0.1)                             // or log 10 % of fast successes
        .redactor(Redactor.defaults().withSensitiveHeaders("X-Internal"))
        .sink(line -> myLogger.info(line)));
client.get().uri("/x").logging().retrieve().body(X.class);   // just this request
```

| Format | Use |
|---|---|
| `TABLE` (default) | Multi-line, with a phase table and the slowest phase marked |
| `TREE` | Compact tree of phases |
| `COMPACT` | One line |
| `JSON` | One line of JSON for log pipelines |
| `PRETTY_JSON` | Indented JSON |

- Output goes to the System.Logger `io.github.reqhelme.http`: INFO for success, WARNING for
  failures. SLF4J and Log4j bridges pick it up.
- **Bodies are never logged.**
- Headers (detail `HEADERS`) are redacted: `Authorization`, `Proxy-Authorization`, `Cookie`,
  `Set-Cookie`, API key headers and any header whose name contains `token`, `secret`, `password`,
  `apikey`, `session` or `credential` are masked. You can add names, but never remove the
  built-in ones.
- Control characters are stripped (no log injection) and long values truncated. URIs are logged
  without query strings.
- Failures are always logged. Sampling and the slow threshold only skip fast successes.

### Request summaries and observers

Every completed request produces one `RequestSummary`:
- `requestId`, `clientName`, `resourceGroup`, `method`, the redacted `uri` and `uriTemplate`;
- `status`, `outcome`, `remoteOutcome`, `failure` (type and sanitized message);
- `startedAt`, `elapsed`, `phases`, `attempts`;
- `source` (`NETWORK`, `CACHE`, `CACHE_FALLBACK`, `REVALIDATED`);
- headers, only when an observer asks for them.

```java
builder.observer(summary -> metrics.record(summary.clientName(), summary.elapsed(), summary.outcome()));
```

Observers run after completion and must be fast. A throwing observer never affects the request.
Summaries with headers are built only if an observer's `wantsHeaders()` returns true.

### Metrics and tracing

With `reqhelme-micrometer`:

```java
builder.observer(MicrometerObserver.create(meterRegistry));                     // timer "reqhelme.client.requests"
builder.requestInterceptor(ObservationInterceptor.create(observationRegistry));  // observation "http.client.requests"
```

Tags are low-cardinality: `client`, `group`, `method`, `uri` (the template), `status`, `outcome`. The Spring Boot starter
wires the application's `ObservationRegistry` if present (metrics and tracing through its
handlers), otherwise a timer in the unique `MeterRegistry`.

### Lifecycle events

`builder.lifecycleListener(event -> ...)` receives `LifecycleEvent`s (`PHASE_STARTED`,
`PHASE_ENDED`, `SUCCEEDED`, `FAILED`) with the request id, phase, duration and failure. Listeners
run on the request's thread, so keep them cheap. With no listener, events cost nothing.

### Dashboard

`reqhelme-dashboard` serves a read-only page and JSON API inside your Spring MVC or WebFlux
application.

```yaml
reqhelme:
  dashboard:
    enabled: true                     # off by default
    path: /reqhelme                   # default
    max-retained-requests: 1000
    max-age: 24h
    success-sample-rate: 1.0          # share of successful requests kept in the list
```

| Endpoint | Content |
|---|---|
| `GET {path}` | HTML page (no external assets; polls every 5 s only while visible) |
| `GET {path}/api/overview` | Totals and per client/endpoint series: count, outcomes, p50/p95/p99/max, retries, cache hits, recovered |
| `GET {path}/api/requests?page=&size=&outcome=&client=` | Recent requests, newest first (max 200 per page) |
| `GET {path}/api/requests/{id}` | One request with its phase timeline |
| `GET {path}/api/config` | Effective client settings, credentials removed |

- **Security:** no login, no filters, no Spring Security integration, and no change to your
  security configuration. **Restrict the path at the network level.** A warning is logged at
  startup.
- Responses carry `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`, and the page
  has a strict CSP. All values are escaped.
- **Resources:** bounded retention (count and age), at most 200 series plus an "(other)" bucket,
  and fixed-bucket latency histograms. Recording is a small synchronized update per request.
  Under high traffic, old requests are dropped and counted (`dropped`) and statistics stay exact.
  With sampling, `sampledOut` is shown. The data covers this instance only.
- The application fails to start if one of its own endpoints is mapped under the dashboard path.

---

## Orchestration

### RequestScope

One deadline, one cancellation and shared headers/attributes for every request inside, on any
client:

```java
Invoice invoice = RequestScope.builder()
        .timeout(Duration.ofSeconds(3))
        .header("X-Tenant", tenant)
        .attribute("journey", "checkout")
        .call(() -> {
            Customer c = customers.get().uri("/customers/{id}", id).retrieve().body(Customer.class);
            return billing.get().uri("/invoices/{no}", c.invoiceNo()).retrieve().body(Invoice.class);
        });
```

- Requests get the earlier of their own deadline and the scope's. Nested scopes can only shorten.
- `RequestScope.current()` returns the active scope. `scope.cancel()` cancels its requests with
  reason `PARENT`. `scope.checkActive()` throws once it has expired.
- `scope.within(() -> ...)` runs code with the scope on another thread.
- Async requests capture the scope at submission.
- Scope headers cannot be credentials, because they would go to every host.
- Plain Java code is not interrupted at the deadline; call `checkActive()` between long steps.

### Sequence

```java
Sequence<Receipt> checkout = Sequence
        .start("customer", () -> customers.get().uri("/c/{id}", id).retrieve().body(Customer.class))
        .then("order", c -> orders.post().uri("/orders").body(newOrder(c)).retrieve().body(Order.class))
        .recover(HttpClientErrorException.class::isInstance, failure -> Order.rejected())
        .then("payment", o -> payments.post().uri("/pay").idempotencyKey(o.id()).body(o).retrieve().body(Receipt.class));

Receipt receipt = checkout.execute(Duration.ofSeconds(5));
CompletableFuture<Receipt> async = checkout.executeAsync(Duration.ofSeconds(5));
```

A sequence is an immutable, reusable definition. Each execution has one scope. No step starts
after the scope stops. Failures propagate unchanged unless a `recover` matches them, and timeouts
or cancellations of the sequence itself are never recovered. `describe()` lists the steps.

### Parallel

```java
Step<Customer> customer = Step.required("customer", () -> ...);
Step<List<Order>> orders = Step.optional("orders", () -> ...);

ParallelResult r = Parallel.builder()
        .timeout(Duration.ofSeconds(2))
        .failFast(true)                       // default
        .maxConcurrency(4)                    // default: all at once
        .contextPropagator(mdc)
        .run(customer, orders);

r.get(customer);                    // throws NoSuchElementException (cause = failure) if it did not succeed
r.find(orders);                     // Optional
r.status(orders);                   // SUCCEEDED, FAILED, CANCELLED, NOT_STARTED
r.elapsed();                        // wall time of the group
```

- Each step runs on its own virtual thread inside a child scope, so nested groups cannot starve or
  deadlock each other.
- A required failure with fail-fast cancels the group: other requests are aborted and their
  threads interrupted.
- The call never returns later than the group deadline. A step finishing after the group stopped
  counts as `CANCELLED`.
- If a required step does not succeed, `ParallelFailureException` is thrown. It carries the
  partial results (`getResult()`), the stopping failure as cause and the others as suppressed.

### OrderedExecutor

```java
OrderedExecutor ledger = OrderedExecutor.builder()
        .name("ledger")
        .maxKeys(10_000).maxQueuedPerKey(1_000).maxQueued(100_000)
        .queueTimeout(Duration.ofSeconds(30))
        .taskTimeout(Duration.ofSeconds(60))
        .failurePolicy(OrderedExecutor.FailurePolicy.CONTINUE)   // or HALT_KEY
        .build();

CompletableFuture<Entry> f = ledger.submit(accountId, () -> api.post().uri("/entries").body(e).retrieve().body(Entry.class));
```

- Tasks with the same key run one after another in **acceptance order**. Different keys run
  concurrently.
- Waiting tasks hold no thread. A key's state is removed when it is idle.
- Full queues reject with `AdmissionRejectedException`. Queue timeouts fail with
  `ReqHelmeTimeoutException(EXECUTOR_QUEUE)` without running the task.
- Cancelling the future removes a queued task or cancels a running one. `HALT_KEY` fails the
  tasks queued behind a failure.
- `close()` stops accepting tasks and lets queued ones run. `shutdownNow()` fails queued tasks
  and cancels running ones.
- Ordering is local to this instance, not distributed.

```mermaid
sequenceDiagram
  participant A as submit(k, t1)
  participant B as submit(k, t2)
  participant E as OrderedExecutor
  A->>E: t1 accepted, starts
  B->>E: t2 queued behind t1 (no thread)
  E-->>A: t1 completes
  E->>E: start t2
```

---

## Remote asynchronous operations

For APIs that answer `202 Accepted` and finish later.

```java
RemoteOperationPolicy<Job> policy = RemoteOperationPolicy.builder(Job.class)
        .state(r -> r.status().value() == 202 ? RemoteState.PENDING
                : "FAILED".equals(r.body().state()) ? RemoteState.FAILED : RemoteState.SUCCEEDED)
        .interval(Duration.ofSeconds(1)).maxInterval(Duration.ofSeconds(10)).backoff(1.5).jitter(0.2)
        .operationTimeout(Duration.ofMinutes(2))
        .pollTimeout(Duration.ofSeconds(10))
        .maxPolls(1_000)
        .maxConsecutivePollFailures(3)
        .honorRetryAfter(true, Duration.ofMinutes(5))
        .allowedHosts("status.example.com")
        .build();

RemoteOperation<Job> op = RemoteOperation.submit(client,
        client.post().uri("/reports").idempotencyKey(requestId).body(request), policy);
op.statusUri();                 // store it to resume later: RemoteOperation.resume(client, uri, policy)
op.pollNow();                   // one poll
CompletableFuture<RemoteResponse<Job>> done = op.awaitAsync();
RemoteResponse<Job> last = op.await();
Report report = op.awaitResult(Report.class);   // GET the result Location
op.cancelLocally();             // stops polling; does not cancel the remote work
```

- **Defaults:** 202 means pending; any other 2xx or 303 means done; the status and result URIs come
  from `Location`.
- Nothing polls until you ask, so a submitted operation can be fire-and-forget (accepted ≠ done).
- Waits between polls hold no thread. Polls never overlap. Each poll is bounded by
  `min(pollTimeout, remaining)`. No poll starts if the next delay would pass the deadline.
- Status and result URIs must stay on the submission's origin unless `allowedHosts` lists others,
  which blocks SSRF through a hostile `Location`.
- **Outcomes:**
  - The final response.
  - `RemoteOperationException(FAILED)` when the server reports failure.
  - `ReqHelmeTimeoutException` with remote outcome `PENDING` when the budget runs out.
  - `RemoteOperationException(UNKNOWN)` when the status cannot be read (after the transient
    failure allowance for I/O, poll timeout, 429 and 5xx).
  - `ReqHelmeCancelledException` after `cancelLocally()`.

### Idempotency and reconciliation

`.idempotencyKey(key)` sends `Idempotency-Key` with the same value on every retry and makes the
request replay-safe. Use a key you can derive again (from an order id) rather than a random one.
Servers only deduplicate if they support the header.

`Reconciliation` settles `UNKNOWN` outcomes instead of resending:

```java
Reconciliation.Result<Payment> r = Reconciliation
        .attempt(() -> payments.post().uri("/payments").idempotencyKey(key).body(p).retrieve().body(Payment.class))
        .lookup(() -> payments.get().uri("/payments/by-key/{k}", key).exchange((req, res) ->
                res.status().value() == 404 ? LookupResult.<Payment>absent() : LookupResult.found(res.bodyTo(Payment.class))))
        .budget(Duration.ofSeconds(5))
        .lookups(3, Duration.ofMillis(200))
        // .resubmitWhenAbsent()     // only if the lookup is authoritative
        .execute();
r.path();   // DIRECT, RECONCILED or RESUBMITTED
```

- Only failures whose remote outcome is `UNKNOWN` are reconciled, including ones mapped by
  exception handlers (found through the cause chain). Caller cancellations are not.
- `FOUND` returns the value. `ABSENT` rethrows the original failure, unless resubmission allows
  one more attempt. Still unknown after the lookups raises `UnknownOutcomeException`.
- The lookup budget runs inside the current scope, so reserve it there.

### Webhooks and callbacks

Many providers report completion with a webhook instead of (or as well as) a status resource.
`WebhookVerifier` checks a delivery before your code trusts it, and `OperationCallbacks` lets it
finish the matching `RemoteOperation` right away.

```java
WebhookVerifier verifier = WebhookVerifier.builder()
        .signatureHeader("X-Signature").signaturePrefix("sha256=")   // hex HMAC-SHA256 by default
        .secret(() -> secrets.current()).secret(() -> secrets.previous())   // rotation
        .timestampHeader("X-Timestamp")                              // epoch seconds, 5 min tolerance
        .signedPayload(WebhookVerifier.SignedPayload.TIMESTAMP_DOT_BODY)
        .idHeader("X-Delivery-Id").replayGuard(InMemoryReplayGuard.create(100_000))
        .build();

OperationCallbacks callbacks = OperationCallbacks.create(operationStore);   // store optional

// when submitting
RemoteOperation<Job> op = RemoteOperation.submit(client, request, policy);
callbacks.register(jobId, op);

// in your webhook endpoint (Spring MVC shown; any framework works)
@PostMapping("/webhooks/jobs")
ResponseEntity<Void> jobEvent(@RequestHeader HttpHeaders headers, @RequestBody byte[] body) {
    try {
        VerifiedWebhook webhook = verifier.verify(toReqHelme(headers), body);
        callbacks.signal(parseJobId(webhook.body()));
        return ResponseEntity.noContent().build();
    } catch (WebhookVerificationException e) {
        return ResponseEntity.status(401).build();
    }
}
```

- Verification uses the raw body bytes, compares signatures in constant time, accepts any configured
  secret during a rotation, rejects deliveries outside the timestamp tolerance and repeated delivery
  ids, and refuses bodies over `maxBodyBytes` (1 MiB) before hashing. `WebhookVerificationException`
  carries a `Reason` and never the body or secrets.
- With several instances, use a shared `ReplayGuard` (for example Redis `SET NX` with expiry).
- A callback is a hint, not the result: `signal` polls the operation's status resource at once on a
  virtual thread and the operation settles from that answer. A forged callback cannot complete an
  operation; it only causes one extra poll.
- With an `OperationStore`, registered operations are saved (key, status URI, time) and removed
  when they settle. After a restart, `callbacks.restore(client, policy)` resumes them.
- At most 10 000 operations are pending per `OperationCallbacks` by default.

---

## Streaming

```java
try (EventStream<ServerSentEvent> events = ServerSentEvents.open(
        client.get().uri("/events").timeout(Duration.ofHours(1)),
        StreamLimits.DEFAULTS.withFirstEvent(Duration.ofSeconds(10)).withIdle(Duration.ofSeconds(30)))) {
    for (ServerSentEvent e : events) {          // id(), event(), data(), retry()
        handle(e);
    }
    String resumeFrom = events.lastEventId();
}

try (EventStream<Price> prices = NdJson.open(client.get().uri("/prices.ndjson"),
        line -> mapper.readValue(line, Price.class))) {
    prices.stream().forEach(this::store);
}
```

| Limit | Default |
|---|---|
| Whole stream | the request's `timeout`: set a long one for streams |
| First event or line | 30 s |
| Idle between lines (SSE comments count) | 60 s |
| Size of one event or line | 1 MiB |

- The stream is pull-based: a slow consumer slows the producer through TCP, and at most one item
  plus the read buffer is held.
- **You own the stream:** close it (try-with-resources) or the connection and its admission permit
  stay in use. `close()` works from any thread.
- Error statuses fail before the first item, and a wrong content type raises
  `StreamFormatException`.
- A limit closes the response, and the next read throws `ReqHelmeTimeoutException`
  (`STREAM_FIRST_EVENT` / `STREAM_IDLE`). Items already delivered stay delivered.
- Streams are never retried or resumed automatically. Use `lastEventId()` and `retry()` to
  reconnect yourself.
- SSE parsing follows the WHATWG spec: BOM, CR/LF/CRLF, comments, multi-line data, `id` without
  NUL, numeric `retry`, and an unterminated last event is dropped. Error events the server sends
  after `200` are ordinary events.

Binary downloads: `exchange((req, res) -> copy(res.body()), true)` or `body(byte[].class)` for
small ones. Streaming uploads: `body(StreamingBody)`.

### WebSocket

```java
WebSocketConnector connector = WebSocketConnector.builder()
        .auth(Auth.tokens(oauth2))                   // any AuthProvider; applied to the handshake
        .headerProvider(correlationHeaders)
        .connectTimeout(Duration.ofSeconds(5))       // TCP connect plus handshake
        .idleTimeout(Duration.ofSeconds(60))         // nothing received for this long closes it
        .maxMessageBytes(256 * 1024)
        .build();

WebSocketSession session = connector.connect(URI.create("wss://stream.example.com/prices"),
        new WebSocketHandler() {
            @Override
            public void onText(WebSocketSession s, String message) { prices.update(message); }

            @Override
            public void onError(WebSocketSession s, Throwable error) { log.warn("price stream", error); }
        });
session.sendText("{\"subscribe\":\"USD/AZN\"}");
...
session.close();                                     // or session.closeFuture().join()
```

- Handler calls for one session never overlap, and the next message is requested only after the
  handler returns, so a slow consumer slows the server down instead of filling memory.
- Fragmented messages are joined up to `maxMessageBytes` (1 MiB by default); a larger message closes
  the session with status 1009 and reports a `StreamFormatException`.
- The idle timeout counts messages, pings and pongs; on expiry `onError` receives a
  `ReqHelmeTimeoutException` (kind `STREAM_IDLE`) and the session closes.
- Sends are serialized and each waits at most `sendTimeout` (10 s); a send that cannot complete drops
  the connection. A handler exception closes the session with 1011.
- Credentials are sent only in the handshake to the URI you connect to. Protocol headers
  (`Sec-WebSocket-*`, `Upgrade`, `Connection`) are managed by the JDK.
- `onClose` is called exactly once, also when the connection drops (status 1006).
- Each session owns its JDK HTTP client, released when the session ends.

---

## 13. Routing: load balancing and shadow traffic

### LoadBalancer

```java
LoadBalancer orders = LoadBalancer.builder("orders")
        .endpoint(Endpoint.of("https://orders-a.internal:8443", 2))         // weight 2
        .endpoint(Endpoint.of("https://orders-b.internal:8443", 1))
        .endpoint(Endpoint.of("https://orders-dr.internal:8443", 1, 1))     // priority tier 1: backup
        .discovery(registry::ordersEndpoints)                                // optional, asked per request
        .allowedHosts("orders-c.internal")                                   // allowlist for discovered hosts
        .strategy(LoadBalancer.Strategy.LEAST_IN_FLIGHT)                     // ROUND_ROBIN (default), WEIGHTED_RANDOM
        .ejection(3, Duration.ofSeconds(30))
        .maxFailovers(1)
        .build();
ReqHelmeClient client = ReqHelmeClient.builder().requestInterceptor(orders).build();
client.get().uri("https://orders/orders/{id}", id).retrieve().body(Order.class);   // host "orders" is routed
```

- Requests whose host equals the service name are routed; others pass through.
- The lowest priority tier with a healthy endpoint is used.
- An endpoint is ejected for the cooldown after consecutive failures (connection failures, 502,
  503, 504). If all are ejected, the one ejected longest ago is tried.
- Failover to another endpoint happens **only** for `NOT_SENT` failures, so no work is
  duplicated.
- Endpoint base paths are prefixed to the request path.
- Credentials follow the real endpoint host's auth scoping.

### ShadowTraffic

```java
ShadowTraffic mirror = ShadowTraffic.builder(shadowClient, URI.create("https://orders-v2.internal"))
        .sampleRate(0.05).maxConcurrent(10)
        .filter(r -> r.uri().getPath().startsWith("/orders"))
        .onResult(r -> metrics.counter("shadow.match", "match", String.valueOf(r.matches())).increment())
        .build();
```

- Only GET, HEAD and OPTIONS are mirrored, after the primary response. The copy goes through the
  separate shadow client on its own virtual thread.
- Credential headers are never copied, and the primary is never affected.
- Extra samples beyond `maxConcurrent` are dropped and counted (`droppedCount()`).

---

## 14. Testing and mocking

### MockHttp (in memory)

```java
MockHttp mock = MockHttp.create();
mock.on(HttpMethod.GET, "/customers/{id}").header("X-Tenant", "acme")
        .respond(MockResponse.json(200, "{\"id\":1}"));
mock.on(HttpMethod.POST, "/jobs").body(b -> b.contains("report"))
        .respond(MockResponse.status(503), MockResponse.json(201, "{}"));      // a sequence: last repeats
mock.on(HttpMethod.GET, "/slow").respond(MockResponse.text(200, "late").delay(Duration.ofSeconds(2)));
mock.on(HttpMethod.GET, "/trickle").respond(MockResponse.text(200, "abc").trickle(Duration.ofMillis(100)));
mock.on(HttpMethod.GET, "/down").respond(MockResponse.fault(MockFault.CONNECTION_REFUSED));
mock.on(HttpMethod.GET, "/echo").respond(request -> MockResponse.text(200, request.header("X-Id")));

ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl("http://service").build();
mock.verify(HttpMethod.POST, "/jobs").times(2);
mock.requests(); mock.unmatchedRequests(); mock.reset();
```

- The mock goes through the full pipeline (deadlines, retries, auth, converters).
- Unmatched requests fail with `MockMismatchException`. They never reach the network.
- Faults: `CONNECTION_REFUSED` (not sent), `CONNECTION_RESET` (unknown), `NO_RESPONSE`.

### MockServer (real sockets)

`MockServer server = mock.startServer();` serves the same stubs on `server.baseUrl()` (loopback
only). Unmatched requests get `501` and are recorded. Delays, trickle and dropped connections
happen on the wire. Close it after use.

### JUnit

```java
@ReqHelmeMockTest
class OrdersClientTest {
    @Test
    void reads(MockHttp mock) { ... }          // fresh per test

    @Test
    void overSockets(MockServer server) { ... }
}
```

The test fails if any request matched no stub (`failOnUnmatched = false` disables that).

### Verifying requests

`verify(method, pathTemplate)` can be narrowed before counting:

```java
mock.verify(HttpMethod.POST, "/payments")
        .withHeader("Idempotency-Key", "order-42")
        .withQueryParam("currency", "AZN")
        .withBodyContaining("\"amount\":100")
        .times(1);
mock.verify(HttpMethod.GET, "/orders").withoutHeader("Authorization").never();
mock.verify(HttpMethod.GET, "/rates").atLeast(2).requests();   // the RecordedRequests themselves
```

Retry counts are the number of matching requests. Every recorded request has the final headers as
sent, after authentication, header providers and interceptors, plus `attempt()` (1 for the first
send, 2 for the first retry), `receivedAt()` and `sequence()` (its position among all requests).

```java
mock.inOrder()
        .verify(HttpMethod.POST, "/oauth/token")      // token first
        .verify(HttpMethod.GET, "/orders/{id}");      // then the call; other requests may come in between
```

### Outcomes, attempts and fallbacks

`RecordingObserver` keeps the summary of every completed request, for what the caller cannot see:

```java
RecordingObserver recorder = new RecordingObserver();
ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).observer(recorder).retry().build();

client.get().uri("/rates").cacheFallback(Duration.ofMinutes(10)).retrieve().body(Rates.class);

RequestSummary last = recorder.last();
assertThat(last.attempts()).isEqualTo(3);
assertThat(last.outcome()).isEqualTo(RequestSummary.Outcome.RECOVERED);
assertThat(last.source()).isEqualTo(RequestSummary.Source.CACHE_FALLBACK);
assertThat(recorder.forUriTemplate("/customers/{id}")).hasSize(2);
```

### Token endpoints

```java
mock.on(HttpMethod.POST, "/oauth/token").respond(
        MockResponse.oauth2Token("token-1", Duration.ofMinutes(5)),
        MockResponse.oauth2Token("token-2", Duration.ofMinutes(5)));
ReqHelmeClient tokenClient = ReqHelmeClient.builder().transport(mock).build();
AuthProvider auth = Auth.tokens(OAuth2ClientCredentials.builder(URI.create("http://idp.test/oauth/token"))
        .clientId("app").clientSecret("secret").client(tokenClient).build());

mock.verify(HttpMethod.POST, "/oauth/token").times(1);                      // fetched once, then cached
mock.verify(HttpMethod.GET, "/orders").withHeader("Authorization", "Bearer token-1").times(3);
```

Answer a request with `MockResponse.status(401)` once to test renewal and replay.

### Spring Boot tests

Point managed clients at a `MockHttp` bean with the `transport` property; the rest of your
configuration (timeouts, retries, handlers, header providers) stays as in production:

```java
@SpringBootTest(properties = "reqhelme.defaults.transport=mockHttp")
class OrderServiceTest {

    @TestConfiguration
    static class Mocks {
        @Bean
        MockHttp mockHttp() {
            return MockHttp.create();
        }
    }

    @Autowired MockHttp mock;
    @Autowired OrderService service;

    @BeforeEach
    void reset() {
        mock.reset();
    }

    @Test
    void mapsNotFound() {
        mock.on(HttpMethod.GET, "/orders/{id}").respond(MockResponse.json(404, "{\"code\":\"NOT_FOUND\"}"));
        assertThrows(OrderNotFoundException.class, () -> service.find(7));
    }
}
```

`MockHttp` ignores transport settings such as `connect-timeout` and `ssl`, so the application's
configuration still loads. Set `transport` per client (`reqhelme.clients.<name>.transport`) to mock
only some downstream services. Tokens of `auth.oauth2` clients are fetched through the same
transport, so stub the token endpoint on the mock as well.

### OpenAPI / Swagger mocks

```java
MockHttp mock = MockHttp.create();
OpenApiMock api = OpenApiMock.register(mock, Path.of("src/test/resources/payments-api.yaml"));
api.operations();     // registered operations
api.violations();     // requests that broke the document (missing required params, bad bodies)
```

- OpenAPI 3 and Swagger 2, in YAML or JSON.
- Responses use the documented examples, or values generated from the schemas.
- Only local `$ref`s are followed, so there is no file or network access from a document.

---

## 15. Spring Boot integration

The starter auto-configures:

| Bean | Notes |
|---|---|
| `ReqHelmeClient.Builder` | Immutable; carries `reqhelme.defaults`, the application `JsonMapper`, `@ReqHelmeAdvice` handlers, metrics/observations and `ReqHelmeClientCustomizer`s |
| `ReqHelmeClient` | General client (no base URL), unless you define your own `ReqHelmeClient` bean |
| One bean per `reqhelme.clients.<name>` | Inject with `@Qualifier("<name>")`; not default candidates |
| `ReqHelmeClients` | `get(name)`, `builder(name)`, `names()` |
| `ExceptionHandlers` | From `@ReqHelmeAdvice` beans |

Customizers:

```java
@Bean
ReqHelmeClientCustomizer mdc() {
    return builder -> builder.contextPropagator(ContextPropagator.ofMap(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear));
}

@Bean
ReqHelmeClientCustomizer onlyPayments() {
    return ReqHelmeClientCustomizer.forClient("payments", b -> b.retry());   // or forHost("api.example.com", ...)
}
```

Precedence, lowest to highest: built-in defaults, infrastructure (JsonMapper, metrics),
`reqhelme.defaults`, `reqhelme.clients.<name>`, customizers, then whatever you set on the builder
in code.

### Reusable client types

A client can start from another configured client with `extends`, so a company can define its client
types once and services only add what differs:

```yaml
reqhelme:
  clients:
    internal:                       # a client type; also usable as a client itself
      timeout: 2s
      header-providers: [correlationHeaders]
      exception-handlers: internalErrors
      retry:
        enabled: true
    partner:
      timeout: 5s
      circuit-breaker:
        enabled: true
    orders:
      extends: internal
      base-url: https://orders.internal.example.com
    payment-provider:
      extends: partner
      base-url: https://api.payments.example.com
      timeout: 3s                   # overrides the type
```

Settings are applied from the most general client to the most specific one: single values are
overridden, headers merge by name, and header providers, interceptors, observers and exception
handlers add up (so declare each of those on one level only). Chains can be several
levels deep; cycles and unknown names fail at startup.

A shared company library can also ship its own auto-configuration that contributes
`ReqHelmeClientCustomizer`s (for example one that applies to every client whose name starts with
`partner-` by overriding `appliesTo`), `HeaderProvider` and `ExceptionHandlers` beans and
`@ReqHelmeAdvice` classes. Applications keep the last word: their `reqhelme.clients.<name>`
properties, client-scoped customizers and higher-precedence advice override the library.

Bean references from YAML (`json-mapper`, `executor`, `auth.provider`, `header-providers`,
`interceptors`, `observers`, `exception-handlers`, `ssl.bundle`) must exist.
Otherwise startup fails with a message naming the property. Credential headers in
`reqhelme.defaults.headers` are rejected.

---

## 16. Configuration reference

All properties live under `reqhelme`. Unset means "use the built-in default", so no property is
required. `reqhelme.clients.<name>.*` accepts everything `reqhelme.defaults.*` accepts. Client
values override defaults field by field. Durations use Spring syntax (`500ms`, `5s`, `2m`) and
sizes use `DataSize` (`10MB`). Environment variables follow Spring's relaxed binding, e.g.
`REQHELME_DEFAULTS_TIMEOUT=5s` or `REQHELME_CLIENTS_PAYMENTS_TIMEOUT=2s`. Properties are read at
startup; changing them requires a restart.

### Client properties (`reqhelme.defaults.*` and `reqhelme.clients.<name>.*`)

| Property | Type | Default | Description |
|---|---|---|---|
| `base-url` | String | none | Base for relative URIs |
| `timeout` | Duration | 30s | Total deadline per request |
| `connect-timeout` | Duration | 5s | |
| `read-inactivity-timeout` | Duration | 15s | Longest gap between body chunks |
| `max-concurrent-requests` | Integer | 100 | Positive |
| `max-queued-requests` | Integer | 1000 | 0 rejects immediately when full |
| `max-concurrent-requests-per-origin` | Integer | off | |
| `http2` | Boolean | true | HTTPS only; plain `http://` uses HTTP/1.1 |
| `max-response-body-size` | DataSize | unlimited | |
| `headers.<name>` | String | none | Credential headers (`Authorization`, `Cookie`, `Proxy-Authorization`) only per client |
| `json-mapper` | bean name | application `JsonMapper` | |
| `executor` | bean name | virtual threads | |
| `runtime-policies` | bean name | none | A `RuntimePolicies` bean the client follows while running |
| `transport` | bean name | built-in JDK transport | An `HttpTransport` bean, e.g. `MockHttp` in tests or `OkHttpTransport` |
| `extends` | client name | none | Named clients only: start from another `reqhelme.clients` entry |
| `header-providers` | list of bean names | none | `HeaderProvider` beans |
| `interceptors` | list of bean names | none | `ClientInterceptor` beans, in order |
| `observers` | list of bean names | none | `RequestObserver` beans |
| `exception-handlers` | bean name | none | An `ExceptionHandlers` bean for this client |
| `ssl.bundle` | String | none | Spring SSL bundle |
| `ssl.verify-certificates` | Boolean | true | **Security-sensitive**: false accepts any certificate |
| `ssl.verify-hostname` | Boolean | true | **Security-sensitive** |
| `ssl.protocols` | List | JDK defaults | e.g. `[TLSv1.3]` |
| `proxy.host`, `proxy.port` | String, Integer | JVM proxy | |
| `proxy.direct` | Boolean | false | Ignore inherited and JVM proxies |
| `redirects.follow` | Boolean | false | |
| `redirects.max-redirects` | Integer | 5 | |
| `redirects.allow-cross-origin` | Boolean | true when following | |
| `redirects.allow-https-to-http` | Boolean | false | |
| `redirects.follow-unsafe-methods` | Boolean | false | |
| `logging.enabled` | Boolean | false | |
| `logging.format` | `table`, `tree`, `compact`, `json`, `pretty-json` | table | |
| `logging.detail` | `basic`, `headers` | basic | |
| `logging.slow-threshold` | Duration | none | Log successes only when slower |
| `logging.success-sample-rate` | Double 0–1 | 1.0 | |
| `retry.enabled` | Boolean | false | |
| `retry.max-attempts` | Integer | 3 | |
| `retry.initial-backoff`, `retry.max-backoff` | Duration | 200ms, 2s | |
| `circuit-breaker.enabled` | Boolean | false | |
| `circuit-breaker.failure-rate-threshold` | Integer % | 50 | |
| `circuit-breaker.window-size`, `minimum-calls` | Integer | 100, 20 | |
| `circuit-breaker.open-duration` | Duration | 30s | |
| `circuit-breaker.half-open-calls` | Integer | 5 | |
| `circuit-breaker.scope` | `client`, `origin` | client | |
| `rate-limit.permits`, `rate-limit.period` | Integer, Duration | off | Both required |
| `adaptive-concurrency.enabled` | Boolean | false | |
| `adaptive-concurrency.min-limit`, `initial-limit`, `max-limit` | Integer | 1, 20, 200 | |
| `hedging.delay` | Duration | off | Enables hedging |
| `hedging.max-hedges` | Integer | 1 | |
| `auth.provider` | bean name | none | An `AuthProvider` bean |
| `auth.bearer-token` | String | none | **Secret**; per client only |
| `auth.basic.username`, `auth.basic.password` | String | none | **Secret**; per client only |
| `auth.oauth2.token-uri`, `client-id`, `client-secret`, `scopes`, `audience` | | none | **Secret**; per client only |
| `auth.oauth2.shared-cache` | cache name | none | Share the token between instances through this Spring cache |
| `auth.oauth2.shared-cache-key` | String | hash of the credential identity | Key in the shared cache |
| `auth.oauth2.on-rejected-token` | `refresh-and-retry`, `refresh`, `fail` | `refresh-and-retry` | What to do when the API rejects the token |
| `auth.oauth2.rejected-token-statuses` | list of 4xx statuses | `[401]` | Statuses that mean "token rejected" |
| `auth.hosts` | List | base URL host | Hosts that receive the credentials |

Only one of `auth.provider`, `auth.bearer-token`, `auth.basic` and `auth.oauth2` may be set per
client.

### Other properties

| Property | Type | Default | Description |
|---|---|---|---|
| `reqhelme.cache.spring-cache` | String | none | Store cached responses in this Spring cache |
| `reqhelme.cache.shared` | Boolean | false | The cache is read by other instances; `private` responses are not stored |
| `reqhelme.dashboard.enabled` | Boolean | false | Needs `reqhelme-dashboard` |
| `reqhelme.dashboard.path` | String | `/reqhelme` | Relative to the servlet context path |
| `reqhelme.dashboard.max-retained-requests` | Integer | 1000 | |
| `reqhelme.dashboard.max-age` | Duration | 24h | |
| `reqhelme.dashboard.success-sample-rate` | Double 0–1 | 1.0 | |

### Minimal configuration

Nothing. The starter works without any `reqhelme.*` property. A typical small setup:

```yaml
reqhelme:
  defaults:
    timeout: 5s
  clients:
    customers:
      base-url: https://customers.internal
```

### Full example

```yaml
external:
  payments-url: https://payments.example.com

reqhelme:
  defaults:
    timeout: 10s
    connect-timeout: 2s
    read-inactivity-timeout: 15s
    max-concurrent-requests: 200
    max-queued-requests: 2000
    http2: true
    max-response-body-size: 10MB
    headers:
      X-Client: my-service             # never credentials here
    logging:
      enabled: true
      format: json
      detail: basic
      slow-threshold: 500ms

  clients:
    payments:
      base-url: ${external.payments-url}
      timeout: 3s
      max-concurrent-requests-per-origin: 20
      json-mapper: paymentsJsonMapper           # a JsonMapper bean
      executor: paymentsExecutor                # an Executor bean
      ssl:
        bundle: payments-mtls                   # spring.ssl.bundle.*
      redirects:
        follow: false
      retry:
        enabled: true                           # POSTs still need .idempotencyKey(..)
        max-attempts: 3
        initial-backoff: 100ms
        max-backoff: 1s
      circuit-breaker:
        enabled: true
        failure-rate-threshold: 50
        window-size: 50
        minimum-calls: 10
        open-duration: 30s
        half-open-calls: 3
        scope: origin
      rate-limit:
        permits: 100
        period: 1s
      auth:
        oauth2:
          token-uri: https://login.example.com/oauth/token
          client-id: ${PAYMENTS_CLIENT_ID}
          client-secret: ${PAYMENTS_CLIENT_SECRET}
          scopes: [payments.write]
        hosts: [payments.example.com]

    catalog:
      base-url: https://catalog.internal
      adaptive-concurrency:
        enabled: true
        min-limit: 4
        initial-limit: 20
        max-limit: 100
      hedging:
        delay: 200ms
        max-hedges: 1
      logging:
        success-sample-rate: 0.05

  cache:
    spring-cache: http-responses
    shared: true

  dashboard:
    enabled: true
    path: /internal/reqhelme
    max-retained-requests: 2000
    max-age: 6h
```

---

## 17. Feature interactions

| Combination | Behavior |
|---|---|
| Timeout + retry | All attempts and backoffs share the total deadline. A backoff that would not fit ends the retries, and the last failure is thrown |
| Timeout + cached fallback | At the deadline a stored entry is returned at once (`RECOVERED`, original timeout attached). A slow remote cache is never awaited |
| Retry + auth renewal | A 401 `invalid_token` refresh-and-replay is separate from retries and happens at most once. A replay-unsafe request is not replayed |
| Retry + circuit breaker | Every attempt asks the breaker. An open breaker stops retries with `CircuitBreakerOpenException` (not retried) |
| Retry + rate limiting | Every attempt takes a rate permit within the deadline |
| Retry + non-repeatable body | Never resent. A `StreamingBody` that may have been sent ends the attempts |
| Retry + idempotency | `.idempotencyKey(k)` sends the same key on every attempt and enables retrying after a possible send |
| Async + MDC | Registered propagators capture at submission and restore on the worker thread |
| Async + cancellation | `future.cancel(true)` aborts the exchange, backoffs and body reads (reason `CALLER`) |
| Streaming + total deadline | The request `timeout` bounds the whole stream; first-event and idle limits add to it |
| Streaming + retry | Retries happen only before the stream is handed to you. Delivered items are never replayed |
| Auth + resource groups | Credentials depend on the target host only, never on the pool |
| Dedup + caller deadlines | Each waiter keeps its own deadline. The shared call runs with the first caller's remaining budget |
| Custom JsonMapper + error bodies | `HttpStatusException.getResponseBodyAs(type)` uses the client's converters |
| Remote operations + idempotency | Submit with `.idempotencyKey(...)`; a resubmission with the same key returns the same operation if the server supports it |
| Parallel + shared deadline | Every step's requests inherit the group deadline. The group never outlives it |
| Exception mapping + reconciliation | `Reconciliation` sees `UNKNOWN` through the mapped exception's cause chain |
| Hedging + retry | Each hedge copy runs its own retry loop; both budgets apply |
| Load balancer + retry | Retries run per endpoint inside the balancer. Failover only on `NOT_SENT` |
| Dashboard + high volume | Statistics stay exact. The request list keeps the newest N and counts the rest as dropped |

```mermaid
sequenceDiagram
  participant App
  participant TC as TokenCache
  participant API
  App->>TC: apply token (v1)
  App->>API: GET /orders (Bearer v1)
  API-->>App: 401 invalid_token
  App->>TC: invalidate v1, refresh (single flight)
  TC-->>App: v2
  App->>API: GET /orders (Bearer v2), replayed once
  API-->>App: 200
```

---

## 18. Extension development

| SPI | Register with | Contract |
|---|---|---|
| `HttpTransport` | `builder.transport(t)` | Execute one request within `ExecutionContext.deadline()`; register a cancellation callback that aborts the exchange; return a `ClientResponse` whose `close()` releases everything once; report `capabilities()` |
| `BodyConverter` | `converters(...)`, `requestConverter`, `responseConverter`; or `BodyConverterProvider` in `META-INF/services` | Thread-safe; no shared mutable state; respect the charset |
| `ClientInterceptor` | `requestInterceptor(i)` | Call `chain.proceed` at most once per path you take (more than once only for deliberate failover); never swallow cancellation |
| `ClientRequestInitializer` | `requestInitializer(i)` | Quick, no I/O |
| `AuthProvider` | `auth(p[, hosts])`, `auth.provider` bean | `apply(builder, context)` adds credentials; `onUnauthorized` may request one replay |
| `TokenSource` | `Auth.tokens(source)` | `fetch(Deadline)` within the deadline; never log secrets |
| `ResponseCache` | `responseCache(c)` | Thread-safe; `isShared()` true for caches other instances read |
| `RequestObserver` | `observer(o)` | Fast; must not block; exceptions are ignored |
| `LifecycleListener` | `lifecycleListener(l)` | Runs on the request thread; must be cheap |
| `ContextPropagator` | `contextPropagator(p)` | `capture()` on the submitter; `restore()` returns a scope that undoes it |
| `ExceptionMapper` / `@ReqHelmeAdvice` | `exceptionHandler(...)`, advice beans | Return the exception to throw |
| `ApiVersionInserter`, `UriBuilderFactory`, `ResourceGroupResolver` | builder | Pure functions |

General rules:
- Extensions must be thread-safe.
- Anything that waits must respect `ExecutionContext.deadline()`, `RequestContext.remaining()`
  or the current `RequestScope`.
- ReqHelme never closes objects you pass in (transports, executors, caches).
- Failures in observers and propagators are isolated. Failures in interceptors, auth and
  converters fail the request, mapped like any other failure.

**Example: a custom transport (sketch)**

```java
public final class MyTransport implements HttpTransport {
    @Override
    public ClientResponse execute(ClientRequest request, ExecutionContext context) throws IOException {
        var call = myLibrary.newCall(request.uri(), request.method().name());
        Registration abort = context.cancellation().onCancel(call::abort);
        try {
            var response = call.execute(context.deadline().remaining());
            return new MyResponse(response, abort);          // its close() unregisters abort and frees the connection
        } catch (IOException e) {
            abort.unregister();
            throw e;
        }
    }
    @Override public TransportCapabilities capabilities() { return new TransportCapabilities("mine", true, false, false, false, false); }
    @Override public void close() { myLibrary.shutdown(); }
}
```

**Example: a Spring-registered auth provider**

```java
@Bean
AuthProvider partnerAuth(Vault vault) {
    return (request, context) -> request.headers().set("X-Partner-Key", vault.read("partner-key"));
}
```

```yaml
reqhelme.clients.partner.auth.provider: partnerAuth
```

**Testing extensions:** use `MockHttp` or `MockServer` from `reqhelme-test` as the transport and
assert on `requests()`. To publish an extension library, depend on `reqhelme-client` (provided or
compile scope) and use only the public packages.

---

## 19. Performance

**No benchmark results are published yet.** The benchmark harness exists:
- JMH `TransportBenchmark`: throughput and latency per transport;
- `TransportSpike`: deadline overshoot, cancellation latency and thread count after a burst;
- k6 load scripts for the example applications.

They need runs on representative hardware, which will be recorded here with the JDK version and
settings. Until then:
- Per request, the pipeline adds a context object, a deadline timer registration and permit
  bookkeeping. Observers, logging and the dashboard cost nothing when not configured.
- Async requests use virtual threads, so no platform thread is held while waiting.
- Bounded structures cap memory: admission queues, the cache (64 MiB per client by default),
  dashboard retention, streaming buffers and token responses.
- Performance depends on the workload, enabled features, transport and environment.

---

## 20. Production guide

- **Timeouts:** set `timeout` from the caller's budget, not the server's typical latency. Inner
  calls of a request handler should fit inside the handler's own deadline (use `RequestScope`).
- **Retries:** enable per client. For payments and other mutations, use stable idempotency keys
  and `Reconciliation`; never retry them blindly.
- **Limits:** keep `max-queued-requests` small for latency-sensitive paths (fail fast). Use
  resource groups to isolate slow traffic. Consider `max-concurrent-requests-per-origin` for
  fragile downstreams.
- **Auth:** configure credentials per client, from secrets (`${...}`), and restrict `auth.hosts`.
- **TLS:** keep verification on. Use Spring SSL bundles or `CertificateReloader` for rotating
  certificates.
- **Observability:** JSON logs with a slow threshold or sampling. Micrometer metrics on
  `http.client.requests` (observations) or `reqhelme.client.requests` (timers).
- **Dashboard:** only behind network restrictions. It shows this instance only.
- **Kubernetes:** ReqHelme starts no platform thread pools of its own (one daemon timer thread).
  Close clients on shutdown (Spring does).
- **Banking/payments:** `Reconciliation`, idempotency keys, `RemoteOutcome` in error handling,
  HMAC signing where required, mTLS with rotation.
- **High throughput:** adaptive concurrency, hedging for idempotent reads with a budget, the
  OkHttp transport if your own measurements favour it.

---

## 21. Troubleshooting

| Symptom | Likely cause | What to do |
|---|---|---|
| Requests time out "too early" | The total `timeout` counts queueing, auth and body reading | Check the phases in the log; raise `timeout` or the concurrency limits |
| `AdmissionRejectedException` | Client, group or global queue full | Raise `max-queued-requests` or limits, or isolate traffic in a resource group |
| Retry not happening | Retry off; method not replay-safe; status not in `retryStatuses`; budget exhausted; backoff wouldn't fit | Enable retry; add `.idempotencyKey`; check the attempts in the summary |
| Breaker opens unexpectedly | Timeouts and 5xx count as failures; window too small | Check `failure-rate-threshold` and `minimum-calls`; use `scope: origin` |
| 401 after token expiry | Clock skew, or the API rejects tokens early | Lower `refreshBefore` or raise `clockSkew`; check `on-rejected-token` |
| 403 for an expired token, no refresh | Only 401 counts as rejected by default | `rejectionStatuses(401, 403)` / `rejected-token-statuses: [401, 403]` |
| `AuthenticationException` | Token endpoint failed | The cause has the status (no secrets); check the client id, secret and scopes |
| Cached fallback not used | Not GET; trigger not enabled; entry older than `maxAge`; `no-store`; caller cancelled | Check `CacheFallbackTrigger` and response headers |
| `ConversionException` | No converter for the content type; JSON mismatch | Add `reqhelme-jackson`; check `Accept`/`Content-Type` |
| Wrong exception handler ran | Scope precedence (request > endpoint > client > host > global) | Check registrations; duplicates are rejected at startup |
| MDC missing in async logs | No `ContextPropagator` | Register `ContextPropagator.ofMap(...)` |
| Cancelling a future does nothing visible | Server already processed the request | Cancellation is local; check `getRemoteOutcome()` |
| Dashboard history incomplete | Retention limits or sampling | Raise `max-retained-requests` / `max-age`; check `dropped` and `sampledOut` |
| Stream ends with `STREAM_IDLE` | No data or comments within the idle limit | Raise `withIdle(...)` or have the server send heartbeats |
| Startup fails: "conflicts with ... mapped to" | An app endpoint is under the dashboard path | Change `reqhelme.dashboard.path` |
| Startup fails: "references bean ..." | YAML names a bean that doesn't exist | Fix the bean name |
| Two `ReqHelmeClient` beans, injection ambiguous | Your own `ReqHelmeClient` beans | Named clients are qualifier-only; use `@Qualifier` or `@Primary` |
| Build fails: banned dependency | Spring Security pulled into a ReqHelme module | Expected for library development; applications may use Spring Security freely |

---

## 22. Not implemented

Approved scope that is not implemented in this version:

- AI modules (provider adapters, token budgets, model routing): planned for a later release.
- Spring Security `OAuth2AuthorizedClientManager` adapter.
- Distributed token caches.
- Runtime policy updates (other than adaptive concurrency).
- Published benchmark results.
- Compiled, automatically tested documentation examples.

---

## Appendix: documentation coverage

| Capability | Section | Verified by |
|---|---|---|
| Fluent API, RestClient parity | 2 | `ReqHelmeClientTest` |
| Deadlines, cancellation | 3 | `DeadlineAndCancellationTest`, `StreamingTest` |
| Thread safety | 1 | `ThreadSafetyTest` |
| Exception handling | 4 | `ExceptionHandlersTest`, `ExceptionMappingTest` |
| Admission, groups, priority, per-origin, adaptive | 5 | `WorkloadAndContextTest`, `RoutingAndAdmissionTest`, `AdaptiveLimitControllerTest` |
| TLS, proxy, certificate rotation | 5 | `TransportSecurityTest`, `SigningAndCertificatesTest` |
| Retry, breaker, rate limit, fallback | 6 | `ResilienceTest`, `CircuitBreakerAndRateLimiterTest` |
| Hedging | 6 | `RoutingAndAdmissionTest` |
| Resilience4j | 6 | `Resilience4jInterceptorTest` |
| Authentication, signing | 7 | `AuthTest`, `SimpleJsonTest`, `SigningAndCertificatesTest` |
| Caching, revalidation, dedup, Spring Cache | 8 | `CachingTest`, `RevalidationTest`, `SpringCacheResponseCacheTest` |
| Logging, observers, metrics | 9 | `ObservabilityTest`, `MicrometerObserverTest`, `ObservationInterceptorTest` |
| Dashboard | 9 | `DashboardTest`, `DashboardVariantsTest` |
| Orchestration | 10 | `OrchestrationTest` |
| Remote operations, reconciliation | 11 | `RemoteOperationTest` |
| Streaming | 12 | `StreamingTest` |
| Load balancing, shadow | 13 | `RoutingAndAdmissionTest` |
| Mocks, OpenAPI, JUnit | 14 | `MockHttpTest`, `MockServerTest`, `OpenApiMockTest` |
| Spring Boot, properties | 15, 16 | `ReqHelmeAutoConfigurationTest` |
| OkHttp transport | 5 | `OkHttpTransportTest` |
