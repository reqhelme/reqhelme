# ADR-0005: Thread safety — immutable builders and templates, single-use specs

Status: accepted by owner (2026-12-07)

## Options considered

1. **Fully immutable (Riptide-style):** every fluent call returns a new spec. Every intermediate
   spec is shareable, but each request costs one object per fluent call (roughly 8–15).
2. **RestClient-style mutable:** fastest, but builders and specs can't be shared.
3. **Hybrid (chosen):** immutable client builder, immutable `RequestTemplate`, single-use per-call
   spec.

## Decision

- `ReqHelmeClient.Builder` is immutable. Every method returns a new builder that shares unchanged
  collections. State sits behind a `final` field, so builders are safely published even through
  data races.
- `RequestTemplate` (`client.template()`) is immutable. It stores customizations as a persistent
  shared-tail list (one node per derivation, no copying) and replays them onto a fresh spec.
- The spec from `client.get()` / `template.get()` is request-local and single-use.
- Effective client configuration is an immutable record. Per-request state lives in
  `ExecutionContext`.
- Shared physical resources (transport, scheduler, executor, limiter) are never created per
  request or per template.

## Consequences

- `Builder.apply` takes a `Function<Builder, Builder>`, unlike RestClient's `Consumer`.
  `Builder.clone()` is unnecessary and was removed.
- Values captured in templates (attribute values, converters, mappers) must themselves be
  immutable or thread-safe. This is documented on `RequestTemplate`.
- JMH must confirm that the extra builder allocations stay off the hot path (they do by design:
  builders are configuration-time objects).
