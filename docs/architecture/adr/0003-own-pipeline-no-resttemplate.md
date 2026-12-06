# ADR-0003: ReqHelme owns its pipeline; no RestTemplate/RestClient/WebClient underneath

Status: accepted (owner requirement, 2026-12-07)

## Decision

- ReqHelme never uses RestTemplate, RestClient or WebClient for execution and is not a wrapper
  around them.
- ReqHelme owns the pipeline: deadlines, cancellation, admission, conversion, exception mapping,
  and later resilience, auth, caching and instrumentation.
- HTTP is delegated to proven transports through `HttpTransport`. ReqHelme never implements the
  HTTP protocol itself.
- No Reactor or other reactive dependency in core or client. Async uses `CompletableFuture` and
  virtual threads.
- Spring components are reused only in the optional Spring integration module, via adapters into
  ReqHelme SPIs:
  - `HttpMessageConverters` / `HttpMessageConverter` -> `BodyConverter`
  - `UriBuilderFactory` -> `io.github.reqhelme.client.uri.UriBuilderFactory`
  - `ObservationRegistry` -> lifecycle listener/observation bridge
  - `ClientHttpRequestInterceptor`/`Initializer` -> ReqHelme interceptor/initializer, with a
    capability check where they can't honor deadlines
- The public API mirrors RestClient for migration (see `docs/spec/restclient-parity.md`).

## Why

Wrapping RestClient would hand deadline enforcement, cancellation and resource accounting to a
layer that can't guarantee them (RestClient has no total deadline and no async cancellation).

## Consequences

Some RestClient features need to be re-implemented, for example URI encoding and status handlers.
They are covered by contract tests rather than delegated.
