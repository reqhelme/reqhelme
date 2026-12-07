# ADR-0011: Native resilience inside the deadline

Status: accepted (Phase 6, first part)

## Decision

- Retry, circuit breaker and rate limiting are built into the client. Users don't need Resilience4j.
  An optional Resilience4j adapter comes later and must not double-count (one retry layer, one
  breaker layer).
- They run **below** the interceptors, in the attempt loop: rate limit, then breaker, then send
  (including redirects), then the retry decision. Interceptors and observations see one logical
  exchange; `RequestSummary.attempts` counts physical attempts.
- Every wait (rate-limit permit, backoff, `Retry-After`) is bounded by the remaining deadline and
  wakes immediately on cancellation. A backoff that does not fit in the deadline ends the retries;
  the deadline is never extended.
- Retry safety: requests that provably were not sent (`RemoteOutcome.NOT_SENT`) may always be
  retried. Others only when replay-safe (idempotent method, `Idempotency-Key` header or
  `.idempotent()`). Non-repeatable bodies are never resent. Total-deadline timeouts, caller
  cancellation, open breakers, rate-limit and admission rejections are never retried.
- Breaker accounting: 5xx, transport failures and timeouts are failures. 4xx, caller cancellation
  and local rejections are not. Every granted permit is paired with exactly one result, so
  half-open trials stay bounded under concurrency. Scope is per client by default or per origin
  (at most 256 origins; the rest share the client breaker).
- Fallbacks are typed (`bodyOrElse`, `bodyOrDefault`, `bodyAsyncOrElse`). They receive the original
  failure and are never called for caller cancellation or interruption. A fallback exception carries
  the original failure as suppressed.
- Deadline expiry (ANSWERS.md Q3): without a recovery budget the fallback runs right away and must be
  an immediate value. With `.recoveryBudget(d)` the request itself gets `timeout - d`, and the
  fallback may use the remaining time. A value produced after the total deadline is discarded and the
  original failure is thrown.

## Added later

- Per-attempt timeout (`RetryPolicy.attemptTimeout`): limits waiting for response headers in one
  attempt, never beyond the total deadline. An attempt timeout is retryable when replay-safe.
- Retry budget per client: each request deposits `budgetRatio` (default 0.2) tokens, each retry
  withdraws one, plus `budgetMinPerSecond` (default 10). When it runs out, failures are returned
  instead of retried.

## Not yet

Releasing the admission permit during backoff, breaker state in summaries and the dashboard, the Resilience4j
adapter, GET cache fallback (Phase 8), and reporting recovered results as `RECOVERED` in
summaries.

## Addendum: Resilience4j adapter

`reqhelme-resilience4j` provides `Resilience4jInterceptor`, which applies an application's existing
Resilience4j `RateLimiter`, `Bulkhead` and `CircuitBreaker` (in that order) with their registries,
events and metrics.
- Rejections are never sent and surface as Resilience4j's own exceptions.
- The breaker records transport failures, and 5xx responses by default.
- Resilience4j's own waits are outside ReqHelme's deadline control, so short or zero wait
  durations are documented.
- The bulkhead permit is released when headers arrive.
- Resilience4j Retry and TimeLimiter are not adapted. Native retries and the hard deadline cover
  them without a second scheduler.
