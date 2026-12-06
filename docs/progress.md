# Progress

## 2026-12-07 — Phases 0–2 (first vertical slice)

```text
Phase / status: IN PROGRESS. Code written, NOT compiled, NOT tested.
                The owner asked not to run build/java/mvn commands yet.
Requirements covered: R01.1–R01.5, R02.1–R02.2, R02-X, R03.1–R03.2, R05.1 (per client),
                      R15.1 (partial), R15.2, R17, R18
Implementation: reqhelme-core (Deadline, Cancellation, ExecutionContext, DeadlineScheduler,
                ConcurrencyLimiter, exceptions, lifecycle events), reqhelme-client (API, URI
                templates, converters, JDK transport, exception scopes, RequestTemplate),
                reqhelme-jackson (Jackson 3 converter + ServiceLoader registration)
Evidence: none yet. Test sources exist (core: 4 classes, client: 7, jackson: 1) but have not been run.
Security/resource review: header injection rejected; headers and URIs redacted in toString/messages;
                only http/https; no redirects; error bodies capped at 64 KiB; buffering capped at 16 MiB;
                permits/responses/watchdogs released exactly once by construction (to be verified by tests).
Known limitations: String/byte[] bodies are read fully (no size cap yet); no decompression;
                no multipart; no DNS/TLS phase timings with the JDK transport; CPU-bound user code
                cannot be preempted.
Open questions: see open-questions.md
Next: owner allows a build -> fix compile errors -> run tests -> record pass/fail here.
```

### Environment

- JDK 25 present at `C:\Program Files\Microsoft\jdk-25.0.0.36-hotspot` (default `java` on PATH is 21;
  set `JAVA_HOME` to JDK 25 before `./mvnw verify`). Maven 3.9.11.
- Versions pinned to Spring Boot 4.2.0 management (verified on Maven Central 2026-12-07):
  Jackson 3.1.8, JUnit 6.1.3, AssertJ 3.27.7. Spring Framework 7.1.0 is the parity baseline.

### Deferred owner instruction

- After all phases are finished, read `documentations/DOCUMENTATION_PROMPT.md` and apply it.
