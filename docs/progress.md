# Progress

## 2026-12-07 — Batch 2: Phase 2b, Phase 3/4 slices, transport security, Spring Boot module

```text
Phase / status: IN PROGRESS. Batch 1 compiled successfully on the owner's machine (owner report).
                Batch 2 is written, not yet compiled or tested.
Requirements covered:
  Phase 2b  multipart (streamed file parts), API version via path segment and media type parameter
  Phase 3   ContextPropagator (ThreadLocal, MDC-style maps), RequestResult (toResult/toResultAsync)
  Phase 4   ResourceGroup (own pool/executor/limits), ResourceGroupResolver, global limiter (500/5000)
  Config    reqhelme-spring-boot-autoconfigure + starter: defaults, named clients, customizers,
            bean references, SSL bundles, application JsonMapper reuse, @ReqHelmeAdvice discovery
  Security  TlsSettings (independent verification switches, stores, protocols, pins), ProxySettings,
            RedirectPolicy, max response body size, TransportRegistry pool sharing
Evidence: owner reports the batch 1 build succeeded. Test results not reported yet.
Known limitations: see ADR-0008 capability matrix; no effective-config inspection yet; no HTTPS
            integration tests yet (need a generated test keystore, which needs keytool).
Next: owner builds -> fix compile errors -> run tests -> record counts; then Phase 5 observability.
```

## 2026-12-07 — Batch 1: Phases 0–2 (first vertical slice)

```text
Phase / status: code written; the owner later reported a successful build. Test results not reported.
Covered: R01.1–R01.5, R02.1–R02.2, R02-X, R03.1–R03.2, R05.1, R15.1 (partial), R15.2, R17, R18
```

### Environment

- JDK 25 at `C:\Program Files\Microsoft\jdk-25.0.0.36-hotspot` (default `java` on PATH is 21).
  Maven 3.9.11. Spring Boot 4.2.0, Spring Framework 7.1.0, Jackson 3.1.8, JUnit 6.1.3.

### Deferred owner instruction

- After all phases are finished, read `documentations/DOCUMENTATION_PROMPT.md` and apply it,
  including `GETTING_STARTED.md` and `COMPLETE_REFERENCE.md` (CONFIGURATION_PROMPT_2 §22).
