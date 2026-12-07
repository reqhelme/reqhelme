# ADR-0017: Streaming, routing, hedging, shadow traffic and adaptive admission

Status: accepted (Phase 13)

## Streaming

- `ServerSentEvents.open(spec[, limits])` and `NdJson.open(spec, decoder[, limits])` return an
  `EventStream<T>` that the caller owns. It is pull-based: an iterator or a `Stream` with `close()`.
  A slow consumer applies back-pressure through TCP; at most one item and the read buffer are held.
- Deadlines:
  - The request's total timeout bounds the whole stream, so streaming requests need a long one.
  - `StreamLimits` adds a first-event limit (default 30s), an idle limit (default 60s; SSE comments
    count as activity) and a maximum item size (1 MiB).
  - A timer closes the response when a limit is hit, so a blocked read ends. The failure is a
    `ReqHelmeTimeoutException` with `STREAM_FIRST_EVENT` or `STREAM_IDLE`, thrown from the next read.
    Delivered items stay delivered.
- Error statuses fail before the first item. A wrong content type or an oversized or undecodable item
  raises `StreamFormatException`. Error events after `200` are ordinary SSE events.
- Streams are never retried or resumed automatically. `lastEventId()` and `retry()` give the caller
  what a reconnect needs. The stream holds its admission permit until it is closed.
- SSE parsing follows WHATWG: BOM, CR/LF/CRLF, comments, multi-line data, `id` without NUL, numeric
  `retry`, and an unterminated final event is dropped.

## Routing

- `LoadBalancer` is a request interceptor for one logical host name:
  - Endpoints have a weight and a priority tier. Strategies are round robin, weighted random and
    least in-flight.
  - Passive ejection happens after consecutive connection failures or 502/503/504 responses. When
    every endpoint is ejected it fails open to the one ejected longest ago.
  - It fails over only on `NOT_SENT` failures.
  - Discovery suppliers are filtered by an allowlist.
  - Auth is resolved after interceptors, so credentials are scoped to the real endpoint host.
- `ShadowTraffic` mirrors sampled GET, HEAD and OPTIONS requests after the primary response, through a
  separate shadow client on a virtual thread. In-flight copies are capped (extra samples are dropped
  and counted), credential headers are never copied, and the result goes to a callback. The primary
  outcome is never affected.

## Hedging

- Hedging is opt-in, either as a client default (`hedging(policy)`) or per request
  (`hedge(policy)`, `noHedge()`).
- It applies only to replay-safe requests with repeatable bodies. The client default skips other
  requests; an explicit `hedge()` on them is a configuration error.
- Each copy runs in a child `ExecutionContext` that shares the parent deadline, so losers are
  cancelled individually. The first response that is not 429 or 5xx wins, and late responses are
  drained and closed.
- A token bucket per policy limits extra copies to `budgetRatio` of requests (default 10 %) with a
  burst cap. A failed copy is not hedged again; retries inside each copy handle that.

## Admission

- `ConcurrencyLimiter` now has FIFO queues per `RequestPriority` and aging: one level per 500 ms
  waited, so low priority is never starved. The limit can change at runtime. Priority is set per
  request with `.priority(...)` and carried on the `ExecutionContext`. It is local only.
- `maxConcurrentRequestsPerOrigin(n)` limits each physical send per `scheme://host:port`, including
  retries, redirects and load-balanced endpoints. The permit is held until the response is closed.
  Origins are capped at 1000, with an overflow bucket.
- `adaptiveConcurrency(policy)` replaces the fixed client limit with AIMD driven by request
  summaries:
  - It shrinks on timeouts, 429, 503, or latency above tolerance × best latency, at most once per
    best-latency interval.
  - It grows by about one per round while at least half the limit is in use.
  - It stays within min and max bounds and re-probes the best latency every 1000 samples.

## Not included

- WebSocket and bidirectional streaming.
- Runtime policy updates beyond the adaptive limit.
- The transport spike measurements (ADR-0002) need real benchmark runs on the owner's hardware.
