# ADR-0013: GET caching, cached fallback and deduplication

Status: accepted (Phase 8)

## Decision

- Caching and deduplication are GET-only. Using them on any other method fails when the request is
  configured. Nothing is cached by default, and the caller always chooses the TTL.
- `.cache(ttl)`: cache-first. A stored 200 response younger than `min(ttl, max-age)` is returned
  with no network call (summary source `CACHE`, 0 attempts). `no-cache` responses are stored only
  for fallback.
- `.cacheFallback(maxAge[, triggers])`: network-first. Successful 200 responses are stored. On a
  trigger (default: timeouts only; opt-in connection failures, 502/503/504, open circuit breaker)
  the newest stored response younger than `maxAge` is returned. The summary shows outcome
  `RECOVERED`, source `CACHE_FALLBACK` and the original failure. Caller cancellation is never
  recovered.
- At the total deadline only a local, already-stored entry is used. A remote cache lookup that has
  not finished in time is not awaited (ANSWERS.md Q3). Async calls with `cacheFallback` let the
  worker answer, because transport waits are aborted at the deadline anyway.
- Entries keep their original `storedAt`; serving them never renews them.
- Only 200 responses are stored; failures, fallbacks and mocked responses never are. `no-store` and
  `Vary: *` are respected, and shared caches skip `private`.
- Keys are identity-aware: method, normalized URI with query, `cachePartition` (tenant/principal),
  the client's auth provider instance, a hash of explicit `Authorization`/`Cookie` headers, and
  `Accept`. Values of other `Vary` headers are checked on lookup. Raw bytes are stored, so
  different converters or mappers never share converted objects.
- Built-in `InMemoryResponseCache`: LRU with an entry count (default 1000) and fixed internal
  limits of 64 MiB in total and 1 MiB per entry. Larger responses pass through uncached.
  `ResponseCache` is the SPI for Caffeine/Redis/Spring Cache adapters.
- `.deduplicate()`: identical concurrent GETs (same key) share one execution that runs on its own
  context. Every waiter keeps its own deadline and cancellation, so the first caller's
  cancellation never cancels the shared call. Each waiter gets its own copy of the bytes. At most
  1000 keys are in flight; shared bodies are capped at 16 MiB.

## Not yet

Conditional revalidation (ETag / If-None-Match), Caffeine/Redis/Spring Cache adapters, cache
metrics, manual invalidation API on the client, preloading fallbacks from a remote cache before the
deadline.
