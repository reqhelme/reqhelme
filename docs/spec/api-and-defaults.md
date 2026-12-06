# API and defaults

## Defaults (implemented)

| Setting | Default | Scope | Where |
|---|---|---|---|
| Total deadline | 30s | per logical request; overridable per client, template, request | `DefaultClientBuilder.DEFAULT_TIMEOUT` |
| Connect timeout | 5s (capped by deadline) | per transport instance | `JdkHttpTransport.Options.DEFAULTS` |
| Read inactivity | 15s (capped by deadline) | per transport instance | same |
| Max concurrent requests | 100 | per client | `DEFAULT_MAX_CONCURRENT` |
| Max queued requests | 1000 | per client | `DEFAULT_MAX_QUEUED` (proposal, needs load test) |
| Async executor | virtual thread per task | process | `VirtualThreadExecutor` |
| Redirects | not followed | transport | security default |
| HTTP version | HTTP/2 with HTTP/1.1 fallback | transport | |
| Captured error body | 64 KiB max | per exception | `HttpStatusException.MAX_CAPTURED_BODY_BYTES` |
| `bufferContent` limit | 16 MiB | per response | internal, not configurable |
| Converters | byte[], String (UTF-8), form, discovered (Jackson) | per client | `ConverterRegistry.defaults` |
| Exception handlers | none (standard exceptions) | | |
| Global admission | 500 concurrent, 5000 queued, shared by clients that keep the default | process | `GlobalLimits` |
| Resource group | dedicated pool, 100 concurrent, 1000 queued | per group | `ResourceGroup.named` |
| TLS | JVM trust store, certificate and hostname verification on | per pool | `TlsSettings.defaults()` |
| Proxy | JVM proxy selector | per pool | `ProxySettings.jvmDefault()` |
| Max response body | no limit | per pool | `TransportOptions.DEFAULTS` |
| Logging | off; `.logging()` = TABLE, BASIC detail, all requests | per client / request | `LoggingOptions.defaults()` |
| Metrics | off; on in Spring Boot when exactly one `MeterRegistry` exists | per client | `MicrometerObserver` |
| Retry | off; `.retry()` = 3 attempts, 200 ms doubling to 2 s, ±50 % jitter, 429/502/503/504 + transport failures, Retry-After up to 30 s | per client / request | `RetryPolicy.defaults()` |
| Circuit breaker | off; `.circuitBreaker()` = 50 % of last 100 (min 20), open 30 s, 5 trials, per client | per client | `CircuitBreakerPolicy.defaults()` |
| Rate limit | off; no default quota | per client | `RateLimitPolicy` |
| Fallback | none (failures throw) | per call | `bodyOrElse` |
| Response cache | none used unless a GET calls `cache`/`cacheFallback`; storage = in-memory LRU, 1000 entries, 64 MiB / 1 MiB per entry | per client | `InMemoryResponseCache` |
| Cache fallback triggers | timeouts only | per request | `CacheFallbackTrigger` |
| Dashboard | off; `/reqhelme`; no built-in auth, restrict at network level | per application | ADR-0014 |
| Retry budget | 20 % of requests + 10 retries/s per client | per client | `RetryPolicy.defaults()` |
| Auth | none; when set, credentials only to the base URL origin or listed hosts | per client | `builder.auth(...)` |
| Token cache | refresh 30 s before expiry (≤ half lifetime), 5 s skew, 10 s acquisition limit, 1 s failure backoff | per provider | `TokenCacheOptions.defaults()` |
| Redirects | not followed; `standard()` = 5 hops, cross-origin with credential stripping, no https->http, safe methods only | per client | `RedirectPolicy` |

Global (process-wide) concurrency limits, named pools, retry, breaker, cache, auth, logging and
dashboard defaults from master prompt section 8 are not implemented yet.

## Configuration precedence

Implemented today: client builder < template < request. A request value replaces the client value
for timeout, executor, API version and headers with the same name. Lower scopes can only shorten
the deadline that already started; they cannot extend it.

Spring Boot precedence is in ADR-0007. Properties under `reqhelme.defaults.*` and
`reqhelme.clients.<name>.*`: `base-url`, `timeout`, `connect-timeout`, `read-inactivity-timeout`,
`max-concurrent-requests`, `max-queued-requests`, `http2`, `max-response-body-size`, `headers.*`,
`json-mapper` (bean), `executor` (bean), `ssl.{bundle,verify-certificates,verify-hostname,protocols}`,
`proxy.{host,port,direct}`, `redirects.{follow,max-redirects,allow-cross-origin,allow-https-to-http,follow-unsafe-methods}`,
`logging.{enabled,format,detail,slow-threshold}`, `retry.{enabled,max-attempts,initial-backoff,max-backoff}`,
`circuit-breaker.{enabled,failure-rate-threshold,window-size,minimum-calls,open-duration,half-open-calls,scope}`,
`rate-limit.{permits,period}`, and per client only: `auth.{provider,bearer-token,basic.*,oauth2.{token-uri,client-id,client-secret,scopes,audience},hosts}`.

## API sketch

```java
ReqHelmeClient client = ReqHelmeClient.builder()
        .name("customer-service")
        .baseUrl("https://customer.example.com")
        .timeout(Duration.ofSeconds(5))
        .apply(ReqHelmeJackson.jsonMapper(customerMapper))
        .exceptionHandler(ReqHelmeTimeoutException.class, e -> new CustomerServiceDown(e))
        .build();

RequestTemplate tenant = client.template().header("X-Tenant", tenantId);

Customer customer = tenant.get()
        .uri("/customers/{id}", id)
        .retrieve()
        .body(Customer.class);

ResponseEntity<Void> deleted = client.delete()
        .uri("/customers/{id}", id)
        .retrieve()
        .acceptStatus(404)
        .toBodilessEntity();
```

## Thread-safety and ownership of public types

| Type | Thread safety | Mutability | Ownership |
|---|---|---|---|
| `ReqHelmeClient` | safe | immutable | closes only transports it created |
| `ReqHelmeClient.Builder` | safe | immutable | — |
| `RequestTemplate` | safe | immutable | captured values must be thread-safe |
| Request/response specs | single thread | mutable, single-use | — |
| `HttpHeaders` | not thread-safe | mutable; `readOnly()` snapshot is immutable | — |
| `ClientRequest` | safe | immutable (body bytes must not be mutated) | — |
| `ClientResponse` / `ConvertibleResponse` | single thread | — | caller when `exchange(fn, false)` |
| `ExceptionHandlers` | safe | immutable | — |
| `BodyConverter`, `ClientInterceptor`, `ExceptionMapper` (user) | must be thread-safe | — | user |
| `JdkHttpTransport.shared()` | safe | — | process |
