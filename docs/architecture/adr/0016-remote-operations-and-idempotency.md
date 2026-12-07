# ADR-0016: Remote operations, idempotency and reconciliation

Status: accepted (Phase 12)

## Decision

- `idempotencyKey(key)` on the request spec sends `Idempotency-Key` once per logical request, so every
  retry carries the same value, and marks the request replay-safe. The caller supplies the key,
  because a key ReqHelme generated could not be recovered after a restart. Control characters are
  rejected.
- `RemoteOperation` follows server-side asynchronous work and is opt-in: there is no automatic
  polling of every 202.
  - `submit(client, spec, policy)` returns a handle. Nothing polls until `await`, `awaitAsync` or
    `pollNow` is called, so fire-and-forget means "accepted", never "done". `resume(client, uri,
    policy)` rebuilds a handle from a stored status URI.
  - `RemoteOperationPolicy` holds the status body type, a state classifier (default: 202 pending,
    other 2xx/303 done), status and result location extractors (default `Location`), interval
    1s × 1.5 up to 10s with 20 % jitter, `Retry-After` honoured up to 5 min, 30s operation budget,
    10s per poll, 1000 polls, and 3 consecutive transient poll failures (I/O, poll timeout, 429, 5xx).
  - Waits between polls are timer callbacks: no thread sleeps. Polls run on virtual threads under a
    lock, so they never overlap even if `pollNow` races the background loop. A poll is bounded by
    min(poll timeout, remaining operation budget). No poll starts if the next delay would pass the
    deadline. A watchdog completes waiters at the deadline.
  - Status and result URIs resolve relative to the response URI. They must keep the submission's
    scheme, host and port unless the policy lists other hosts, which blocks SSRF through a hostile
    `Location`. Credentials follow the client's normal host scoping.
  - The operation inherits the submitter's `RequestScope` deadline. Outcomes: success returns the
    final response; a server-reported failure raises `RemoteOperationException(FAILED)`; running
    out of budget raises a `ReqHelmeTimeoutException` with `PENDING`; an unreadable status raises
    `RemoteOperationException(UNKNOWN)`; `cancelLocally()` raises a caller cancellation. Local cancel
    never claims to stop the remote work.
- `Reconciliation` handles only `RemoteOutcome.UNKNOWN` failures that are not caller cancellations.
  It runs a caller-supplied lookup within its own budget, nested in the current scope, retried while
  the answer is unknown. `FOUND` returns the value with path `RECONCILED`. `ABSENT` rethrows the
  original failure unless `resubmitWhenAbsent()` allows exactly one more attempt. A still-unknown
  outcome raises `UnknownOutcomeException`. Nothing is ever resubmitted blindly.

## Not included

- Webhook/callback receivers with signature verification and persistence for multi-instance
  workflows. Those need an HTTP server and a store, so they belong in an application or a separate
  module. The handle's `statusUri()` and `resume` are the hook for persisting state.
