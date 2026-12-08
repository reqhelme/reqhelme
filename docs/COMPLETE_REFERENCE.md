# ReqHelme complete reference

The authoritative description of ReqHelme `1.1.1`: every module, feature, configuration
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
  - [HTTP utility types](#http-utility-types)
- [3. Execution](#3-execution)
  - [Request lifecycle](#request-lifecycle)
  - [Deadlines and timeouts](#deadlines-and-timeouts)
  - [Execution: sync, async and cancellation](#execution-sync-async-and-cancellation)
  - [Context propagation](#context-propagation)
  - [Header providers](#header-providers)
  - [Outcomes and results](#outcomes-and-results)
- [4. Exception handling](#exception-handling)
  - [Mapping failures to your exceptions](#mapping-failures-to-your-exceptions)
  - [Handlers from a shared library](#handlers-from-a-shared-library)
- [5. Resources and admission](#5-resources-and-admission)
  - [Transport and connection pools](#transport-and-connection-pools)
  - [Transport options and custom transports](#transport-options-and-custom-transports)
  - [OkHttp transport](#okhttp-transport)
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
  - [Changing policies at runtime](#changing-policies-at-runtime)
  - [Standalone resilience components](#standalone-resilience-components)
- [7. Authentication](#authentication)
  - [Token caching and renewal](#token-caching-and-renewal)
  - [Token sources](#token-sources)
  - [Sharing tokens between instances](#sharing-tokens-between-instances)
  - [HMAC request signing](#hmac-request-signing)
- [8. Caching, cached fallback and revalidation](#caching-cached-fallback-and-revalidation)
  - [Cache storage API](#cache-storage-api)
- [9. Observability](#9-observability)
  - [Logging](#logging)
  - [Request summaries and observers](#request-summaries-and-observers)
  - [Metrics and tracing](#metrics-and-tracing)
  - [Lifecycle events](#lifecycle-events)
  - [Dashboard](#dashboard)
- [10. Orchestration](#orchestration)
- [11. Remote asynchronous operations](#remote-asynchronous-operations)
  - [Idempotency and reconciliation](#idempotency-and-reconciliation)
  - [Webhooks and callbacks](#webhooks-and-callbacks)
- [12. Streaming](#streaming)
  - [WebSocket](#websocket)
- [13. Routing: load balancing and shadow traffic](#13-routing-load-balancing-and-shadow-traffic)
- [14. Testing and mocking](#14-testing-and-mocking)
  - [Test API reference](#test-api-reference)
- [15. Spring Boot integration](#15-spring-boot-integration)
  - [Beans and back-off](#beans-and-back-off)
  - [Customizers](#customizers)
  - [Reusable client types](#reusable-client-types)
- [16. Configuration reference](#16-configuration-reference)
  - [Unavailable as properties](#unavailable-as-properties)
- [17. Feature interactions](#17-feature-interactions)
- [18. Extension development](#18-extension-development)
  - [Core types for extension authors](#core-types-for-extension-authors)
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
| `headerProvider(HeaderProvider, String... hostPatterns)` | none | Per-request headers, only to matching hosts (all hosts without patterns); see [Header providers](#header-providers) |
| `converters(consumer)` | `byte[]`, `String`, form data, then discovered converters | Edit a copy of the ordered list (add, insert, replace, remove) |
| `requestConverter(...)`, `responseConverter(...)` | none | Consulted before the shared list, for one direction only |
| `discoverConverters(boolean)` | `true` | `ServiceLoader` discovery of `BodyConverterProvider`; call before `converters(...)` |
| `bufferContent(BiPredicate<URI, HttpMethod>)` | none | Buffer matching responses fully so they can be read more than once |
| `transport(HttpTransport)` | JDK `HttpClient` | Not closed by ReqHelme. Cannot be combined with the transport options below; see [Transport options and custom transports](#transport-options-and-custom-transports) |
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
| `runtimePolicies(RuntimePolicies)` | none | Policies changed while the client runs; see [Changing policies at runtime](#changing-policies-at-runtime) |
| `auth(AuthProvider)`, `auth(AuthProvider, String... hosts)` | none | Credentials only to the base URL's host, or the listed hosts |
| `responseCache(ResponseCache)` | in-memory LRU per client | |
| `exceptionHandler(type, ExceptionMapper)`, `exceptionHandler(type, Function<E, RuntimeException>)` | none | Client-scoped mapping; the `Function` form ignores the `RequestContext` |
| `endpointExceptionHandler(method, uriTemplate, type, mapper)` | none | Endpoint-scoped mapping |
| `exceptionHandlers(ExceptionHandlers)` | none | Shared global, host and client handlers |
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
| `cache(Duration)`, `cacheFallback(Duration[, triggers])`, `deduplicate()` | GET only: on any other method they throw `ReqHelmeConfigurationException` |
| `cachePartition(String)` | Separates cached and deduplicated entries |
| `recoveryBudget(Duration)` | Reserve part of the deadline for a fallback |
| `logging()`, `logging(LoggingOptions)` | Log this request |
| `converter`, `responseConverter`, (body specs) `requestConverter`, `hint(key, value)` | Conversion |
| `exceptionHandler(type, mapper)` | Request-scoped exception mapping |
| Body specs: `body(Object)`, `body(T, TypeRef<T>)`, `body(StreamingBody)`, `contentType`, `contentLength` | [Bodies](#bodies-and-content-types) |
| **Terminal:** `retrieve()` then a response method; `exchange(fn[, close])`, `exchangeForRequiredValue(fn[, close])`, `exchangeAsync(fn)` | Starts execution |

> Settings methods only record values. Nothing is sent and the deadline does not start until a
> terminal response method (`body`, `toEntity`, `bodyAsync`, `exchange`, ...) is called.

### Response reference

`retrieve()` returns a `ResponseSpec`:

| Method | Returns | Notes |
|---|---|---|
| `onStatus(predicate, handler)` | `ResponseSpec` | Request-level status handler, checked before client defaults |
| `acceptStatus(int...)` | `ResponseSpec` | Treat these statuses as normal answers, e.g. `acceptStatus(404)` |
| `hint(key, value)` | `ResponseSpec` | Conversion hint |
| `body(Class / TypeRef)` | `T` or `null` | `null` for 204, 304, HEAD, an empty body, or `Void.class` |
| `requiredBody(Class / TypeRef)` | `T` | Throws if there is no body |
| `toEntity(Class / TypeRef)`, `toBodilessEntity()` | `ResponseEntity` | Status, headers, body |
| `bodyAsync`, `toEntityAsync` (`Class / TypeRef`), `toBodilessEntityAsync` | `CompletableFuture` | Cancelling the future cancels the request |
| `bodyOrElse(Class / TypeRef, fallback)`, `bodyOrDefault(Class, value)`, `bodyAsyncOrElse(Class, fallback)` | `T` | [Fallbacks](#fallbacks) |
| `toResult(Class / TypeRef)`, `toResultAsync(Class)` | `RequestResult<T>` | Never throws for request failures |

`exchange((request, response) -> ...)` gives raw access: the status is not checked and no handlers
run. The response is closed after the function returns. With `exchange(fn, false)` the caller owns
the response (and its admission permit) until it is closed. `exchangeForRequiredValue(fn[, close])`
works the same but throws `IllegalStateException` if the function returns `null`.
`exchangeAsync(fn)` runs the exchange asynchronously and always closes the response.

The `response` passed to an exchange function is a `ConvertibleResponse` (a `ClientResponse` with
`status()`, `headers()`, `body()` and `close()`):

| Method | Effect |
|---|---|
| `bodyTo(Class / TypeRef)` | Converts the body with the client's and request's converters; `null` when empty |
| `createException()` | Creates (does not throw) the `HttpStatusException` that `retrieve()` would raise for this response |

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

The `UriBuilder` passed to `uri(b -> ...)` is mutable and single-use:

| Method | Effect |
|---|---|
| `path(String)` | Appends raw template text to the path |
| `pathSegment(String...)` | Appends segments, each prefixed by `/`; a `/` inside a segment is encoded |
| `queryParam(name, Object...)`, `queryParam(name, Collection)` | Adds values; no values gives `?name` |
| `queryParamIfPresent(name, Optional)` | Adds the parameter only when the optional has a value (a collection value adds each element) |
| `replaceQueryParam(name, Object...)` | Replaces all values; no values removes the parameter |
| `fragment(String)` | Sets the fragment |
| `build(Object...)`, `build(Map)` | Expands remaining `{variables}` with positional or named values, then default variables |

Values given to `queryParam` and `pathSegment` are strictly encoded. Strings containing `{var}` are
treated as templates and expanded at `build` time.

URI handling is pluggable through `UriBuilderFactory` (`uriString(template)`, `builder()`,
`expand(template, Object...)`, `expand(template, Map)`, `resolve(URI)`); implementations are
immutable. The default is `DefaultUriBuilderFactory`: `new DefaultUriBuilderFactory()` or
`new DefaultUriBuilderFactory(baseUrl, defaultVariables)` (the base URL must be absolute), plus the
copies `withBaseUrl(String)` and `withDefaultVariables(Map)`. `resolve` combines a relative `URI`
with the base URL and returns absolute ones unchanged. Setting `builder.uriBuilderFactory(...)`
replaces URI handling completely: `baseUrl` and `defaultUriVariables` are then ignored.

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
| `String` | As is; default content type `text/plain;charset=UTF-8` |
| `byte[]` | As is; default content type `application/octet-stream` |
| `java.nio.file.Path` | Streamed from disk; repeatable; default content type `application/octet-stream` |
| `InputStream` | Streamed; **not repeatable**; default content type `application/octet-stream` |
| `FormData` | `application/x-www-form-urlencoded` |
| `MultipartData` | `multipart/form-data`; file and stream parts are streamed |
| `StreamingBody` (`out -> ...`) | Streamed; **not repeatable**, so it is never resent by retries or hedging |
| `body(value, TypeRef)` | Generic types keep their type for serialization |

`contentType(...)` overrides the default. For streamed bodies, `contentLength(n)` sets the length;
for in-memory bodies it must match.

```java
client.post().uri("/files").body(MultipartData.create()
        .file("file", Path.of("report.pdf"), MediaType.APPLICATION_OCTET_STREAM)
        .part("description", "Q3"));
client.post().uri("/login").body(FormData.of("user", "a").add("password", secret));
```

`FormData` is an ordered multi-value map: `create()`, `of(name, value, name, value, ...)`,
`add`, `set`, `remove`, `get(name)` (all values), `getFirst`, `asMap()`, `isEmpty()`. Responses
with `application/x-www-form-urlencoded` can be read as `FormData` too.

`MultipartData`:

| Method | Part |
|---|---|
| `part(name, value)` | Value written by its runtime type. Without a content type, `String` parts get none, `byte[]`, `Path` and `InputStream` get `application/octet-stream`, and other values the converter's default |
| `part(name, value, MediaType)` | Value converted for this content type, e.g. JSON metadata |
| `part(name, value, TypeRef, MediaType)` | Generic value |
| `file(name, Path, MediaType)` | File streamed from disk; the file name is the path's last element |
| `file(name, filename, content, MediaType)` | Any content (`byte[]`, `InputStream`, ...) sent with a file name |
| `add(MultipartData.Part)` | Full control, including per-part headers: `new Part(name, value, type, filename, contentType, headers)` |
| `parts()`, `isRepeatable()` | Read-only parts; `false` when any part is an `InputStream` |

Part values may be `String`, `byte[]`, `Path`, `InputStream` (not repeatable) or anything a
registered converter can write. Multipart is written by the request itself, not by a
`BodyConverter`.

### Conversion and Jackson

Built-in converters, in order: `ByteArrayConverter` (`byte[]`), `StringConverter` (`String`) and
`FormConverter` (`FormData`, reads and writes), then converters discovered through
`ServiceLoader` (`BodyConverterProvider`), such as JSON from `reqhelme-jackson`. The first converter
that accepts the type and content type wins. `discoverConverters(false)` leaves out discovered ones.

The `BodyConverter` SPI:

| Method | Contract |
|---|---|
| `canRead(Type type, MediaType contentType)` | `contentType` is `null` when the response has none |
| `canWrite(Type type, MediaType contentType)` | `contentType` is `null` when the converter may choose |
| `supportedMediaTypes(Type)` | Most preferred first; used for the default `Accept` header |
| `read(Type, MediaType, InputStream, ConversionHints)` | Returns the value; must not close the stream |
| `write(Object, Type, MediaType, OutputStream, ConversionHints)` | Writes with the resolved content type; must not close the stream |
| `defaultContentType(Type)` (default method) | Content type when none was requested: the first non-wildcard supported type, else `application/octet-stream` |

`BodyConverterProvider` has `create()` (called once per process; the converter must be thread-safe)
and `order()` (default 0; lower comes first). Register it in
`META-INF/services/io.github.reqhelme.client.convert.BodyConverterProvider`.

`ConversionHints` carries the request's `hint(key, value)` entries to converters: `get(key)`,
`get(key, Class)` (`null` if absent or of another type), `isEmpty()`, `asMap()`, plus the factories
`empty()` and `of(Map)`.

`TypeRef` captures generic types: `new TypeRef<List<Order>>() {}`, or `TypeRef.of(Type)` for a
reflective type you already have.

`reqhelme-jackson` provides `JacksonJsonConverter`:
- `JacksonJsonConverter.of(ObjectMapper)` uses the mapper as is and never reconfigures it;
  `createDefault()` uses a plain `JsonMapper`.
- Media types `application/json` and `application/*+json`; default content type
  `application/json`.
- `String`, `byte[]`, `FormData` and `InputStream` are left to the built-in converters, so JSON
  never re-encodes a raw string.
- `.hint(JacksonJsonConverter.HINT_VIEW, Public.class)` (key `"jackson.view"`) reads and writes
  with a Jackson view.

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
original cause; `getDirection()` is `SERIALIZE` or `DESERIALIZE`.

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
`UnknownHttpStatusException` (a status outside 100–599). All are `HttpStatusException`s:

| Method | Returns |
|---|---|
| `getStatus()`, `getResponseHeaders()` | Status and read-only response headers |
| `getResponseBodyAsByteArray()` | A copy of the captured body, at most `HttpStatusException.MAX_CAPTURED_BODY_BYTES` (64 KiB) |
| `isResponseBodyTruncated()` | Whether the body was cut at that limit |
| `getResponseBodyAsString()` | The captured body in the response charset (UTF-8 when none) |
| `getResponseBodyAs(Class / TypeRef)` | The captured body converted with the client's converters; `null` if empty |

The message holds method, redacted URI and status, never the body. `HttpStatusException.create(...)`
builds the right subtype; its `ErrorBodyReader` argument is the function `getResponseBodyAs` uses
(without one, `getResponseBodyAs` throws `IllegalStateException`).

Status handlers (`ResponseErrorHandler`) replace this behavior. A handler that throws fails the
request; a handler that returns normally accepts the response and body extraction continues.
`ResponseErrorHandler.ACCEPT` does just that:

```java
builder.defaultStatusHandler(HttpStatus::is4xxClientError, (request, response) -> {
    throw new BadRequestException(new String(response.body().readNBytes(1024)));
});
client.get().uri("/x").retrieve().onStatus(s -> s.value() == 409, (req, res) -> { throw new Conflict(); });
client.delete().uri("/x").retrieve().onStatus(s -> s.value() == 404, ResponseErrorHandler.ACCEPT).toBodilessEntity();
```

Request handlers are checked first, then client defaults. The first match wins.

A body larger than `maxResponseBodySize` fails with `ResponseTooLargeException`; `getLimit()`
returns the configured limit in bytes.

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

### HTTP utility types

Plain types in `io.github.reqhelme.client.http`, used throughout the API:

| Type | What it offers |
|---|---|
| `HttpHeaders` | Case-insensitive, ordered, multi-value headers: `add`, `addAll`, `set`, `setAll`, `remove`, `get` (list), `getFirst`, `contains`, `names`, `getContentType`/`setContentType`, `getContentLength`, `getAccept`/`setAccept`, `copy()`, `readOnly()`. Names must be RFC 9110 tokens (`isToken`); values must not contain CR, LF or NUL. Mutable and not thread-safe; `readOnly()` gives a shareable snapshot. Constants for common names and `CREDENTIAL_HEADER_KEYS` (`authorization`, `proxy-authorization`, `cookie`) |
| `MediaType` | `parse`, `parseList`, `type`, `subtype`, `parameter`, `charset`, `withParameter`, `withCharset`, `withoutParameters`, `includes`, `isCompatibleWith`, `suffix`; constants such as `APPLICATION_JSON`, `APPLICATION_NDJSON`, `TEXT_EVENT_STREAM`, `MULTIPART_FORM_DATA` |
| `HttpStatus` | Record with `value()`; `of(int)`, `is1xxInformational` ... `is5xxServerError`, `isError()` (4xx or 5xx), `isKnownSeries()` (100–599), `reasonPhrase()` (empty when unknown); constants for common codes |
| `HttpMethod` | `GET`, `HEAD`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`, `TRACE`, `valueOf(String)` for others; `isSafe()`, `isIdempotent()` |
| `ClientRequest` | What interceptors and transports see: `requestId()`, `method()`, `uri()`, `headers()`, `attributes()`, `body()`, `mutate()`. `ClientRequest.builder(method, uri)` creates one. `redactedUri(URI)` returns scheme, host, port and path only. The attribute `URI_TEMPLATE_ATTRIBUTE` holds the URI template |
| `RequestBody` | Sealed: `empty()`, `ofBytes`, `ofFile(Path)`, `ofStream(StreamingBody, length)`; `contentLength()` (-1 when unknown) and `repeatable()` |
| `RetryAfter` | `parse(String)` and `from(HttpHeaders)`: delay seconds or an HTTP date as a `Duration`; `ZERO` for a past date, `null` when absent or malformed |
| `HostPattern` | `parse("api.example.com" / "*.example.com" / "https://host:8443")`, `matches(URI)`, `isExact()`, `normalize(host)`. Exact on normalized names, never by substring; `*.` matches subdomains only |
| `UriSchemes` | `HTTP`, `HTTPS`, default ports, `isHttp` (http or https), `isHttps`, `effectivePort(scheme, port)` / `effectivePort(URI)` (explicit port or the scheme default; -1 if unknown) |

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
`ExecutionPhase.maySendRequest()` is true from `AWAIT_RESPONSE` on: a failure in such a phase may
have reached the server.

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

Context is captured when an async request is submitted and restored on the worker thread around
the work. Afterwards the worker gets back exactly what it had before; the scope never just clears
it. `Parallel`, `OrderedExecutor` and `Sequence.executeAsync(timeout, executor, propagators)` accept
propagators as well. A failing propagator never stops the others from being restored. Synchronous
calls run on the caller's thread and need no propagation.

A custom propagator implements three small types:

| Type | Contract |
|---|---|
| `ContextPropagator.capture()` | Runs on the submitting thread; returns a `Snapshot`. Capture immutable copies, never live objects such as a servlet request |
| `Snapshot.restore()` | Runs on the worker before the work; installs the captured state and returns a `Scope` |
| `Scope.close()` | Runs after the work; puts back the worker's previous state. `Scope.NOOP` does nothing |

`ContextPropagator.threadLocal(ThreadLocal)` and `ContextPropagator.ofMap(getCopy, set, clear)` are
ready-made: they restore the previous value (or remove it when there was none).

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

`toResult(Class / TypeRef)` returns a `RequestResult<T>` and never throws for request failures:

| Component / method | Content |
|---|---|
| `body()` | Converted body; `null` on failure or an empty body |
| `status()` | HTTP status; `null` if no response was received |
| `headers()` | Read-only response headers; empty without a response |
| `failure()` | The (mapped) failure, or `null` on success |
| `remoteOutcome()` | What is known about the remote effect (`ACCEPTED` for a successful 202) |
| `requestId()`, `elapsed()`, `phases()` | Diagnostic id, total time, time per `ExecutionPhase` |
| `isSuccess()`, `bodyIfPresent()`, `orElseThrow()` | `failure() == null`; `Optional` body; body or the failure rethrown |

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

`ReqHelmeIOException` is the one checked exception: an `IOException` that carries a
`ReqHelmeException` (`getFailure()`) through code that only allows `IOException`, such as
converters, transports and body streams. ReqHelme unwraps it, so callers see the original failure.

### Mapping failures to your exceptions

Handlers are scoped. **Resolution order: request → endpoint → client → host → global.** The first
scope with a matching handler wins. Within a scope, the handler for the closest superclass wins.

```java
// Global, client and host scopes
ExceptionHandlers handlers = ExceptionHandlers.builder()
        .global(ReqHelmeTimeoutException.class, e -> new UpstreamTimeout(e))
        .host("*.payments.example.com", HttpServerErrorException.class, e -> new PaymentsDown(e))
        .client("customers", HttpClientErrorException.class, (e, ctx) -> new CustomerApiError(ctx.uriTemplate(), e))
        .endpoint(HttpMethod.GET, "/customers/{id}", HttpClientErrorException.class, (e, ctx) -> new CustomerNotFound(e))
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
- `@ReqHelmeExceptionHandler` without a value handles the type of the first parameter.
  `@ReqHelmeExceptionHandler({TimeoutA.class, TimeoutB.class})` names the handled types explicitly.
- A mapper that returns `null` keeps the original exception. Mappers only change which exception
  is thrown; they cannot turn a failure into a result. Use [fallbacks](#fallbacks) for that.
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
| Network | `TransportException` | `getKind()` (`DNS`, `CONNECT`, `TLS`, `IO`, `PROTOCOL`), `getRemoteOutcome()` |
| Body conversion | `ConversionException` | `getDirection()` (`SERIALIZE` or `DESERIALIZE`) |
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

`ExceptionHandlers` is immutable:

| Method | Effect |
|---|---|
| `builder()`, `empty()`, `isEmpty()` | Create; the empty set |
| `Builder.global`, `.host`, `.client`, `.endpoint` | Register for a scope. All take an `ExceptionMapper` `(e, ctx) -> ...`; `global` and `host` also take a `Function` `e -> ...` |
| `Builder.advice(Object)` | Register the `@ReqHelmeExceptionHandler` methods of an `@ReqHelmeAdvice` object |
| `Builder.add(Scope, selector, type, mapper)` | Register for any `ExceptionHandlers.Scope` (`REQUEST`, `ENDPOINT`, `CLIENT`, `HOST`, `GLOBAL`); the selector is the endpoint, client name or host pattern |
| `merge(other)` | Combine two sets; conflicting registrations are rejected |
| `overriddenBy(other)` | Combine; `other` replaces registrations with the same scope, selector and type |
| `registrations()` | The `Registration(scope, selector, type, mapper)` list |
| `resolve(failure, context)` | The registration that would handle the failure, or `null` |

---

## 5. Resources and admission

### Transport and connection pools

The default transport is the JDK `HttpClient`, one per distinct transport configuration (connect
timeout, TLS, proxy, HTTP/2). Clients with equal settings **share** a pool through a
reference-counted registry, and different TLS or proxy settings never share one. Pass your own
transport with `builder.transport(...)`: the OkHttp transport, a `MockHttp`, or your own
`HttpTransport`. The transport reports its features via `capabilities()` (`TransportCapabilities`:
active cancellation, HTTP/2, connect-phase timings, per-request connect timeout, write timeout).

### Transport options and custom transports

The builder's transport settings (`connectTimeout`, `readInactivityTimeout`, `ssl`, `sslContext`,
`proxy`, `http2`, `maxResponseBodySize` and `transportOptions`) configure the **built-in** JDK
transport. Combined with `transport(...)`, `build()` throws `ReqHelmeConfigurationException`,
because the custom transport would silently ignore them. The exception is a transport whose
`HttpTransport.ignoresTransportOptions()` returns `true`; only test doubles should do that.
`MockHttp` does, so application configuration still loads when a test swaps the transport.

Configure a custom transport directly instead. All settings are in one immutable record:

| `TransportOptions` component | `DEFAULTS` | Wither |
|---|---|---|
| `connectTimeout` | 5 s (always capped by the request deadline) | `withConnectTimeout` |
| `readInactivityTimeout` | 15 s; `null` for none | `withReadInactivityTimeout` |
| `http2` | `true` | `withHttp2` |
| `tls` | `TlsSettings.defaults()` | `withTls` |
| `proxy` | `ProxySettings.jvmDefault()` | `withProxy` |
| `maxResponseBodyBytes` | -1 (unlimited) | `withMaxResponseBodyBytes` (positive or -1) |

Equal options share one pool; any difference gets its own.

```java
TransportOptions options = TransportOptions.DEFAULTS
        .withConnectTimeout(Duration.ofSeconds(2))
        .withTls(TlsSettings.defaults().trustStore(privateCa));
JdkHttpTransport jdk = JdkHttpTransport.create(options);     // you own it: close it on shutdown
ReqHelmeClient client = ReqHelmeClient.builder().transport(jdk).build();
```

`JdkHttpTransport` factories:

| Factory | Result |
|---|---|
| `create()` | Own `HttpClient` with `TransportOptions.DEFAULTS` |
| `create(TransportOptions)` | Own `HttpClient`; options it cannot honor (e.g. a SOCKS proxy) throw `ReqHelmeConfigurationException` |
| `wrap(HttpClient, Duration readInactivityTimeout)` | Uses your client; never closes it. Turn its redirects off, ReqHelme follows them |
| `shared()` | Process-wide transport with default options; never closed by clients |

Transports from `create` own their `HttpClient` and close it in `close()`. JDK redirects are always
off in `create`, because destination checks are ReqHelme's job.

`TransportTls.material(TlsSettings)` and `TransportTls.parameters(SSLContext, TlsSettings)` (package
`...transport.jdk`) give other transports the same TLS handling: an `SSLContext` with its
`X509TrustManager` (`null` when JDK defaults apply; a caller-supplied `SSLContext` is not covered)
and the protocol and cipher restrictions (`null` when none are set).

### OkHttp transport

`reqhelme-transport-okhttp` runs requests on OkHttp 5. OkHttp provides pooling, HTTP/2 and I/O;
ReqHelme keeps redirects, retries, admission and deadlines.

```java
OkHttpTransport okHttp = OkHttpTransport.create(TransportOptions.DEFAULTS.withHttp2(false));
ReqHelmeClient client = ReqHelmeClient.builder().transport(okHttp).build();

OkHttpTransport shared = OkHttpTransport.wrap(existingOkHttpClient);
```

- `create(TransportOptions)` builds an OkHttp client from the options: connect timeout, read
  inactivity (OkHttp read timeout), HTTP/2, proxy, TLS (trust store, client certificate,
  verification switches, pins, protocols, cipher suites) and the response size limit. OkHttp's own
  redirect following and connection-failure retries are switched off. It owns the client and shuts
  it down on `close()`.
- `wrap(OkHttpClient)` uses your client and never shuts it down. Turn off its redirect following
  (`followRedirects(false)`, `followSslRedirects(false)`) and `retryOnConnectionFailure(false)`
  yourself. Response size limits are not applied.
- A custom `SSLContext` in `TlsSettings` is not supported, because OkHttp needs its trust manager:
  use trust and key stores. Proxy credentials are not supported yet. Both throw
  `ReqHelmeConfigurationException`.
- Each call's OkHttp call timeout is the request's remaining deadline, so connect, send, wait and
  body read are all bounded. Cancellation calls `Call.cancel()`.
- With Spring, declare the transport as a bean and select it per client:
  `reqhelme.clients.<name>.transport: okHttpTransport`.

### Resource groups

A resource group gives some requests their own limits, executor and (optionally) their own
connection pool:

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .resourceGroup(ResourceGroup.named("bulk")
                .maxConcurrentRequests(4).maxQueuedRequests(20)
                .executor(bulkExecutor)
                .connectTimeout(Duration.ofSeconds(10)))         // settings of the group's own pool
        .resourceGroupResolver((method, uri, attributes) -> uri.getPath().startsWith("/export") ? "bulk" : null)
        .build();
client.get().uri("/reports").resourceGroup("bulk").retrieve().body(byte[].class);
```

| `ResourceGroup` method | Default (`named(name)`) | Notes |
|---|---|---|
| `named(String)` | own pool, 100 concurrent, 1000 queued | The name must be an HTTP token (letters, digits, `-`, `.`, `_` and similar; no spaces or `/`) |
| `maxConcurrentRequests(int)`, `maxQueuedRequests(int)` | 100, 1000 | At least 1 and 0 |
| `executor(Executor)` | the client's | For async requests of the group; never closed by ReqHelme |
| `connectTimeout`, `readInactivityTimeout`, `tls(TlsSettings)`, `proxy(ProxySettings)` | the client's | Settings of the group's pool |
| `transport(HttpTransport)` | none | A transport you own for this group; never closed by ReqHelme |
| `sharedConnections()` | off | Shares connections with clients and groups that have equal transport settings; only executor and limits are isolated |

A `ResourceGroupResolver` (`resolve(method, uri, attributes)`) picks a group for requests that did
not name one. It runs on the calling thread before submission, must be fast, and returns a
configured group name or `null` for the client default. An unknown group name, from the request or
the resolver, fails the request with `ReqHelmeConfigurationException`.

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
  - The full record is `AdaptiveConcurrencyPolicy(minLimit, maxLimit, initialLimit, tolerance,
    backoffRatio)`. `defaults()` uses tolerance 2.0 (latency above 2 × the best counts as overload)
    and backoff ratio 0.9 (shrink by 10 %). Validation: `1 <= minLimit <= initialLimit <= maxLimit`,
    `tolerance > 1.0`, `0.5 <= backoffRatio < 1.0`.

`ConcurrencyLimiter` is the limiter behind all of this, and the type passed to
`builder.globalLimiter(...)` (`null` disables the global limit for that client):

| Member | Meaning |
|---|---|
| `new ConcurrencyLimiter(name, maxConcurrent, maxQueued)` | `maxConcurrent >= 1`, `maxQueued >= 0` |
| `acquire(ExecutionContext)` | Waits for a `Permit` within the context's deadline; close the permit exactly once |
| `setLimit(int)` | Changes the limit at runtime: raising admits waiters at once, lowering lets running work finish |
| `maxConcurrent()`, `maxQueued()`, `inUse()`, `queued()`, `name()` | Current limit, queue bound, running and waiting counts |
| `AGING_STEP` | 500 ms: each step of waiting counts as one priority level higher |

### TLS, proxies and certificates

```java
builder.ssl(tls -> tls.trustStore(trustStore)
                      .keyStore(clientKeys, password)          // mutual TLS
                      .protocols("TLSv1.3")
                      .pins("sha256/AAAA..."));                // public key pinning
builder.proxy(ProxySettings.http("proxy.corp", 3128).credentials("user", secret));
```

| `TlsSettings` method | Default (`TlsSettings.defaults()`) |
|---|---|
| `trustStore(KeyStore)` | JVM trust store |
| `keyStore(KeyStore, char[] password)` | none (no client certificate); the password is copied |
| `sslContext(SSLContext)` | none; a ready context used as is |
| `verifyCertificates(boolean)`, `verifyHostname(boolean)` | `true`, `true` |
| `protocols(String...)`, `cipherSuites(String...)` | JVM defaults (empty) |
| `pins(String...)` | none |

- Certificate and host name verification are **on** by default. `verifyCertificates(false)` and
  `verifyHostname(false)` exist for controlled test environments; their use is logged as a
  warning.
- A pin has the form `sha256/<base64 of the SHA-256 of the SubjectPublicKeyInfo>`. The chain is still
  validated normally and must contain at least one pinned key.
- Use either `sslContext` or trust/key stores, not both. Verification switches and pins cannot be
  combined with a custom `SSLContext`, and pins need certificate verification. Conflicts fail when
  the client is built.
- Equal settings share a connection pool; different settings never share connections.
- In Spring Boot: `reqhelme.clients.<name>.ssl.bundle: <spring.ssl bundle>`.

| `ProxySettings` factory | Effect |
|---|---|
| `jvmDefault()` (default) | The JVM's `ProxySelector` (`https.proxyHost`, ...) |
| `direct()` | No proxy, even if one is configured for the JVM |
| `http(host, port)` | An HTTP proxy; HTTPS targets are tunneled with `CONNECT` |
| `selector(ProxySelector)` | Your own selector, e.g. with bypass rules |
| `.credentials(user, char[] secret)` | Basic proxy authentication, sent only to the proxy; not on `direct()` |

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
at most once per `checkInterval` (default 1 minute), or on `reload()`, which returns whether
anything was replaced. There is no background thread. A broken file keeps the previous material in
use and is reported by `lastError()`. Pooled connections keep their certificate until they close.
Write new files with an atomic move.

- Stores are PKCS#12 by default; `keyStore(path, password, type)` and
  `trustStore(path, password, type)` take another type, e.g. `"JKS"`.
- Configure a key store, a trust store or both. Without a trust store the JDK's trusted
  certificates apply.
- `build()` loads the stores immediately and throws `IllegalStateException` if one cannot be
  read, so a bad file fails at startup rather than at the first request.
- Passwords come from suppliers, are read only while loading and are wiped afterwards.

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
| `maxAttempts` | 3 | Total attempts including the first; 1 disables retries |
| `initialBackoff`, `multiplier`, `maxBackoff` | 200 ms, ×2, 2 s | Delay between attempts (`backoff(initial, growth, max)`) |
| `jitter` | 0.5 | Random spread of each delay (0.5 = up to ±50 %) |
| `retryStatuses` | 429, 502, 503, 504 | Statuses that are retried; transport failures are retried as well |
| `honorRetryAfter`, `maxRetryAfter` | true, 30 s | Use the server's `Retry-After`; a larger value ends the retries |
| `attemptTimeout` | none | Max wait for one attempt's response headers, capped by the total deadline |
| `budgetRatio`, `budgetMinPerSecond` | 0.2, 10 | Retry budget per client: 20 % of requests plus 10 per second; when exhausted, failures are returned instead (`budget(ratio, minPerSecond)`) |

- `RetryPolicy.NONE` is one attempt and no budget; `enabled()` is `maxAttempts > 1`.
- `withoutBudget()` limits retries only by `maxAttempts` and the deadline.
- `baseDelay(nextAttempt)` returns the backoff before an attempt (2 = first retry) without jitter.

**Rules that cannot be configured away:**
- A request that was provably not sent (connection refused, DNS, admission) may always be retried.
- One that may have reached the server is retried only if it is replay-safe: an idempotent
  method (GET, HEAD, OPTIONS, TRACE, PUT, DELETE), an `Idempotency-Key` header
  (`.idempotencyKey(...)`), or `.idempotent()`.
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
| slow calls: `slowCalls(duration, ratePercent)` | off (no duration, rate 100 %) |
| window size / minimum calls | 100 / 20 |
| open duration | 30 s |
| half-open trial calls | 5 |
| scope | `CLIENT` (one breaker per client) or `ORIGIN` (one per origin of each client, bounded) |

Failures: 5xx responses, transport failures and timeouts. 4xx responses, caller cancellation and
local admission rejections are not failures. Slow calls count only once `slowCalls(...)` sets a
duration; then the breaker also opens when the share of calls slower than it reaches the rate.
Rate thresholds are 1 to 100; window size, minimum calls and half-open calls are at least 1.
While open, calls fail immediately with `CircuitBreakerOpenException` (remote outcome
`NOT_SENT`). YAML: `circuit-breaker.*`.

### Rate limiting

`builder.rateLimit(RateLimitPolicy.of(100, Duration.ofSeconds(1)))` allows at most `permits`
attempts per `period` as a token bucket, so bursts up to `permits` pass at once. Every attempt,
including retries, takes a permit. A request waits for a permit only if it fits in its remaining
deadline; otherwise it fails with `RateLimitedException` without being sent (remote outcome
`NOT_SENT`). There is no default quota: it must come from the downstream contract. YAML:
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
  doubling load during an outage. Without a token the request just waits for its first copy.
  `withBudget(budgetRatio, maxTokens)` changes it: the ratio must be in (0, 1], `maxTokens` at
  least 1.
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
  At least one must be configured.
- Rejections are never sent and fail with Resilience4j's own exceptions (`RequestNotPermitted`,
  `BulkheadFullException`, `CallNotPermittedException`), which exception handlers can map.
- The breaker records transport failures and responses matching `failureStatus` (default:
  `HttpStatus::is5xxServerError`) as errors. A failing response is recorded as a
  `Resilience4jInterceptor.FailureStatusException` (with `status()`); it is never thrown to callers,
  who still get the response.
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
  `removeListener` unregisters one. A throwing listener is logged and ignored.
- With Spring, declare a `RuntimePolicies` bean and reference it per client:
  `reqhelme.clients.<name>.runtime-policies: paymentPolicies`.

| `RuntimePolicies.Update` method | Effect |
|---|---|
| `timeout(Duration)`, `retry(RetryPolicy)`, `circuitBreaker(policy)`, `rateLimit(policy)`, `maxConcurrentRequests(Integer)` | Override that setting; `null` restores the client's own |
| `noCircuitBreaker()`, `noRateLimit()` | Turn the client's breaker or rate limit off until changed again |
| `clear()` | Remove every override (what `reset()` does) |

An update starts from the current overrides. `update(...)` and `reset()` return the published
`Snapshot`; `current()` returns the latest one. `Snapshot` components: `version` (0 at creation,
+1 per change), `updatedAt`, `timeout`, `retry`, `circuitBreaker`, `circuitBreakerOff`,
`rateLimit`, `rateLimitOff`, `maxConcurrentRequests` (a `null` value means "the client's own"),
and `isEmpty()`. `RuntimePolicies.create(Clock)` takes the clock for `updatedAt`, for tests.

### Standalone resilience components

The building blocks are public and thread-safe, for use outside a client (for example in your own
interceptor):

| Type | API |
|---|---|
| `CircuitBreaker` | `new CircuitBreaker(name, CircuitBreakerPolicy, MonotonicClock)`; `tryAcquire()`, then exactly one of `onSuccess(durationNanos)`, `onFailure(durationNanos)` or `onIgnored()` per acquired call; `state()` (`CLOSED`, `OPEN`, `HALF_OPEN`), `name()` |
| `RateLimiter` | `new RateLimiter(RateLimitPolicy, MonotonicClock)`; `reserve(maxWaitNanos)` returns the nanoseconds to wait (0 = now) or -1 if no permit is free in time; `release()` returns an unused reservation; `policy()` |
| `RetryBudget` | `new RetryBudget(ratio, minPerSecond, MonotonicClock)`; `onRequest()` deposits `ratio`, `tryRetry()` withdraws one token, `enabled()`. The balance is capped at `max(10, 10 × minPerSecond)` |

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
are removed on cross-origin redirects. A client with `auth(provider)` but neither a base URL nor
hosts is rejected at build time.

| `Auth` factory | Provider |
|---|---|
| `bearer(String)`, `bearer(Supplier<String>)` | `Authorization: Bearer <token>`; the supplier is read for every attempt and must be fast |
| `basic(String username, char[] password)` | HTTP Basic, UTF-8. The username must not contain `:`; the password array is not kept |
| `apiKey(headerName, key)` | The key in a header of your choice |
| `tokens(TokenSource[, TokenCacheOptions])` | A caching `TokenCache`; see below |
| `sharedTokens(TokenSource, SharedTokenStore, key[, TokenCacheOptions])` | A `TokenCache` that shares tokens between instances |
| `tokens(source, options, MonotonicClock)`, `sharedTokens(source, store, key, options, MonotonicClock, Clock)` | The same with controllable clocks, for tests |

Credentials containing CR, LF or NUL are rejected. `Auth.BEARER_PREFIX` (`"Bearer "`) and
`Auth.BASIC_PREFIX` (`"Basic "`) are the scheme prefixes.

A custom `AuthProvider` implements `apply(ClientRequest.Builder, AuthContext)`. It is called once
per physical attempt, after interceptors and just before sending, so retries use fresh
credentials. `AuthContext` gives `requestId()`, `deadline()` (credential acquisition must not wait
beyond it) and `uri()`. Report failures as `AuthenticationException`; the request is then not
sent.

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

| `TokenCacheOptions` component | Default | Notes |
|---|---|---|
| `headerName`, `prefix` | `Authorization`, `"Bearer "` | `header(name, prefix)`; the prefix may be empty |
| `refreshBefore` | 30 s | Capped at half the token's lifetime, with jitter |
| `clockSkew` | 5 s | Capped at a tenth of the lifetime |
| `fetchTimeout` | 10 s | Positive; shared by all requests waiting for the fetch |
| `failureBackoff` | 1 s | Fail fast for this long after a failed fetch |
| `onRejectedToken` | `REFRESH_AND_RETRY` | See below |
| `rejectionStatuses` | `{401}` | Non-empty, 4xx only |

The canonical constructor takes all eight components; the six-argument constructor (without the
last two) uses the default rejection handling. `TokenCache.invalidate()` drops the cached token so
the next request fetches a new one.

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

`OAuth2ClientCredentials` (RFC 6749 client credentials grant):

| Builder method | Default | Notes |
|---|---|---|
| `builder(URI tokenUri)` | | http or https only |
| `clientId(String)` | required | |
| `clientSecret(String)`, `clientSecret(Supplier<String>)` | required | The supplier is read on each fetch, so rotation needs no restart |
| `scope(String...)`, `audience(String)` | none | Scopes are sent space-separated |
| `clientAuthentication(ClientAuthentication)` | `BASIC_HEADER` | `BASIC_HEADER`: `Authorization: Basic` header (RFC 6749 recommendation). `REQUEST_BODY`: `client_id` and `client_secret` form fields |
| `client(ReqHelmeClient)` | a shared internal client with a 30 s timeout | For mutual TLS or a proxy. It must not authenticate with this token source |

Client-credentials tokens are fetched again rather than refreshed.

`JsonTokenEndpoint` is for non-standard login APIs that return the token in JSON:

| Builder method | Default | Notes |
|---|---|---|
| `builder(URI)` | | |
| `method(HttpMethod)` | `POST` | |
| `header(name, String / Supplier)` | none | Suppliers are read on each fetch |
| `formField(name, String / Supplier)` | none | Sent as `application/x-www-form-urlencoded` |
| `jsonBody(Supplier<String>)` | none | Raw JSON body; cannot be combined with form fields |
| `accessTokenPath(String)` | required | Dotted path, e.g. `access_token` or `data.token` |
| `expiresIn(path, ChronoUnit)` | none | Relative lifetime field |
| `expiresAt(path)` | none | Absolute expiry: epoch seconds or an ISO-8601 instant |
| `fixedLifetime(Duration)` | none | The provider's documented lifetime when the response has none |
| `refreshTokenPath(path)` | none | Where the refresh token is |
| `refresh(URI endpoint, String field)` | none; field `DEFAULT_REFRESH_FIELD` (`"refresh_token"`) | Refresh endpoint receiving the refresh token as a form field; a failed refresh falls back to a new login |
| `client(ReqHelmeClient)` | the shared internal client | |

At most one of `expiresIn`, `expiresAt` and `fixedLifetime` may be set. With none of them, or
when the field is missing, the token has no known lifetime: it is used until the server rejects
it, and no expiry is guessed (JWT claims are never read).

Custom sources implement `TokenSource`:

| Method | Contract |
|---|---|
| `fetch(Deadline)` | Obtain a token within the deadline. Called by one thread at a time per cache |
| `refresh(AccessToken current, Deadline)` | Renew a token that has a refresh token; the default calls `fetch` |
| `invalidate(AccessToken)` | Called once when the server rejected the token; sources that cache or share tokens drop it. Default: nothing |

They return an `AccessToken(value, lifetime, refreshToken)`, or `AccessToken.of(value, lifetime)`
without a refresh token. `lifetime` is counted from receipt; `null` means unknown, and such a token
is used until it is rejected. `toString()` never prints the token.

Token endpoint responses are capped at 64 KiB. Error bodies, secrets and tokens never appear in
exceptions or logs. Failures raise `AuthenticationException` (remote outcome `NOT_SENT`). When the
endpoint answered with a non-2xx status, the cause chain contains a `TokenEndpointException` (an
`IOException`) whose `getStatus()` returns it; `AuthenticationException.getTokenEndpointStatus()`
finds it for you.

YAML (per client only; credentials are rejected in `reqhelme.defaults`):
`auth.bearer-token`, `auth.basic.username|password`,
`auth.oauth2.token-uri|client-id|client-secret|scopes|audience|on-rejected-token|rejected-token-statuses`,
`auth.provider` (an
`AuthProvider` bean name) and `auth.hosts`. `auth.oauth2` always uses `BASIC_HEADER` client
authentication. Its token requests use the client's `transport` bean when one is set (the client's
own or from `reqhelme.defaults`); otherwise they use the client's `ssl` and `proxy` settings, again
falling back to `reqhelme.defaults`, with a 30 s timeout. For other needs, declare the provider in
code and reference it with `auth.provider`.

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

To use another store, implement `SharedTokenStore` (thread-safe):

| Method | Contract |
|---|---|
| `get(key)` | `Optional<SharedToken>` |
| `put(key, SharedToken)` | Store the token |
| `remove(key, tokenValue)` | Remove the entry only if it still holds `tokenValue`, so a newer token from another instance survives |

`SharedToken(value, expiresAt)` is a serializable record; `expiresAt` is a wall-clock `Instant`, or
`null` when the issuer gave no lifetime. `toString()` never prints the value. Use one key per
credential identity and never put secrets in it.

`SpringCacheTokenStore(Cache)` is the Spring adapter. Expiry is checked on read, so give the cache a
time-to-live longer than your token lifetimes to keep old entries from lingering. Its `remove` is
not atomic: a token stored by another instance between the check and the eviction is lost and
fetched again.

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

The HMAC-SHA256 covers, one per line: method, raw path with query, lower-case `host[:port]`,
timestamp and digest. `HmacRequestSigner.defaultCanonicalString(SigningInput)` builds that string.
Replace it with `canonicalString(fn)`, where `SigningInput(method, uri, epochSeconds,
contentDigest)` holds the inputs, and the header names with `timestampHeader` and
`signatureHeader`.

- `hosts(...)` is required (`build()` throws otherwise). Hosts match exactly, case-insensitively;
  requests to other hosts pass through unsigned.
- Streaming bodies cannot be digested in advance and are refused with
  `ReqHelmeConfigurationException`. With `allowUnsignedStreamingBodies()` they are signed with
  `UNSIGNED-PAYLOAD` in place of the digest.
- Retries resend the same signed request, so the timestamp is that of the first attempt.
- `clock(Clock)` sets the timestamp source, for tests.
- The key is read per request, and only a copy of it is wiped. An empty key fails the request.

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

### Cache storage API

`ResponseCache` is the storage SPI. Keys already contain the request identity, so implementations
never inspect them. Calls run on request threads inside the deadline: be thread-safe and fast, and
give a remote store its own short timeout.

| Method | Contract |
|---|---|
| `get(key)` | The entry, or `null` |
| `put(key, CachedResponse)`, `invalidate(key)`, `invalidateAll()` | Store and remove |
| `isShared()` | Default `false`; `true` for caches other processes or users read, which then never store `private` responses |

`CachedResponse(status, headers, body, storedAt, freshFor, varyValues)` is the stored entry:
`storedAt` is when the response was received and never changes, `freshFor` is how long it counts as
fresh for cache-first reads, and `varyValues` holds the request header values it varies on.
Helpers: `age(Instant now)`, `isFresh(Instant now)` and `sizeBytes()` (approximate).

| Implementation | Notes |
|---|---|
| `InMemoryResponseCache.create()` / `new InMemoryResponseCache(maxEntries)` | LRU, 1000 entries by default, 64 MiB in total, at most `MAX_ENTRY_BYTES` (1 MiB) per entry; larger entries are not stored. `size()`, `invalidate`, `invalidateAll` |
| `SpringCacheResponseCache(Cache, boolean shared)` | Any Spring `Cache` backend. Entries are stored as bytes; unreadable entries are evicted and treated as misses. Size and expiry are configured on the backend |

`CachedResponseCodec.encode(CachedResponse)` and `decode(byte[])` turn entries into bytes for
plain Java stores (Redis, Memcached, files). The format is versioned and holds no class names, so
decoding never instantiates arbitrary types; data with an unknown magic number or version is
rejected with `IllegalArgumentException`.

---

## 9. Observability

### Logging

```java
builder.logging();                                        // table format, basic detail
builder.logging(LoggingOptions.defaults()
        .format(LogFormat.JSON)
        .detail(LoggingOptions.Detail.HEADERS)
        .slowThreshold(Duration.ofMillis(500))            // log successes only when slower
        .redactor(Redactor.defaults().withSensitiveHeaders("X-Internal"))
        .sink(line -> myLogger.info(line)));
builder.logging(LoggingOptions.defaults().sampleSuccesses(0.1));   // or log 10 % of successes
client.get().uri("/x").logging().retrieve().body(X.class);   // just this request
```

| Format | Use |
|---|---|
| `TABLE` (default) | Multi-line, with a phase table and the slowest phase marked |
| `TREE` | Compact tree of phases |
| `COMPACT` | One line |
| `JSON` | One line of JSON for log pipelines |
| `PRETTY_JSON` | Indented JSON |

| `LoggingOptions` component | Default (`defaults()`) |
|---|---|
| `detail` | `BASIC` (method, URI, status, outcome, timings); `HEADERS` adds redacted request and response headers |
| `format` | `TABLE` |
| `slowThreshold` | none |
| `redactor` | `Redactor.defaults()` |
| `sink` | `null`: the System.Logger `io.github.reqhelme.http` |
| `successSampleRate` (`sampleSuccesses`) | 1.0 |

- Without a sink, output goes to the System.Logger `LoggingObserver.LOGGER_NAME`
  (`io.github.reqhelme.http`): INFO for success, WARNING for every other outcome. SLF4J and Log4j
  bridges pick it up. With a sink, every line goes to the sink.
- **Bodies are never logged.**
- Every outcome other than `SUCCESS` is always logged. A slow threshold logs only successes at or
  above it; the sample rate then has no effect. Without a slow threshold, `sampleSuccesses(rate)`
  logs that share of successes.
- URIs are logged without query strings.
- `LoggingObserver` (`new LoggingObserver(LoggingOptions)`) is the observer behind `logging(...)`;
  register it yourself with `observer(...)` if you need it next to others.
  `SummaryFormatter.format(RequestSummary, LogFormat)` renders a summary in any of the formats.

Headers (detail `HEADERS`) are redacted by a `Redactor`:

| Member | Behavior |
|---|---|
| Built-in names, always masked | `Authorization`, `Proxy-Authorization`, `Cookie`, `Set-Cookie`, `X-Api-Key`, `Api-Key`, `X-Auth-Token`, `X-Csrf-Token` |
| Built-in name fragments | Any header whose name contains `token`, `secret`, `password`, `apikey`, `api-key`, `session` or `credential` |
| `withSensitiveHeaders(String...)` | Adds names; built-in ones can never be removed |
| `isSensitive(name)` | Whether a header is masked (case-insensitive) |
| `redact(HttpHeaders)` | A read-only copy with sensitive values replaced by `Redactor.MASK` (`***`) and the rest sanitized |
| `sanitize(String)` (static) | Replaces control characters with spaces (no log injection) and truncates values longer than 512 characters, adding `...` |

### Request summaries and observers

Every completed request produces one `RequestSummary` (built only when an observer is registered):
- `requestId`, `clientName` and `resourceGroup` (`null` when absent), `method`, the redacted `uri`
  (scheme, host, port and path) and `uriTemplate`;
- `status` (-1 if no response was received), `outcome`, `remoteOutcome`, `failure` (a
  `RequestSummary.Failure(type, message)` with a sanitized message, or `null`);
- `startedAt` (wall clock, display only), `elapsed`, `phases` (phases that did not run are
  absent), `attempts` (1 without retries, 0 if nothing was sent);
- `source` (`NETWORK`, `CACHE`, `CACHE_FALLBACK`, `REVALIDATED`);
- `requestHeaders` and `responseHeaders`, redacted, or `null` unless an observer asks for them;
- `slowestPhase()`: the phase that took longest, or `null`.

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

`create(registry, meterName)` and `create(registry, observationName)` choose other names; the
defaults are the `DEFAULT_NAME` constants of each class.

`MicrometerObserver` records one timer per logical request (retries are not counted separately)
with these tags:

| Tag | Value |
|---|---|
| `client`, `group` | Client name and resource group, or `none` |
| `method` | HTTP method |
| `uri` | The URI template, or `none` for a concrete URI, so ids never become tag values |
| `status` | Status code, or `NONE` when no response was received |
| `outcome` | `RequestSummary.Outcome` (`SUCCESS`, `HTTP_ERROR`, `TIMEOUT`, ...) |

`ObservationInterceptor` creates a Micrometer `Observation` per exchange; with Micrometer Tracing it
creates client spans and injects trace headers such as `traceparent`. Its low-cardinality key
values follow Spring's HTTP client conventions:

| Key | Value |
|---|---|
| `method` | HTTP method |
| `uri` | The URI template, or `none` |
| `client.name` | Target host, or `none` |
| `status` | Status code, or `CLIENT_ERROR` when no response was received |
| `outcome` | By status series: `INFORMATIONAL`, `SUCCESS`, `REDIRECTION`, `CLIENT_ERROR`, `SERVER_ERROR`; `UNKNOWN` on failure |
| `exception` | Simple class name of the failure, or `none` |

Register it as the **first** interceptor so the observation covers the whole exchange, including
retries and redirects. It ends when response headers arrive, so body reading is not included. With
a no-op registry it does nothing.

The Spring Boot starter wires one of them: `ObservationInterceptor` with the application's
`ObservationRegistry` when there is exactly one and it is not a no-op registry, otherwise
`MicrometerObserver` with the `MeterRegistry` when there is exactly one, otherwise nothing.

### Lifecycle events

`builder.lifecycleListener(event -> ...)` receives `LifecycleEvent` records:

| Component | Content |
|---|---|
| `requestId` | Diagnostic id |
| `type` | `PHASE_STARTED`, `PHASE_ENDED`, `SUCCEEDED`, `FAILED` |
| `phase` | The `ExecutionPhase` the event refers to |
| `elapsedNanos` | Monotonic time since the request started |
| `phaseNanos` | Duration of the phase for `PHASE_ENDED`, otherwise -1 |
| `failure` | The terminal failure for `FAILED`, otherwise `null` |

Listeners run synchronously on the request's thread, so keep them cheap and non-blocking.
Exceptions they throw are ignored. With no listener, no events are created.
`LifecycleListener.composite(a, b, ...)` combines listeners in order (one failing listener does not
stop the next), and `LifecycleListener.NOOP` ignores everything.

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

The dashboard needs a web application (servlet or reactive) and `reqhelme.dashboard.enabled=true`.
It records the requests of Spring-managed clients only: the injected builder, the general client,
named clients and builders from `ReqHelmeClients`. Clients built with `ReqHelmeClient.builder()`
are not recorded unless you register the `DiagnosticsRecorder` bean (`reqHelmeDiagnosticsRecorder`)
as their observer.

| Endpoint | Content |
|---|---|
| `GET {path}`, `GET {path}/` | HTML page (no external assets; polls every 5 s only while visible) |
| `GET {path}/api/overview` | Totals and per client/endpoint series |
| `GET {path}/api/requests?page=&size=&outcome=&client=` | Recent requests, newest first |
| `GET {path}/api/requests/{id}` | One request with its phase timeline; 404 if not retained |
| `GET {path}/api/config` | Selected raw property values; see below |

- `/api/requests`: `page` is 0-based (default 0); `size` defaults to 50 and is clamped to 1–200;
  `outcome` matches a `RequestSummary.Outcome` case-insensitively; `client` matches the client name
  exactly. Invalid numbers fall back to the defaults.
- Overview JSON: `startedAt`, `now`, `retained`, `maxRetained`, `dropped`, `sampledOut`,
  `successSampleRate`, `total` and `series`. Each series has `client` and `endpoint` (method and
  URI template; absent on `total`), `count`, `p50Ms`, `p95Ms`, `p99Ms`, `maxMs`, `retries`,
  `cacheHits`, `recovered` and `outcomes` (count per outcome). Requests without a client name are
  listed as `(unnamed)`, without a template as `(no template)`.
- Request list JSON: `page`, `size` and `items`. Each item, like `/api/requests/{id}`, is the
  `JSON` log format of a summary: `requestId`, `client`, `resourceGroup`, `method`, `uri`,
  `uriTemplate`, `status`, `outcome`, `remoteOutcome`, `startedAt`, `elapsedMs`, `attempts`,
  `source`, `phasesMs` (per phase name) and, on failure, `error` (`type`, `message`).
- `/api/config` shows `defaults` and `clients` as written in `reqhelme.*` properties, and only
  these fields when set: `baseUrl`, `timeout`, `connectTimeout`, `maxConcurrentRequests`, `retry`
  (enabled), `circuitBreaker` (enabled), `verifyCertificates`, `verifyHostname` and
  `authenticated` (true when any auth property is set). It is not the effective configuration:
  `extends`, customizers, `reqhelme.defaults` inheritance and settings made in code are not
  reflected, and credentials, headers and bean references are never shown.

`DiagnosticsRecorder` is a `RequestObserver`:
`new DiagnosticsRecorder(maxRetained, maxAge, Clock[, successSampleRate])`, `overview()`,
`requests(page, size, Predicate<RequestSummary>)` (newest first) and `request(requestId)`. The
records `Overview` and `SeriesView` hold the values above.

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
- `RequestScope.current()` returns the active scope. `scope.cancel()` cancels its running and
  future requests and its child scopes. `scope.checkActive()` throws the scope's timeout or
  cancellation exception once it has stopped; `failure()` returns that exception.
- `scope.within(() -> ...)` runs code with the scope on another thread.
- Async requests capture the scope at submission. The scope is visible to `Parallel`, `Sequence`
  and `OrderedExecutor` work started inside it, not to threads the body starts itself.
- Scope headers cannot be credentials (`IllegalArgumentException`), because they would go to every
  host. Request headers and attributes take precedence over the scope's.
- Plain Java code is not interrupted at the deadline; call `checkActive()` between long steps.

| API | Effect |
|---|---|
| `RequestScope.call(timeout, body)`, `RequestScope.run(timeout, runnable)` | Shorthand for `builder().timeout(timeout).call/run(...)` |
| `Builder.timeout`, `.header`, `.attribute`, `.call(body)`, `.run(runnable)` | Without `timeout` the scope inherits the enclosing deadline (none at top level) |
| `id()`, `parent()`, `deadline()`, `remaining()`, `elapsed()` | Identity and timing |
| `headers()`, `attributes()` | Read-only values added to every request |
| `cancellation()`, `isCancelled()` | The cancellation signal (`onCancel` callbacks) |
| `deadlineOn(MonotonicClock)` | The deadline on another clock, for clients with their own clock |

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
or cancellations of the sequence itself are never recovered.

| API | Effect |
|---|---|
| `start(name, supplier)`, `start(supplier)` | First step; unnamed steps are called `step-1`, `step-2`, ... |
| `then(name, fn)`, `then(fn)` | Next step, given the previous result |
| `recover(fn)`, `recover(predicate, fn)` | Replace a failure of any earlier step (all, or matching ones) with a value |
| `execute()` | Run on the calling thread inside the current scope, with no extra time limit |
| `execute(timeout)` | Run on the calling thread with a total budget |
| `executeAsync(timeout[, executor[, propagators]])` | Run on a virtual thread (or `executor`); the current scope is captured now, and cancelling the future cancels the running step |
| `describe()` | Step names in order, e.g. `customer -> order -> order-recovery -> payment` |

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
- `Parallel.run(steps...)` runs with the defaults: fail-fast, all at once, within the current
  scope's deadline. Step names must be unique, and at least one step is required.
- `Step.required(name, supplier)` and `Step.optional(name, supplier)`; an optional step's failure
  does not fail the group.

| `ParallelResult` | Returns |
|---|---|
| `get(step)` | The value; `NoSuchElementException` (cause = failure) if the step did not succeed |
| `find(step)` | `Optional` value; empty if it did not succeed or returned `null` |
| `status(step)` | `SUCCEEDED`, `FAILED`, `CANCELLED` (started, then stopped by fail-fast, timeout or cancellation) or `NOT_STARTED` (the group stopped first) |
| `failure(step)` | `Optional<RuntimeException>` |
| `outcomes()` | Map of step name to `StepOutcome(name, required, status, value, failure, elapsed)`, in the order given |
| `allSucceeded()` | `true` when every step, required or optional, succeeded |
| `elapsed()` | Wall time of the group |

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
- `activeKeys()` counts keys with a running or queued task; `queuedTasks()` counts tasks waiting
  behind a running one.

| Builder method | Default | Notes |
|---|---|---|
| `name(String)` | `ordered` | Used in rejection messages |
| `maxKeys(int)` | 10 000 | Keys with running or queued work |
| `maxQueuedPerKey(int)` | 1 000 | Tasks waiting behind one key |
| `maxQueued(int)` | 100 000 | Waiting tasks across all keys |
| `queueTimeout(Duration)` | 30 s | `null` waits until the scope's deadline |
| `taskTimeout(Duration)` | none | Budget of each task from acceptance, including queue time |
| `failurePolicy(FailurePolicy)` | `CONTINUE` | `HALT_KEY` fails the tasks queued behind a failure |
| `executor(Executor)` | a virtual thread per task | Never closed by `OrderedExecutor` |
| `contextPropagator(ContextPropagator)` | none | Carries the submitter's context into each task; may be called several times |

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
        .operationTimeout(Duration.ofMinutes(2))                   // default 30 s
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

| `RemoteOperationPolicy.Builder` method | Default |
|---|---|
| `state(Function<RemoteResponse<S>, RemoteState>)` | `RemoteOperationPolicy.defaultState(status)`: 202 is `PENDING`, any other 2xx or 303 is `SUCCEEDED`, anything else `FAILED` |
| `statusLocation(Function<RemoteResponse<S>, String>)` | The submission response's `Location` header (absolute or relative) |
| `resultLocation(Function<RemoteResponse<S>, String>)` | The final status response's `Location` header |
| `interval(Duration)` | 1 s (first delay between polls) |
| `maxInterval(Duration)` | 10 s |
| `backoff(double multiplier)` | 1.5 |
| `jitter(double)` | 0.2 |
| `operationTimeout(Duration)` | 30 s |
| `pollTimeout(Duration)` | 10 s |
| `maxPolls(int)` | 1000 |
| `maxConsecutivePollFailures(int)` | 3 |
| `honorRetryAfter(boolean, Duration max)` | on, at most 5 min |
| `allowedHosts(String...)` | none: only the submission's origin (scheme, host, port) |

`RemoteOperationPolicy.builder(Class)` or `builder(TypeRef)` sets the status body type. A policy is
immutable; share one per API.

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
- `RemoteOperationException.getLastResponse()` returns the last response received, or `null`.
  Stopping to poll never cancels the remote work.

| `RemoteOperation` method | Returns |
|---|---|
| `submit(client, request, policy)`, `resume(client, statusUri, policy)` | Start, or continue from a stored status URI |
| `id()`, `statusUri()` | Identity; the status URI is `null` if the operation finished on submission |
| `acknowledgement()` | The submission response; `null` for a resumed operation |
| `state()`, `latest()`, `isDone()`, `remaining()` | Latest known `RemoteState`, latest response, whether settled, time left of the budget |
| `pollNow()` | Polls once and returns the state |
| `await()`, `awaitAsync()` | Polls until settled |
| `awaitResult(Class / TypeRef)` | Waits for success, then GETs the result location |
| `cancelLocally()` | Stops polling and fails waiters with a caller cancellation |

Each response is a `RemoteResponse<S>(uri, status, headers, body)` record: the requested URI, the
status, read-only headers and the converted status body (`null` when there was none).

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
- Defaults: `budget` 5 s, `lookups` 3 with 200 ms between them, no resubmission. `lookup(...)` is
  required.
- A lookup returns `LookupResult.found(value)`, `absent()` (only when the answer is authoritative)
  or `unknown()` (cannot tell yet, e.g. the index lags); `kind()` and `value()` read it.
- `execute()` returns `Reconciliation.Result(value, path, originalFailure)`: `originalFailure` is
  the unknown-outcome failure that started reconciliation, or `null` for `DIRECT`.
  `executeForValue()` returns just the value.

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

| `WebhookVerifier.Builder` method | Default |
|---|---|
| `signatureHeader(name)` | required. Several comma-separated signatures (and repeated headers) are accepted |
| `signaturePrefix(prefix)` | none; compared case-insensitively |
| `encoding(Encoding)` | `HEX` (or `BASE64`) |
| `algorithm(String)` | `HmacSHA256` (any `javax.crypto.Mac` name) |
| `secret(Supplier<byte[]>)` | at least one; call again per extra secret during a rotation |
| `timestampHeader(name)` | none; enables the freshness check (epoch seconds) |
| `tolerance(Duration)` | 5 min |
| `signedPayload(SignedPayload)` | `BODY`; `TIMESTAMP_DOT_BODY` signs `<timestamp>.<body>` and needs a timestamp header |
| `idHeader(name)` | none; when set, the id is required |
| `replayGuard(ReplayGuard)` | none; needs an id header |
| `maxBodyBytes(int)` | 1 MiB |
| `clock(Clock)` | system UTC, for tests |

`verify(headers, body)` returns a `VerifiedWebhook(id, timestamp, headers, body)` (`id` and
`timestamp` are `null` when not configured; `bodyAsString()` decodes UTF-8). The failure reasons
(`WebhookVerificationException.getReason()`) are `MISSING_SIGNATURE`, `INVALID_SIGNATURE`,
`MISSING_TIMESTAMP`, `INVALID_TIMESTAMP`, `STALE_TIMESTAMP`, `MISSING_ID`, `REPLAYED` and
`TOO_LARGE`.

- `ReplayGuard` has one method, `firstSeen(id, keepUntil)`: `true` the first time, `false` for a
  repeat. The verifier keeps ids for twice the tolerance. `InMemoryReplayGuard.create(maxEntries[,
  Clock])` is a bounded single-instance guard that drops the oldest ids first.
- `OperationStore` is the persistence SPI: `save(PendingOperation)`, `remove(key)` and
  `pending()`. `PendingOperation(key, statusUri, createdAt)` holds no bodies or credentials.
- `OperationCallbacks.create()` (memory only), `create(store)`, or
  `create(store, maxPending, clock)`. `register(key, operation)` throws `IllegalStateException`
  when the key is already registered or too many operations are pending. `signal(key)` returns
  `false` when no operation is registered under the key. `operation(key)` returns the pending
  operation; `pendingCount()` counts them. `restore` needs a store.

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

| Limit | Default (`StreamLimits.DEFAULTS`) | Wither |
|---|---|---|
| Whole stream | the request's `timeout`: set a long one for streams | |
| First event or line | 30 s | `withFirstEvent` |
| Idle between lines (SSE comments count) | 60 s | `withIdle` |
| Size of one event or line | 1 MiB | `withMaxEventBytes` |

`ServerSentEvents.open(request[, limits])` and `NdJson.open(request, decoder[, limits])` open a
stream. `EventStream` is `Iterable` and has `hasNext()` (blocks until the next item; `false` at the
end or after `close()`), `next()`, `stream()` (closing the `Stream` closes the event stream),
`itemCount()` (items delivered so far), `lastEventId()` and `retry()` (SSE only, otherwise `null`).
An SSE event without an `event` field has the type `ServerSentEvent.DEFAULT_EVENT` (`"message"`).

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

| `WebSocketConnector.Builder` method | Default |
|---|---|
| `connectTimeout(Duration)` | 10 s (TCP connect plus handshake) |
| `idleTimeout(Duration)` | off |
| `sendTimeout(Duration)` | 10 s |
| `maxMessageBytes(int)` | 1 MiB |
| `subprotocol(String)` | none; call once per offered subprotocol |
| `header(name, value)` | none; handshake header (protocol headers are managed by the JDK and ignored) |
| `headerProvider(HeaderProvider)` | none |
| `auth(AuthProvider)` | none; applied only to the handshake of the URI being connected |
| `sslContext(SSLContext)` | JDK default |

| `WebSocketSession` member | Effect |
|---|---|
| `id()`, `uri()`, `subprotocol()` | Identity; the subprotocol the server chose, or an empty string |
| `isOpen()` | Whether the session is open |
| `sendText(String)`, `sendBinary(byte[])`, `ping(byte[])` | Serialized sends, each waiting at most `sendTimeout` |
| `close()`, `close(statusCode, reason)` | Normal close handshake (`close()` uses `NORMAL_CLOSURE`, 1000) |
| `abort()` | Drops the connection without a close handshake |
| `closeFuture()` | Completes with `CloseStatus(code, reason)` when the session ends for any reason; `ABNORMAL_CLOSURE` (1006) when the connection ended without a handshake |

`WebSocketHandler` methods are all optional: `onOpen(session)`, `onText(session, String)`,
`onBinary(session, byte[])` (complete messages, fragments joined), `onClose(session, statusCode,
reason)` and `onError(session, Throwable)` (transport error, idle timeout, oversized message or a
handler exception; `onClose` follows).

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
- Discovered endpoints are filtered by `allowedHosts` when it is set; static endpoints always
  count.

| Setting | Default |
|---|---|
| `strategy` | `ROUND_ROBIN` |
| `ejection(consecutiveFailures, cooldown)` | 3 failures, 30 s |
| `maxFailovers` | 1 (0 disables failover) |
| `discovery`, `allowedHosts` | none |

`Endpoint(uri, weight, priority)`: `Endpoint.of(uri)` has weight 1 and priority 0, `of(uri, weight)`
priority 0. The URI must be absolute http(s) with a host and no user info, query or fragment;
weight is at least 1, priority at least 0. `authority()` returns `host:port` with the default port
filled in. At least one endpoint or a discovery source is required. `service()`, `endpoints()`
(static plus allowed discovered ones) and `isEjected(endpoint)` show the current state.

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
- Defaults: `sampleRate` 0.01 (1 % of eligible requests), `maxConcurrent` 10 copies in flight, no
  filter, no result callback.
- Extra samples beyond `maxConcurrent` are dropped and counted (`droppedCount()`);
  `mirroredCount()` counts the copies sent.
- `onResult` receives `ShadowTraffic.Result(method, uriTemplate, primaryStatus, shadowStatus,
  shadowElapsed, shadowFailure)`; `shadowStatus` is `null` when the copy failed, and `matches()` is
  true when both statuses are equal.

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
- Unmatched requests fail with `MockMismatchException`, a `ReqHelmeException` with remote outcome
  `NOT_SENT`. They never reach the network.
- When several stubs match, the one registered last wins.
- Faults: `CONNECTION_REFUSED` (not sent), `CONNECTION_RESET` (may have been sent: unknown),
  `NO_RESPONSE` (never answers; only the deadline or cancellation ends the wait).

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
api.operations();     // registered operations, e.g. "GET /customers/{id}"
api.violations();     // e.g. "POST /payments: missing required header Idempotency-Key"
```

- OpenAPI 3 and Swagger 2, in YAML or JSON. `register(MockHttp, InputStream)` reads a document
  from a stream.
- One stub per operation, under the path of the first `servers` URL (OpenAPI 3) or `basePath`
  (Swagger 2).
- Requests are checked for required query parameters, headers and body. A violation is answered
  with `400` (a JSON body with `error` and `details`) and recorded in `violations()`.
- The response is the operation's lowest 2xx response, otherwise its `2XX` range response (as 200),
  otherwise its `default` response (as 200), otherwise an empty 200. Its body is the response's example, the first named example, or a
  deterministic value generated from the schema.
- Only local `$ref`s are followed, so there is no file or network access from a document.
- A mock that answers proves nothing about the real service's authentication or permissions.

### Test API reference

| Type | API |
|---|---|
| `MockHttp` | `create()`, `on(method, pathTemplate)` (`{var}` and `*` match one segment), `requests()`, `unmatchedRequests()`, `verify(method, pathTemplate)`, `inOrder()`, `reset()` (removes stubs and recorded requests), `startServer()` |
| `MockHttp.StubBuilder` | `host(String)`, `query(name, value)`, `header(name, value)`, `body(Predicate<String>)`, then `respond(first, then...)` (in order, the last repeats) or `respond(Function<RecordedRequest, MockResponse>)` |
| `MockResponse` | `status(int)`, `text(status, body)`, `json(status, json)`, `bytes(status, MediaType, byte[])`, `oauth2Token(token, expiresIn)` (with `token_type` Bearer), `fault(MockFault)`; `header(name, value)`, `body(MediaType, byte[])`, `delay(Duration)` (before headers), `trickle(Duration)` (one byte per interval). Immutable |
| `MockServer` | `baseUrl()` (`http://127.0.0.1:<port>`), `port()`, `mock()`, `close()` |
| `Verification` | `withHeader`, `withoutHeader`, `withQueryParam`, `withBodyContaining`, `withBody(Predicate<String>)`, then `times(n)`, `never()`, `atLeast(n)`, `requests()` |
| `RecordedRequest` | Record `(method, uri, headers, body, attempt, receivedAt, sequence)`; `bodyAsString()`, `header(name)` (first value). Streaming bodies are not captured (empty). `attempt` is 0 for requests over `MockServer` |
| `RecordingObserver` | `summaries()`, `summaries(Predicate)`, `forUriTemplate(template)`, `last()`, `clear()`. Async requests may complete after their future; prefer sync calls in tests that inspect summaries |
| `@ReqHelmeMockTest` | Can also be used as a meta-annotation on your own test annotations. `failOnUnmatched` (default `true`) |
| `MockHttpExtension` | The JUnit extension behind it; register directly with `@ExtendWith(MockHttpExtension.class)`. Creates `MockHttp` and `MockServer` parameters per test method and fails on unmatched requests |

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

### Beans and back-off

| Bean (name) | Type | Backs off when |
|---|---|---|
| `reqHelmeExceptionHandlers` | `ExceptionHandlers` | a bean with that name exists |
| `reqHelmeBuilderFactory` | `ReqHelmeBuilderFactory` | any bean of that type exists |
| `reqHelmeClientBuilder` | `ReqHelmeClient.Builder` (`factory.general()`) | any bean of that type exists |
| `reqHelmeClients` | `ReqHelmeClients` | any bean of that type exists |
| `reqHelmeClient` | `ReqHelmeClient` | any `ReqHelmeClient` bean exists |
| `reqHelmeNamedClientRegistrar` | `NamedClientRegistrar` | – |

- `ReqHelmeBuilderFactory.general()` returns the general builder (defaults and global
  customizers); `named(name)` returns the builder of a named client, with `name` set. The name does
  not have to be configured under `reqhelme.clients`.
- `NamedClientRegistrar` registers one `ReqHelmeClient` bean per `reqhelme.clients.<name>`, named
  after the client and not a default candidate, so injecting `ReqHelmeClient` by type never becomes
  ambiguous because of them. A bean that already has that name is kept, and the client is then
  available through `ReqHelmeClients` only (logged at INFO).
- Beans of type `ReqHelmeAutoConfiguration.InfrastructureDefaults` (a `Builder -> Builder`
  function) are lowest-precedence builder steps for every Spring-managed builder. The starter uses
  them for the `JsonMapper`, metrics, the Spring response cache and the dashboard recorder.
- `reqhelme.cache.spring-cache` and `auth.oauth2.shared-cache` need a unique `CacheManager` bean
  and an existing cache of that name; otherwise startup fails with a message naming the property.

### Customizers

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

- Customizers run in `@Order` order. A customizer applies to every builder unless it overrides
  `appliesTo(ClientTarget)`. `ClientTarget(name, baseUrl)` describes the client; `host()` is the
  base URL's lower-case host. `ClientTarget.GENERAL` (both `null`) is the general builder.
- `forClient(name, customizer)` matches the client name exactly. `forHost(host, customizer)`
  matches the host of the client's base URL exactly, case-insensitively, never as a substring.
- Client- and host-scoped customizers apply only to named clients and builders from
  `ReqHelmeClients.builder(name)`. For requests to dynamic URLs use host-scoped exception handlers
  or interceptors, which see the actual destination.
- A customizer must not return `null`.

Precedence, lowest to highest: built-in defaults, `@ReqHelmeAdvice` handlers and infrastructure
(JsonMapper, metrics, response cache), `reqhelme.defaults`, global customizers,
`reqhelme.clients.<name>`, client- and host-scoped customizers, then whatever you set on the
builder in code.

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

Bean references from YAML (`json-mapper`, `executor`, `transport`, `runtime-policies`,
`auth.provider`, `header-providers`, `interceptors`, `observers`, `exception-handlers`,
`ssl.bundle`) must exist.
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

A `transport` bean cannot be combined with the transport properties (`connect-timeout`,
`read-inactivity-timeout`, `http2`, `max-response-body-size`, `ssl.*`, `proxy.*`) unless the bean
ignores them, as `MockHttp` does; see
[Transport options and custom transports](#transport-options-and-custom-transports).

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

### Unavailable as properties

These settings exist only in code. Set them with a `ReqHelmeClientCustomizer`, or reference a bean
(`auth.provider`, `transport`, `interceptors`, ...):

| Area | Code-only settings |
|---|---|
| OAuth2 | `clientAuthentication` (properties always use `BASIC_HEADER`), a custom token client, `TokenCacheOptions` other than the rejection settings (`header`, `refreshBefore`, `clockSkew`, `fetchTimeout`, `failureBackoff`) |
| TLS | `cipherSuites`, `pins`, trust and key stores outside a Spring SSL bundle |
| Proxy | `credentials`, `selector` |
| Retry | `multiplier`, `jitter`, `retryStatuses`, `honorRetryAfter`/`maxRetryAfter`, `attemptTimeout`, `budget` |
| Circuit breaker | `slowCalls` |
| Adaptive concurrency | `tolerance`, `backoffRatio` |
| Hedging | `withBudget` |
| Logging | `redactor`, `sink` |
| Redirects | `sensitiveHeaders` |
| Client | `resourceGroup`, `resourceGroupResolver`, `contextPropagator`, `globalLimiter`, `defaultCookie`, `defaultApiVersion`/`apiVersionInserter`, `defaultUriVariables`, `uriBuilderFactory`, `bufferContent`, `discoverConverters`, `lifecycleListener`, `responseCache` (other than `reqhelme.cache.spring-cache`) |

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
| Retry + auth renewal | A rejected token (any status for which `AuthProvider.isRejection` is true: 401 by default, `TokenCacheOptions.rejectionStatuses`) is handled by the `RejectedTokenPolicy`. The refresh-and-replay is separate from retries and happens at most once. A request whose body cannot be resent is not replayed |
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
  API-->>App: 401 (a rejection status)
  App->>TC: REFRESH_AND_RETRY drops v1, fetches (single flight)
  TC-->>App: v2
  App->>API: GET /orders (Bearer v2), replayed once
  API-->>App: 200
```

---

## 18. Extension development

| SPI | Register with | Contract |
|---|---|---|
| `HttpTransport` | `builder.transport(t)` | Execute one request within `ExecutionContext.deadline()`; register a cancellation callback that aborts the exchange; return a `ClientResponse` whose `close()` releases everything once; report `capabilities()`; keep `ignoresTransportOptions()` `false` unless it is a test double |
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

### Core types for extension authors

`reqhelme-core` types that transports, interceptors and token sources work with:

| Type | API |
|---|---|
| `ExecutionContext` | Per request: `requestId()`, `deadline()`, `cancellation()`, `clock()`, `phase()`, `enterPhase(next)`, `attempts()`, `responseDeadline()` (the attempt deadline, never later than the total), `responseStatus()` (-1 before headers) / `responseStatus(int)`, `checkActive()` (throws if expired or cancelled), `remoteOutcomeNow()`, `failureFor(cause)`, `elapsed()`, `phaseDurations()` |
| `Deadline` | Monotonic: `after(Duration[, MonotonicClock])`, `none()`, `remaining()` / `remainingNanos()` (never negative, rounded down), `isExpired()`, `isBounded()`, `budget()`, `capNanos(limit)` (`min(limit, remaining)`), `earliest(other)`, `child(budget)` (never later than this one) |
| `Cancellation` | `cancel(CancellationReason)` (first call wins), `isCancelled()`, `reason()`, `onCancel(Runnable)` (runs at once if already cancelled) returning a `Registration` |
| `Registration` | `unregister()` / `close()`; idempotent and cheap. `Registration.NOOP` |
| `DeadlineScheduler` | `shared()` (one daemon thread), `create(threads)` (yours to `shutdown()`), `schedule(task, delayNanos)` returning a `Registration`, `pendingTasks()` |
| `MonotonicClock` | `nanoTime()`; `MonotonicClock.system()` uses `System.nanoTime()`. Inject your own in tests |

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
- Published benchmark results.
- Compiled, automatically tested documentation examples.

---

## Appendix: documentation coverage

| Capability | Section | Verified by |
|---|---|---|
| Fluent API, RestClient parity | 2 | `ReqHelmeClientTest` |
| URI builders | 2 | `UriBuilderFactoryTest` |
| Jackson converter | 2 | `JacksonJsonConverterTest` |
| Deadlines, cancellation | 3 | `DeadlineAndCancellationTest`, `StreamingTest`, `DeadlineTest`, `CancellationTest`, `ExecutionContextTest` |
| Thread safety | 1 | `ThreadSafetyTest` |
| Exception handling | 4 | `ExceptionHandlersTest`, `ExceptionMappingTest` |
| Admission, groups, priority, per-origin, adaptive | 5 | `WorkloadAndContextTest`, `RoutingAndAdmissionTest`, `AdaptiveLimitControllerTest`, `ConcurrencyLimiterTest` |
| TLS, proxy, certificate rotation | 5 | `TransportSecurityTest`, `SigningAndCertificatesTest` |
| Retry, breaker, rate limit, fallback | 6 | `ResilienceTest`, `CircuitBreakerAndRateLimiterTest` |
| Hedging | 6 | `RoutingAndAdmissionTest` |
| Resilience4j | 6 | `Resilience4jInterceptorTest` |
| Runtime policy updates | 6 | `RuntimePoliciesTest` |
| Authentication, shared tokens, signing | 7 | `AuthTest`, `SimpleJsonTest`, `SigningAndCertificatesTest` |
| Caching, revalidation, dedup, Spring Cache | 8 | `CachingTest`, `RevalidationTest`, `SpringCacheResponseCacheTest` |
| Logging, observers, metrics | 9 | `ObservabilityTest`, `MicrometerObserverTest`, `ObservationInterceptorTest` |
| Dashboard | 9 | `DashboardTest`, `DashboardVariantsTest` |
| Orchestration | 10 | `OrchestrationTest` |
| Remote operations, reconciliation | 11 | `RemoteOperationTest` |
| Webhooks and callbacks | 11 | `WebhookVerifierTest`, `OperationCallbacksTest` |
| Streaming | 12 | `StreamingTest` |
| WebSocket | 12 | `WebSocketConnectorTest` |
| Load balancing, shadow | 13 | `RoutingAndAdmissionTest` |
| Mocks, OpenAPI, JUnit | 14 | `MockHttpTest`, `MockServerTest`, `OpenApiMockTest` |
| Spring Boot, properties | 15, 16 | `ReqHelmeAutoConfigurationTest` |
| OkHttp transport | 5 ([OkHttp transport](#okhttp-transport)) | `OkHttpTransportTest` |
