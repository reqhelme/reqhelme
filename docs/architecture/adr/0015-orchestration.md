# ADR-0015: Request orchestration

Status: accepted (Phase 11)

## Decision

- Orchestration lives in `io.github.reqhelme.client.orchestration` and is plain Java: no reactive
  types and no separate workflow engine. It works across clients because it does not depend on a
  particular client instance.
- `RequestScope` is bound with a Java 25 `ScopedValue`. Every request started inside it gets the
  earlier of its own deadline and the scope's. It is cancelled with the scope, with reason `PARENT`,
  or `DEADLINE` when the scope expired. It also receives the scope's headers and attributes, and
  request-level values win. Async requests read the scope at submission. Nested scopes can only
  shorten the deadline. Scope headers cannot be credentials, because they go to every host.
- `Sequence` is an immutable, persistent chain of typed steps. Each execution opens a scope. No step
  starts after that scope has stopped. Failures propagate unchanged unless a `recover` step matches
  them, and timeouts or cancellations of the sequence are never recovered.
- `Parallel` runs each `Step` on its own virtual thread inside a child scope:
  - A required failure with fail-fast cancels the scope and interrupts the other running steps.
  - The call never returns later than the group's deadline. A step that finishes after the group
    stopped counts as `CANCELLED`: the deadline wins.
  - Missing required steps raise `ParallelFailureException`, which carries the partial results.
  - `maxConcurrency` is a semaphore that waiting steps hold no worker for, so nested groups cannot
    starve or deadlock each other.
- `OrderedExecutor` runs tasks in order per key:
  - The ordering point is acceptance. Waiting tasks hold no thread, and a key's state is removed when
    it is idle.
  - Limits apply to the number of keys, the queue per key and the total queue.
  - Queue timeout (`EXECUTOR_QUEUE`) and scope expiry fail a queued task without running it.
    Cancelling the future removes a queued task or cancels the requests of a running one.
  - Failure policy is `CONTINUE` by default; `HALT_KEY` fails the tasks queued behind a failure.
  - Ordering is local only. It makes no claim about remote or distributed order.

## Consequences

- Plain Java between requests is not interrupted at a scope deadline (except in `Parallel` steps,
  which are interrupted when the group stops). `RequestScope.checkActive()` is available for long
  non-HTTP work.
- Context such as MDC is carried into parallel and ordered tasks only through explicitly registered
  `ContextPropagator`s, the same contract the client uses for async requests.
