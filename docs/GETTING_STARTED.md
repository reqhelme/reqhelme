# Getting started with ReqHelme

ReqHelme is an HTTP client library for Java 21+ and Spring Boot 4. It feels like Spring's
`RestClient` and adds what production integrations need: a hard deadline on every request,
safe retries, authentication with token renewal, cached fallbacks, request orchestration,
streaming and readable diagnostics.

This guide gets you from zero to working requests in a few minutes. For every option, default and
extension point see the [complete reference](COMPLETE_REFERENCE.md).

> **Version:** `1.1.1`, for Java 21+ and Spring Boot 4.2. AI integration is not part of this version.

## Contents

1. [Why ReqHelme](#1-why-reqhelme)
2. [Installation](#2-installation)
3. [Quick start](#3-quick-start)
4. [Essential features](#4-essential-features)
5. [Practical scenarios](#5-practical-scenarios)
6. [Migrating from RestClient](#6-migrating-from-restclient)
7. [Common mistakes](#7-common-mistakes)
8. [Next steps](#8-next-steps)

---

## 1. Why ReqHelme

Plain HTTP clients leave the hard parts to you. A request can hang long after its "timeout"
because the timeout only covered connecting. Retries can pay an invoice twice. An expired token
can fail the request. A slow dependency can take your service down with it.

ReqHelme handles these by default or with one line:

| Problem | ReqHelme |
|---|---|
| A request waits forever on a slow body | One hard **total deadline** per request (default 30 s): queueing, auth, sending, waiting, reading and converting all count |
| Retries duplicate payments | Retries are off by default. When on, only **replay-safe** requests are retried after they may have reached the server |
| Tokens expire | Tokens are cached, renewed before expiry, fetched once for concurrent callers, and a 401 is replayed once |
| Downstream is slow | Fallback to the last good GET response, circuit breaker, rate limiter, hedging |
| Hard to see what happened | One readable log line per request, timings per phase, a built-in dashboard |

It runs on **Java 21 or newer**, with **Spring Boot 4.2** for the Spring integration. The core works in any
Java application without Spring.

## 2. Installation

### Spring Boot

Add the starter. It brings the client, JSON support (Jackson 3), metrics and auto-configuration.

**Maven**

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.reqhelme</groupId>
            <artifactId>reqhelme-bom</artifactId>
            <version>1.1.1</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.reqhelme</groupId>
        <artifactId>reqhelme-spring-boot-starter</artifactId>
    </dependency>
</dependencies>
```

**Gradle (Kotlin DSL)**

```kotlin
dependencies {
    implementation(platform("io.github.reqhelme:reqhelme-bom:1.1.1"))
    implementation("io.github.reqhelme:reqhelme-spring-boot-starter")
}
```

### Plain Java

```xml
<dependency>
    <groupId>io.github.reqhelme</groupId>
    <artifactId>reqhelme-client</artifactId>
</dependency>
<dependency>
    <groupId>io.github.reqhelme</groupId>
    <artifactId>reqhelme-jackson</artifactId>  <!-- JSON; found automatically -->
</dependency>
```

Optional modules (`reqhelme-dashboard`, `reqhelme-test`, `reqhelme-openapi`,
`reqhelme-resilience4j`, `reqhelme-transport-okhttp`) are added only when you use them.

## 3. Quick start

### Create a client

```java
ReqHelmeClient client = ReqHelmeClient.create("https://api.example.com");

Customer customer = client.get()
        .uri("/customers/{id}", 42)
        .retrieve()
        .body(Customer.class);
```

A client is immutable and thread-safe: create it once and reuse it. Close it when your
application stops (`client.close()`). In Spring the container does this for you.

### Inject it in Spring Boot

With the starter, a `ReqHelmeClient` bean is ready to inject:

```java
@Service
public class CustomerService {

    private final ReqHelmeClient client;

    public CustomerService(ReqHelmeClient client) {
        this.client = client;
    }

    public Customer find(long id) {
        return client.get().uri("https://api.example.com/customers/{id}", id).retrieve().body(Customer.class);
    }
}
```

### POST a body, read a typed response

```java
Order created = client.post()
        .uri("/orders")
        .body(new NewOrder("SKU-1", 2))      // serialized as JSON
        .retrieve()
        .body(Order.class);

ResponseEntity<Order> entity = client.post().uri("/orders").body(newOrder).retrieve().toEntity(Order.class);
int status = entity.status().value();
String location = entity.headers().getFirst(HttpHeaders.LOCATION);
```

### Generic types, headers, query parameters

```java
List<Customer> gold = client.get()
        .uri(b -> b.path("/customers").queryParam("tier", "gold").build())
        .header("X-Tenant", "acme")
        .retrieve()
        .body(new TypeRef<List<Customer>>() { });
```

### Named clients from configuration

Keep URLs where they already are in your configuration and point ReqHelme at them:

```yaml
customer-service:
  url: https://customers.internal

reqhelme:
  defaults:
    timeout: 5s            # every client
  clients:
    customers:
      base-url: ${customer-service.url}
      timeout: 2s          # only this one
```

```java
public CustomerService(@Qualifier("customers") ReqHelmeClient customers) { ... }
```

You can also build clients in Java from the injected builder, which already carries your
`reqhelme.defaults` and the application's Jackson `JsonMapper`:

```java
@Bean
ReqHelmeClient billing(ReqHelmeClient.Builder builder) {
    return builder.baseUrl("https://billing.internal").timeout(Duration.ofSeconds(3)).build();
}
```

## 4. Essential features

Each section says what the feature solves, how to turn it on and what it does by default. Details
are in the [complete reference](COMPLETE_REFERENCE.md).

### Total request deadline

Every request ends within its deadline, whatever is slow: the connection, the server or a body
that trickles in byte by byte. Default: **30 seconds**, counted from the moment you call
`body(...)`, `toEntity(...)` and so on.

```java
client.get().uri("/reports/today").timeout(Duration.ofSeconds(2)).retrieve().body(Report.class);
```

On expiry a `ReqHelmeTimeoutException` is thrown. Its `getRemoteOutcome()` tells you whether the
request could have reached the server (`NOT_SENT` or `UNKNOWN`). [Reference](COMPLETE_REFERENCE.md#deadlines-and-timeouts)

### Asynchronous requests and virtual threads

```java
CompletableFuture<Customer> future = client.get().uri("/customers/1").retrieve().bodyAsync(Customer.class);
future.cancel(true);   // aborts the HTTP exchange, not just the future
```

Async requests run on virtual threads by default. Pass your own executor with
`builder.executor(...)` or per request with `.executor(...)`. [Reference](COMPLETE_REFERENCE.md#execution-sync-async-and-cancellation)

### Retry

Off by default. Turn it on with safe defaults: 3 attempts, backoff 200 ms → 2 s with jitter, for 429,
502, 503, 504 and connection failures, limited by a retry budget.

```java
ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(url).retry().build();
```

```yaml
reqhelme.clients.payments.retry:
  enabled: true
  max-attempts: 3
```

A POST is only retried after it may have reached the server if you mark it replay-safe, for
example with `.idempotencyKey("order-42")`. [Reference](COMPLETE_REFERENCE.md#retry)

### Circuit breaker and rate limiting

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .baseUrl(url)
        .circuitBreaker()                                         // 50 % failures over 100 calls opens it
        .rateLimit(RateLimitPolicy.of(50, Duration.ofSeconds(1)))  // at most 50 requests per second
        .build();
```

When the breaker is open, calls fail immediately with `CircuitBreakerOpenException` without
touching the network. [Reference](COMPLETE_REFERENCE.md#circuit-breaker)

### Fallback

```java
List<Offer> offers = client.get().uri("/offers").retrieve()
        .bodyOrElse(new TypeRef<List<Offer>>() { }, failure -> List.of());
```

The fallback gets the original failure. It is not called when the caller cancelled the request.
[Reference](COMPLETE_REFERENCE.md#fallbacks)

### Exception handling

Turn HTTP failures into your own exceptions, once, for the whole application:

```java
@Component
@ReqHelmeAdvice                       // global; or hosts = "api.example.com", or clients = "customers"
public class DownstreamErrors {

    @ReqHelmeExceptionHandler
    public RuntimeException notFound(HttpClientErrorException e, RequestContext context) {
        return e.getStatus().value() == 404 ? new CustomerNotFoundException(context.uriTemplate()) : e;
    }
}
```

Handlers can also be registered per client (`builder.exceptionHandler(...)`), per endpoint and
per request. The most specific one wins: request, endpoint, client, host, then global.
[Reference](COMPLETE_REFERENCE.md#exception-handling)

### Authentication and automatic token renewal

```yaml
reqhelme.clients.partner:
  base-url: https://partner.example.com
  auth:
    oauth2:
      token-uri: https://login.example.com/oauth/token
      client-id: ${PARTNER_CLIENT_ID}
      client-secret: ${PARTNER_CLIENT_SECRET}
```

Tokens are fetched on first use and renewed 30 s before they expire. Concurrent requests share one
token request. A 401 gets a new token and one replay of the request (configurable with
`on-rejected-token`: `refresh-and-retry`, `refresh` or `fail`). Credentials are only sent to
the client's own host. In Java:

```java
AuthProvider oauth = Auth.tokens(OAuth2ClientCredentials.builder(URI.create(tokenUri))
        .clientId(id).clientSecret(() -> secrets.get("partner")).scope("orders.read").build());
ReqHelmeClient partner = ReqHelmeClient.builder().baseUrl(url).auth(oauth).build();
```

Custom login endpoints are supported with `JsonTokenEndpoint`. [Reference](COMPLETE_REFERENCE.md#authentication)

### When the API rejects a token

A token can stop working before it expires (revoked, keys rotated). By default a `401` gets a new
token and one replay of the request. You can choose otherwise:

```yaml
reqhelme.clients.partner.auth.oauth2:
  on-rejected-token: refresh          # refresh-and-retry (default), refresh, fail
  rejected-token-statuses: [401, 403] # for APIs that answer an expired token with 403
```

`refresh` fails this request and uses a new token for the next one; `fail` keeps the token.
In Java: `TokenCacheOptions.defaults().onRejectedToken(RejectedTokenPolicy.REFRESH)`.
[Reference](COMPLETE_REFERENCE.md#when-the-api-rejects-the-token)

### Share one token between instances

With many instances, or a token endpoint with strict rate limits, let them share the token through
a cache you already run (Redis, Hazelcast, a database):

```yaml
reqhelme.clients.partner.auth.oauth2:
  shared-cache: tokens   # a cache of your application's CacheManager
```

Only the access token and its expiry are stored, never client secrets. If the cache is down, each
instance fetches its own token. In Java: `Auth.sharedTokens(source, store, key)`.
[Reference](COMPLETE_REFERENCE.md#sharing-tokens-between-instances)

### Cached GET responses and fallback

```java
// Network first; if it times out, answer with the last good response (up to 10 minutes old).
Rates rates = client.get().uri("/rates").cacheFallback(Duration.ofMinutes(10)).retrieve().body(Rates.class);

// Cache first: reuse a response for 30 s without calling the server.
Rates cached = client.get().uri("/rates").cache(Duration.ofSeconds(30)).retrieve().body(Rates.class);
```

Only GET is cached, and only when you ask. Serving a stored copy never makes it younger. Responses
marked `no-store` are never stored, and cache keys separate users and tenants.
[Reference](COMPLETE_REFERENCE.md#caching-cached-fallback-and-revalidation)

### Request deduplication

```java
client.get().uri("/config").deduplicate().retrieve().body(Config.class);
```

Identical GETs running at the same time share one network call. Each caller keeps its own deadline.

### Headers from your request context

Forward a correlation id, tenant or user id from MDC, a `ThreadLocal` or your own context object,
only to the hosts that should get it:

```java
HeaderProvider correlation = (destination, headers) -> headers.accept("X-Correlation-Id", MDC.get("correlationId"));

ReqHelmeClient internal = ReqHelmeClient.builder()
        .headerProvider(correlation, "*.internal.example.com")
        .build();
```

With Spring, declare the provider as a bean and list it per client:
`reqhelme.clients.orders.header-providers: [correlation]`. Providers never set `Authorization` or
cookies. [Reference](COMPLETE_REFERENCE.md#header-providers)

### Logging

```yaml
reqhelme.defaults.logging:
  enabled: true
  format: compact      # table (default), tree, compact, json, pretty-json
```

```text
reqhelme 6kq2b1-1f GET https://api.example.com/customers/42 200 SUCCESS 48.3ms
```

Secrets in headers are always masked and bodies are never logged.
[Reference](COMPLETE_REFERENCE.md#logging)

### MDC and context propagation

Carry your logging MDC (or any thread-local) into async requests and retries:

```java
builder.contextPropagator(ContextPropagator.ofMap(MDC::getCopyOfContextMap, MDC::setContextMap, MDC::clear));
```

### Your own Jackson `JsonMapper`

In Spring Boot, ReqHelme uses the application's `JsonMapper` bean automatically. In plain Java:

```java
ReqHelmeClient client = ReqHelmeClient.builder().apply(ReqHelmeJackson.jsonMapper(myMapper)).build();
```

### Separate connection pools (resource groups)

Keep slow report downloads from starving fast checkout calls:

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .baseUrl(url)
        .resourceGroup(ResourceGroup.named("reports").maxConcurrentRequests(4))
        .build();

client.get().uri("/reports/annual").resourceGroup("reports").retrieve().body(byte[].class);
```

### Client types for many services

Define a client type once and let services extend it:

```yaml
reqhelme:
  clients:
    internal:
      timeout: 2s
      header-providers: [correlation]
      retry:
        enabled: true
    orders:
      extends: internal
      base-url: https://orders.internal.example.com
```

A shared company library can also ship `ReqHelmeClientCustomizer` beans for all its services;
each application can still override any setting. [Reference](COMPLETE_REFERENCE.md#reusable-client-types)

### Change settings while running

Lower a timeout, switch retries off or add a rate limit without restarting, for example from a
feature flag or an admin endpoint:

```java
RuntimePolicies policies = RuntimePolicies.create();
ReqHelmeClient client = ReqHelmeClient.builder().baseUrl(url).runtimePolicies(policies).build();

policies.update(p -> p.timeout(Duration.ofSeconds(2)).rateLimit(RateLimitPolicy.of(20, Duration.ofSeconds(1))));
policies.reset();   // back to the configured values
```

Each update is checked and applied as a whole. [Reference](COMPLETE_REFERENCE.md#changing-policies-at-runtime)

### Reusable request templates

```java
RequestTemplate tenantA = client.template().header("X-Tenant", "a").timeout(Duration.ofSeconds(2));
tenantA.get().uri("/orders").retrieve().body(OrderList.class);   // a fresh request each time
```

### Concurrency limits

Each client allows 100 requests in flight and queues 1000 more (`maxConcurrentRequests`,
`maxQueuedRequests`). Beyond that, requests are rejected immediately instead of piling up.
Optional extras: per-origin limits, request priority and adaptive limits.
[Reference](COMPLETE_REFERENCE.md#admission-concurrency-priority-adaptive-limits)

### Orchestration: several calls, one deadline

```java
Step<Customer> customer = Step.required("customer", () -> customers.get().uri("/customers/1").retrieve().body(Customer.class));
Step<List<Order>> orders = Step.optional("orders", () -> orderClient.get().uri("/orders?customer=1").retrieve().body(ORDER_LIST));

ParallelResult result = Parallel.builder().timeout(Duration.ofSeconds(2)).run(customer, orders);
Customer c = result.get(customer);
List<Order> o = result.find(orders).orElse(List.of());     // optional: may have failed
```

There are also `Sequence` for dependent steps, `RequestScope` for one deadline across any code,
and `OrderedExecutor` for per-key ordering. [Reference](COMPLETE_REFERENCE.md#orchestration)

### Mock responses in tests

```java
MockHttp mock = MockHttp.create();
mock.on(HttpMethod.GET, "/customers/{id}").respond(MockResponse.json(200, "{\"id\":1,\"name\":\"Aysel\"}"));

ReqHelmeClient client = ReqHelmeClient.builder().transport(mock).baseUrl("http://customers").build();
```

Unmatched requests fail. They never reach a real network. With JUnit, `@ReqHelmeMockTest` gives
each test its own `MockHttp` or a real-socket `MockServer` (`reqhelme-test` module).

### Mocks from an OpenAPI / Swagger document

```java
MockHttp mock = MockHttp.create();
OpenApiMock contract = OpenApiMock.register(mock, Path.of("payments-api.yaml"));
// requests get the documented examples (or values generated from schemas)
assertThat(contract.violations()).isEmpty();   // requests that broke the contract
```

### Observability dashboard

```xml
<dependency>
    <groupId>io.github.reqhelme</groupId>
    <artifactId>reqhelme-dashboard</artifactId>
</dependency>
```

```yaml
reqhelme.dashboard.enabled: true
```

Then open `http://localhost:8080/reqhelme` to see per-endpoint latency percentiles, outcomes and
the latest requests with their timelines.

**Endpoints:** request counts, latency percentiles, retries, cache hits and outcomes per client and
endpoint.

![Dashboard endpoints table](assets/dashboard-endpoints.png)

**Recent requests:** the latest calls with status, outcome, duration, attempts and source. Filter by
outcome with the drop-down.

![Dashboard recent requests](assets/dashboard-requests.png)

**Detail:** click a request to see it in full, including the time spent in each phase.

![Dashboard request detail](assets/dashboard-detail.png)

> **Important:** the dashboard has no login. Restrict the path at the network level (firewall,
> ingress or proxy). A warning is logged at startup.

### Streaming (SSE and NDJSON)

```java
try (EventStream<ServerSentEvent> events = ServerSentEvents.open(
        client.get().uri("/prices/stream").timeout(Duration.ofHours(1)))) {
    for (ServerSentEvent event : events) {
        handle(event.data());
    }
}
```

Defaults: 30 s to the first event, 60 s idle limit, 1 MiB per event. The request timeout bounds
the whole stream. [Reference](COMPLETE_REFERENCE.md#streaming)

### Remote asynchronous operations (202 Accepted)

```java
RemoteOperation<Job> op = RemoteOperation.submit(client,
        client.post().uri("/reports").body(request).idempotencyKey(requestId),
        RemoteOperationPolicy.builder(Job.class).operationTimeout(Duration.ofMinutes(2)).build());

Report report = op.awaitResult(Report.class);   // polls the Location, then fetches the result
```

[Reference](COMPLETE_REFERENCE.md#remote-asynchronous-operations)

### Webhooks and callbacks

Check a provider's webhook before trusting it, and let it finish a waiting remote operation:

```java
WebhookVerifier verifier = WebhookVerifier.builder()
        .signatureHeader("X-Signature").signaturePrefix("sha256=")
        .secret(() -> webhookSecret)
        .timestampHeader("X-Timestamp").signedPayload(WebhookVerifier.SignedPayload.TIMESTAMP_DOT_BODY)
        .build();

VerifiedWebhook webhook = verifier.verify(headers, body);   // throws WebhookVerificationException
callbacks.signal(jobIdFrom(webhook));                       // OperationCallbacks: polls the operation now
```

The callback is only a hint: the operation finishes from its own status resource.
[Reference](COMPLETE_REFERENCE.md#webhooks-and-callbacks)

### WebSocket

```java
WebSocketConnector connector = WebSocketConnector.builder()
        .auth(Auth.tokens(oauth2))
        .idleTimeout(Duration.ofSeconds(60))
        .build();

WebSocketSession session = connector.connect(URI.create("wss://stream.example.com/prices"), new WebSocketHandler() {
    @Override
    public void onText(WebSocketSession s, String message) { prices.update(message); }
});
session.sendText("{\"subscribe\":\"USD/AZN\"}");
```

Connect and idle timeouts, a message size limit and backpressure apply as for HTTP.
[Reference](COMPLETE_REFERENCE.md#websocket)

### AI integration

Not part of this version; planned for a later release.

## 5. Practical scenarios

### A customer service with a strict deadline and a friendly error

```yaml
reqhelme.clients.customers:
  base-url: https://customers.internal
  timeout: 2s
  retry: { enabled: true }
```

```java
@Service
class CustomerLookup {
    private final ReqHelmeClient customers;

    CustomerLookup(@Qualifier("customers") ReqHelmeClient customers) { this.customers = customers; }

    Optional<Customer> find(long id) {
        return Optional.ofNullable(customers.get().uri("/customers/{id}", id).retrieve()
                .acceptStatus(404)                      // 404 is an answer, not an error
                .body(Customer.class));
    }
}
```

### A payment API: never pay twice

```java
String key = "payment-" + order.id();     // stable: the same order always uses the same key

Reconciliation.Result<Payment> result = Reconciliation
        .attempt(() -> payments.post().uri("/payments").idempotencyKey(key).body(charge).retrieve().body(Payment.class))
        .lookup(() -> payments.get().uri("/payments/by-key/{key}", key)
                .exchange((request, response) -> response.status().value() == 404
                        ? LookupResult.<Payment>absent()
                        : LookupResult.found(response.bodyTo(Payment.class))))
        .execute();
```

If the POST times out after it was sent (`UNKNOWN` outcome), ReqHelme asks the server whether the
payment exists instead of sending it again.

### An API with expiring tokens

Use the `auth.oauth2` properties above, or `Auth.tokens(...)` with your own `TokenSource`. You do
not handle expiry yourself.

### The rates service is slow: answer with the last good rates

```java
Rates rates = client.get().uri("/rates")
        .timeout(Duration.ofSeconds(1))
        .cacheFallback(Duration.ofMinutes(15))
        .retrieve().body(Rates.class);
```

The logs and dashboard show `RECOVERED` together with the original timeout.

### Three calls in parallel for one page

See [orchestration](#orchestration-several-calls-one-deadline). The page waits for the slowest
required call only, never longer than its deadline.

### Why is this call slow?

Enable logging with the `table` format and look at the phases:

```text
reqhelme 6kq2b1-1f client=customers
  GET https://customers.internal/customers/42  -> 200  SUCCESS  remote=SUCCESS  total 812.4 ms
  phase                duration
  ADMISSION              0.1 ms
  PREPARE                0.2 ms
  SERIALIZE              0.0 ms
  AWAIT_RESPONSE       806.9 ms   <- slowest
  READ_BODY              5.0 ms
```

A long `ADMISSION` means your own concurrency limit was full. A long `AWAIT_RESPONSE` means the
server was slow to answer.

### Develop against an API that is not available yet

Register its OpenAPI document with `OpenApiMock` (see above) and use the mock as the transport.

## 6. Migrating from RestClient

The fluent API mirrors `RestClient`, so most code changes only its imports and types.

| RestClient | ReqHelme |
|---|---|
| `RestClient.create(url)` | `ReqHelmeClient.create(url)` |
| `RestClient.builder().baseUrl(url).defaultHeader(..).build()` | `ReqHelmeClient.builder().baseUrl(url).defaultHeader(..).build()` |
| `.retrieve().body(Order.class)` | same |
| `.retrieve().toEntity(Order.class)` | same; `ResponseEntity` is ReqHelme's own record (`status()`, `headers()`, `body()`) |
| `new ParameterizedTypeReference<List<X>>() {}` | `new TypeRef<List<X>>() { }` |
| `.onStatus(HttpStatusCode::is4xxClientError, handler)` | `.onStatus(status -> status.is4xxClientError(), handler)` |
| `requestInterceptor(ClientHttpRequestInterceptor)` | `requestInterceptor(ClientInterceptor)`: `(request, chain) -> chain.proceed(request)` |
| `requestFactory(...)` | `transport(HttpTransport)` |
| `messageConverters(...)` | `converters(...)`, or `ReqHelmeJackson.jsonMapper(mapper)` for Jackson |

What is different on purpose:

- Every request has a **total deadline** (30 s by default). `RestClient` has none.
- Errors are ReqHelme exceptions (`HttpClientErrorException`, `ReqHelmeTimeoutException`, ...) in
  `io.github.reqhelme`, not Spring's.
- Redirects are **not followed** unless you enable them (`redirects(RedirectPolicy.standard())`).
- Your existing Jackson `JsonMapper`/`ObjectMapper` is reused: in Spring automatically, otherwise
  with `ReqHelmeJackson.jsonMapper(mapper)`.

Status handler, before and after:

```java
// RestClient
restClient.get().uri("/x").retrieve()
        .onStatus(HttpStatusCode::is4xxClientError, (req, res) -> { throw new BadInput(); })
        .body(X.class);

// ReqHelme
client.get().uri("/x").retrieve()
        .onStatus(HttpStatus::is4xxClientError, (req, res) -> { throw new BadInput(); })
        .body(X.class);
```

## 7. Common mistakes

- **Building a client per request.** Clients own connection pools. Build once, reuse everywhere.
- **Sharing a request spec between threads.** `client.get()...` returns a single-use, request-local
  object. Share the client or a `RequestTemplate` instead: both are immutable and thread-safe.
- **Expecting a POST to be retried.** It isn't once it may have reached the server, unless you
  mark it replay-safe (`.idempotencyKey(...)` or `.idempotent()`). That is deliberate.
- **Using a stream as a body together with retries.** Stream bodies are sent at most once.
- **Caching per-user data in a shared cache.** Responses marked `private` are not stored in shared
  caches, but use `.cachePartition(...)` when data depends on something the request headers
  don't show.
- **Thinking `timeout` means "connect timeout".** It is the total time for the whole request,
  including reading the body. Streaming requests need a long one.
- **Putting secrets in `reqhelme.defaults.headers`.** That is rejected. Configure credentials per
  client with `auth`, so they only go to that client's host.
- **Leaving the dashboard reachable from the internet.** It has no login. Restrict it at the
  network level.

## 8. Next steps

- [Complete reference](COMPLETE_REFERENCE.md): every feature, option, default and extension point.
