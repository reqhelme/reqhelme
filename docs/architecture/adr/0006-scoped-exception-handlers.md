# ADR-0006: Scoped exception handlers

Status: accepted (implements ADDITIONAL_PROMPT exception management)

## Decision

- One mechanism, `ExceptionHandlers`, with scopes resolved in order: request, endpoint (method +
  URI template), client (unnamed = this client; named via `@ReqHelmeAdvice(clients=...)`), host,
  global. If nothing matches, the normalized ReqHelme exception is thrown unchanged.
- Within a scope, the handler for the closest superclass wins. Exact hosts beat wildcards.
  Duplicate type/scope/selector registrations fail at build time.
- Host matching is exact on normalized names: lower case, IDN to ASCII, trailing dot removed.
  `*.example.com` matches subdomains on a label boundary only. Origins
  (`https://host:port`) also compare scheme and effective port. No substring matching.
- Handlers only map to another exception. They never produce a success value; that is the
  fallback feature.
- Cancellations are passed only to handlers registered for `ReqHelmeCancelledException` or a
  subtype, so broad handlers can't hide cancellations.
- If a handler throws, its exception propagates with the original attached as suppressed. Handlers
  are never applied recursively.
- Plain Java: `@ReqHelmeAdvice` / `@ReqHelmeExceptionHandler` are scanned once by
  `ExceptionHandlers.builder().advice(obj)` and invoked through `MethodHandle`s. There is no
  reflection on the request path.
- Async: the deadline path completes the caller's future with the mapped exception. Mapping runs
  on a virtual thread so user handlers never block the deadline timer.

## Deviations from the proposal

- Exception names follow the existing hierarchy (`ReqHelmeTimeoutException`,
  `HttpStatusException#getResponseBodyAs`) instead of `RequestTimeoutException` /
  `HttpResponseException#getBodyAs`.
- An advice cannot combine `hosts` and `clients` yet (see open questions).
- Redirects are not followed by the default transport, so original and effective destination are
  currently the same. When redirect support lands, handlers will resolve against the original
  destination and diagnostics will record both.
- Lifecycle events for handler selection and timing are planned with the Phase 5 event engine.
