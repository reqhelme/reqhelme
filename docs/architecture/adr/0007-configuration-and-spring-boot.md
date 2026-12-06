# ADR-0007: Configuration model and Spring Boot integration

Status: accepted (implements CONFIGURATION_PROMPT and CONFIGURATION_PROMPT_2, part 1)

## Decision

- No configuration mechanism is mandatory. YAML, Java (`@Bean`, customizers, builder calls),
  `@Value`/`@ConfigurationProperties` in the application's own namespace, and plain Java without
  Spring all work and can be mixed.
- The injected `ReqHelmeClient.Builder` is a **singleton**. It is immutable (ADR-0005), so every
  bean that derives a client from it gets an independent builder; nothing leaks between them.
- `ReqHelmeClientCustomizer` returns the builder (`Builder customize(Builder)`) because builders are
  immutable. Ordering uses `@Order`/`Ordered`. `forClient(name, ...)` and `forHost(host, ...)`
  scope a customizer; host scoping uses exact host matching on the client's base URL.
- Named clients (`reqhelme.clients.<name>`) are created lazily by `ReqHelmeClients` and also
  registered as beans named after the client with `defaultCandidate=false`, so `@Qualifier` works and
  by-type injection never becomes ambiguous. An existing bean with the same name is never replaced.
- Bean references in YAML (`json-mapper`, `executor`, `ssl.bundle`) are resolved at startup. A
  missing or wrong-type bean fails with the property path and the bean name, never with values.
- The application's Jackson 3 `JsonMapper` is reused automatically (lowest precedence after
  built-ins), so Boot's naming strategy, modules and mixins apply without configuration.
- Credential headers (`Authorization`, `Cookie`, `Proxy-Authorization`, `X-Api-Key`) are rejected in
  `reqhelme.defaults` so global defaults can't send credentials to every host.

## Precedence (lowest to highest)

1. ReqHelme built-in defaults
2. Application infrastructure (application `JsonMapper`, `@ReqHelmeAdvice` handlers)
3. `reqhelme.defaults`
4. Global customizers (ordered)
5. `reqhelme.clients.<name>` (named clients)
6. Client- and host-scoped customizers (ordered)
7. Explicit builder calls in application code
8. Request templates, then individual requests

This matches the owner's proposal except that host-specific *YAML* configuration does not exist.
Host scoping is offered through customizers (build time) and exception handlers (per request,
against the actual destination).

Unset values (`null`) inherit. An explicit `false`, `0` or empty value overrides. Nested redirect
settings merge field by field with the defaults. Headers merge by name.

## Not yet implemented

Effective-configuration inspection, a dashboard view of it, Spring `HttpMessageConverter` /
`ClientHttpRequestInterceptor` adapters, SSL bundle reload, and retry/logging/auth properties
(those arrive with their phases).
