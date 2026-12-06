# Open questions

Decided so far: Apache-2.0 license; hybrid thread-safety design (ADR-0005); no RestTemplate,
RestClient, WebClient or Reactor underneath (ADR-0003); `master` branch.

| # | Topic | Options | Recommendation |
|---|---|---|---|
| 1 | Namespace `io.reqhelme` | keep after verifying domain/Central namespace; or `io.github.abiyevkamil` | Verify before any publishing |
| 2 | Default transport | JDK HttpClient (current) vs OkHttp vs Apache HC5 | Keep JDK as default; add OkHttp adapter for phase timings; decide after the spike |
| 3 | Fallback when the deadline expires | reserve part of the budget for recovery, or only allow immediate/preloaded values at expiry | Only immediate/preloaded values by default; an explicit `recoveryBudget` reservation is opt-in |
| 4 | Advice combining `hosts` and `clients` | AND semantics, or disallow (current) | Disallow until a use case appears |
| 5 | `maxQueuedRequests` default | 1000 (current), 10x concurrency, or 0 (fail fast) | Keep 1000 until load tests |
| 6 | 1.0 scope | all phases before 1.0, or core+Boot+resilience+auth+cache+mock+dashboard first | Decide at the Phase 5 private alpha |
| 7 | Contributions | CLA, DCO or neither | DCO (keeps relicensing options for your own code, low friction) |
| 8 | AI modules (R14) | in scope for this repo, or later | Confirm before Phase 14 |
| 9 | `ADDITIONAL_PROMPT_INTEGRATION.md` | the file ends mid-sentence at line 254 | Owner to send the remainder if any |
