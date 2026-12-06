# ADR-0001: Module boundaries

Status: accepted (provisional until 1.0)

## Decision

Start with `reqhelme-core`, `reqhelme-client`, `reqhelme-jackson` and `reqhelme-bom`. Core is
JDK-only. The transport SPI lives in `reqhelme-client`, not a separate `reqhelme-transport-spi` or
`reqhelme-spi` module. The default JDK transport lives in the client module because it has no
third-party dependencies.

## Why

- Core and client are separated because core primitives (deadline, cancellation, admission,
  exceptions) will be reused by non-HTTP-request lifecycles: polling, auth token acquisition,
  streaming and AI scopes.
- A separate SPI module adds a dependency hop without isolating any third-party dependency.
  Revisit when a second transport module exists.
- Jackson is a separate module so plain Java users who don't need JSON, or who use another
  library, don't pull it in.

## Consequences

Additional transports (OkHttp, Apache HttpClient 5) become `reqhelme-transport-*` modules that
depend on `reqhelme-client`. No cycles: core <- client <- adapters.
