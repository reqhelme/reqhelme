# Extensibility

Ordinary use needs none of this. This page is for teams that plug their own components into
ReqHelme without forking it.

## Extension points available today

| Contract | Package | Scope | Thread safety | May block | Frequency | Deadline / cancellation | Failure behavior | Ownership |
|---|---|---|---|---|---|---|---|---|
| `HttpTransport` | `client.transport` | shared per client/group | must be thread-safe | yes, but every wait bounded by `context.deadline()` | per attempt | must register an abort hook on `context.cancellation()` | throw normalized exceptions | user-supplied transports are never closed |
| `BodyConverter` / `BodyConverterProvider` | `client.convert` | shared | must be thread-safe, stateless per call | reads/writes streams; deadline-bound streams | per body | stream reads fail at the deadline | wrapped in `ConversionException` | user-owned |
| `ClientInterceptor` | `client.interceptor` | shared | must be thread-safe | yes, counts against the deadline | per logical request (may call `proceed` more than once for repeatable bodies) | `chain.proceed` checks the deadline | propagates to the caller | user-owned |
| `ClientRequestInitializer` | `client.interceptor` | shared | must be thread-safe | should not | per logical request | inside the deadline | propagates | user-owned |
| `ResponseErrorHandler` | `client.error` | shared or per request | must be thread-safe if shared | reads error body (bounded) | per response matching a predicate | inside the deadline | thrown exception is the request failure | user-owned |
| `ExceptionMapper` / `@ReqHelmeAdvice` | `client.error` | shared | must be thread-safe | must not | per failure | runs after the outcome is decided; async deadline mapping runs on a virtual thread | handler failure propagates with the original suppressed; never recursive | user-owned |
| `ContextPropagator` | `client.context` | shared | must be thread-safe | must not | per async submission | n/a | restore failures are isolated per propagator | user-owned |
| `ResourceGroupResolver` | `client` | shared | must be thread-safe | must not | per request without explicit group | runs before the deadline starts | unknown group fails the request | user-owned |
| `RequestObserver` | `client.observe` | shared | must be thread-safe | must not | per completed request | after completion | exceptions are swallowed; never affect the request | user-owned |
| `LifecycleListener` | `core.event` | shared | must be thread-safe | must not | per phase transition | synchronous | exceptions are swallowed | user-owned |
| `AuthProvider` | `client.auth` | shared | must be thread-safe | may block within `context.deadline()` | per physical attempt | must respect the deadline | `AuthenticationException` prevents sending | user-owned |
| `TokenSource` | `client.auth` | shared, wrapped by `TokenCache` | one call at a time per cache | yes, within the given deadline | per acquisition | given deadline | failure triggers failure backoff | user-owned |
| `ApiVersionInserter` | `client` | shared | must be thread-safe | must not | per request | inside the deadline | propagates | user-owned |
| `UriBuilderFactory` | `client.uri` | shared | must be thread-safe | must not | per request spec | before execution | propagates | user-owned |
| `ReqHelmeClientCustomizer` (Spring) | `spring.boot` | startup | n/a | may | per managed builder | n/a | fails startup | Spring bean |

Registration: builder methods (programmatic), Spring beans (`ReqHelmeClientCustomizer`,
`@ReqHelmeAdvice`, `MeterRegistry`, `JsonMapper`, SSL bundles), bean references in
`reqhelme.*` properties, and `ServiceLoader` for `BodyConverterProvider`. Explicit selection always
beats discovery. Discovery never activates behavior that changes semantics (only codecs and
metrics).

## Guarantees and limits

- ReqHelme never closes resources it did not create.
- Extension code cannot be preempted. A converter or interceptor stuck in CPU work delays a
  synchronous caller until it returns; the result is then discarded and the deadline outcome is
  reported. Async callers are completed at the deadline regardless.
- Observability extensions are isolated: their failures never fail a request.
- No reflection or classpath scanning on the request path. Advice methods are resolved to
  `MethodHandle`s at startup; observers are skipped entirely when none are registered.

## Gap analysis against the restored requirements (ANSWERS.md Part III)

| Section | Status | Missing work | Phase |
|---|---|---|---|
| 8 Reuse existing infrastructure | partial | Spring `HttpMessageConverter`/interceptor/request-factory adapters; reuse of existing token caches comes with auth | 5, 7 |
| 9 Configuration extensibility | partial | Typed provider configuration contract (providers bind their own `@ConfigurationProperties` prefix; validated at startup) | 6–7 |
| 10 Safety and ownership | documented above | Contract tests per SPI | 16 |
| 11 Failure isolation | implemented for observers, listeners, handlers | Security-policy extension (must fail closed) arrives with governance | 13 |
| 12 Performance | design rules followed | JMH with and without extensions | 13, 16 |
| 13 Observability of extensions | missing | Extension name/duration/outcome in summaries and the dashboard | 5, 10 |
| 14 Backward compatibility | policy in ADR-0010 | japicmp check after the first release; experimental-API marker | 16 |
| 15 Third-party ecosystem | partial | Extension development guide with a reference implementation and a contract-test toolkit | 9, 16 |
| 16 Testing | partial | Provider replacement/composition/conflict tests per new SPI | ongoing |
| 17 Documentation | this page | Complete examples per extension point | 16 |
