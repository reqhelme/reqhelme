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

Global (process-wide) concurrency limits, named pools, retry, breaker, cache, auth, logging and
dashboard defaults from master prompt section 8 are not implemented yet.

## Configuration precedence

Implemented today: client builder < template < request. A request value replaces the client value
for timeout, executor, API version and headers with the same name. Lower scopes can only shorten
the deadline that already started; they cannot extend it.

Planned (Phase 5): global properties `reqhelme.*` < named client `reqhelme.clients.<name>.*` <
endpoint < template/scope < request.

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
