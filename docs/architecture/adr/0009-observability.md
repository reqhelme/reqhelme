# ADR-0009: Observability through request summaries

Status: accepted (Phase 5, first part)

## Decision

- One instrumentation source: at completion the pipeline builds a `RequestSummary` (ids, client,
  group, method, URI without query, URI template, status, caller outcome, remote outcome, failure
  type, measured phase durations) and passes it to `RequestObserver`s. Logging and Micrometer are
  both observers, so they never disagree and nothing is measured twice.
- Nothing is allocated when no observer is registered (the default).
- Only measured phases appear. Phases that did not run are absent, never zero-filled.
- Logging: `.logging()` on the client or a single request. Formats TABLE (default), TREE, COMPACT,
  JSON and PRETTY_JSON. Detail is BASIC (no headers) or HEADERS (redacted). Bodies are never
  logged. Output goes to the `io.github.reqhelme.http` `System.Logger` (bridged to SLF4J/Log4j2 by the
  application) or to a custom sink. Production JSON is an explicit setting; there is no
  environment detection.
- Redaction: a built-in denylist (Authorization, Cookie, Set-Cookie, API keys, and any name
  containing token/secret/password/session/credential) that can be extended but not reduced.
  Values are stripped of control characters and truncated to prevent log injection.
- Micrometer (`reqhelme-micrometer`, optional): one timer `reqhelme.client.requests` per logical
  request with tags client, group, method, uri (template or `none`), status and outcome. Spring Boot
  wires it automatically when exactly one `MeterRegistry` exists.

## Not yet

OpenTelemetry spans, Micrometer Observation/`ObservationRegistry` parity, per-attempt metrics (with
retries), real-time phase events in formats, slow/error sampling with bounded prior capture, and
the dashboard.
