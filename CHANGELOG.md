# Changelog

All notable changes are listed here. The project follows [Semantic Versioning](https://semver.org/);
until 1.0.0 the public API may change between minor versions.

## [Unreleased]

### Added

- Core execution primitives: monotonic deadlines, cancellation, execution context, bounded admission.
- RestClient-style client with URI templates, converters, interceptors, status handlers, exchange,
  multipart, API versioning, immutable builders and request templates.
- JDK `HttpClient` transport with deadline-bound streaming, TLS settings (independent verification
  switches, stores, pins), proxies, response size limits and shared connection pools.
- Redirect policy, resource groups, global admission limit, context propagation, `RequestResult`.
- Scoped exception handlers (request, endpoint, client, host, global) and `@ReqHelmeAdvice`.
- Request summaries, logging formats with mandatory redaction, Micrometer timers.
- Jackson 3 converter and Spring Boot 4 auto-configuration and starter.

### Changed

- Maven group id and Java root package are `io.github.reqhelme`.
