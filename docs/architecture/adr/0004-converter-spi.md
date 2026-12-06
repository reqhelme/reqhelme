# ADR-0004: Body converter SPI and discovery

Status: accepted

## Decision

- `BodyConverter` is a plain-Java SPI: full generic `Type`, `MediaType`, streams, hints. No Spring
  or Jackson types.
- Default order: `byte[]`, `String`, `FormData`, then ServiceLoader-discovered converters
  (`BodyConverterProvider`), so `String` bodies are never JSON-encoded.
- Overrides by direction: client `requestConverter`/`responseConverter`, request
  `requestConverter`/`responseConverter`/`converter`. Overrides are consulted first and the
  shared list stays intact.
- `ReqHelmeJackson.jsonMapper(mapper)` replaces only the JSON converter.
- User mappers are used as-is and never reconfigured per call.
- Discovery can be disabled (`discoverConverters(false)`). Spring Boot integration will feed the
  application's configured converters and `JsonMapper` instead of discovered defaults.

## Why

Codec discovery mirrors what RestClient does for Jackson, so JSON works without configuration.
This differs from resilience providers, which are never silently activated from the classpath.

## Open

Multipart, streaming response converters (SSE/NDJSON), and a Spring `HttpMessageConverter`
bridge are planned.
