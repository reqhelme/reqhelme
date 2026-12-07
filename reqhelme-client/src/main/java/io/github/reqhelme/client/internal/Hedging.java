package io.github.reqhelme.client.internal;

import io.github.reqhelme.client.http.ClientResponse;
import io.github.reqhelme.client.http.HttpStatus;
import io.github.reqhelme.client.resilience.HedgePolicy;
import io.github.reqhelme.core.CancellationReason;
import io.github.reqhelme.core.ExecutionContext;
import io.github.reqhelme.core.ExecutionPhase;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Runs copies of one logical request, each in its own child context so a losing copy can be
 * cancelled without touching the winner. The children share the parent's deadline and are
 * cancelled with it.
 */
final class Hedging {

    /** Sends one copy within the given context. */
    @FunctionalInterface
    interface Leg {
        ClientResponse send(ExecutionContext context) throws IOException;
    }

    /** Token bucket shared by all requests of a client. */
    static final class Budget {
        private final double ratio;
        private final double max;
        private double tokens;

        Budget(HedgePolicy policy) {
            this.ratio = policy.budgetRatio();
            this.max = policy.maxTokens();
            this.tokens = policy.maxTokens();
        }

        synchronized void deposit() {
            tokens = Math.min(max, tokens + ratio);
        }

        synchronized boolean tryWithdraw() {
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return true;
            }
            return false;
        }
    }

    /** One budget per hedge policy, per client. */
    static final class Budgets {
        private final ConcurrentHashMap<HedgePolicy, Budget> budgets =
                new ConcurrentHashMap<>();

        Budget forPolicy(HedgePolicy policy) {
            return budgets.computeIfAbsent(policy, Budget::new);
        }
    }

    private record Outcome(int leg, ClientResponse response, Throwable failure) {
    }

    private Hedging() {
    }

    static ClientResponse execute(ExecutionContext parent, HedgePolicy policy, Budget budget, Leg leg)
            throws IOException {
        budget.deposit();
        parent.enterPhase(ExecutionPhase.AWAIT_RESPONSE);
        LinkedBlockingQueue<Outcome> outcomes = new LinkedBlockingQueue<>();
        List<ExecutionContext> children = new ArrayList<>(policy.maxHedges() + 1);
        start(parent, leg, children, outcomes);
        int running = 1;
        Outcome fallback = null;
        try {
            while (true) {
                boolean mayHedge = children.size() <= policy.maxHedges();
                long remaining = parent.deadline().remainingNanos();
                long wait = mayHedge ? Math.min(policy.delay().toNanos(), remaining) : remaining;
                Outcome outcome = outcomes.poll(Math.max(0L, wait), TimeUnit.NANOSECONDS);
                if (outcome == null) {
                    parent.checkActive();
                    if (mayHedge && budget.tryWithdraw()) {
                        start(parent, leg, children, outcomes);
                        running++;
                    }
                    continue;
                }
                running--;
                if (outcome.response != null && eligible(outcome.response.status())) {
                    closeResponse(fallback);
                    cancelOthers(children, outcome.leg, running, outcomes);
                    return outcome.response;
                }
                closeResponse(fallback);
                fallback = outcome;
                if (running == 0) {
                    // a failed copy is not hedged again; retries inside each copy handle that
                    return conclude(fallback);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            parent.cancellation().cancel(CancellationReason.INTERRUPTED);
            cancelOthers(children, -1, running, outcomes);
            throw parent.failureFor(e);
        } catch (RuntimeException e) {
            closeResponse(fallback);
            cancelOthers(children, -1, running, outcomes);
            throw e;
        } finally {
            for (ExecutionContext child : children) {
                for (int i = 0; i < child.attempts(); i++) {
                    parent.nextAttempt();
                }
            }
        }
    }

    private static void closeResponse(Outcome outcome) {
        if (outcome != null && outcome.response != null) {
            outcome.response.close();
        }
    }

    private static void start(ExecutionContext parent, Leg leg, List<ExecutionContext> children,
                              LinkedBlockingQueue<Outcome> outcomes) {
        int index = children.size();
        ExecutionContext child = ExecutionContext.start(parent.deadline(), null, ExecutionPhase.ADMISSION);
        child.priority(parent.priority());
        children.add(child);
        parent.cancellation().onCancel(() -> child.cancellation().cancel(
                parent.cancellation().reason() == CancellationReason.DEADLINE
                        ? CancellationReason.DEADLINE : CancellationReason.PARENT));
        VirtualThreadExecutor.INSTANCE.execute(() -> {
            try {
                outcomes.add(new Outcome(index, leg.send(child), null));
            } catch (Throwable t) {
                outcomes.add(new Outcome(index, null, t));
            }
        });
    }

    /** Cancels the other copies and closes any response they still deliver. */
    private static void cancelOthers(List<ExecutionContext> children, int winner, int running,
                                     LinkedBlockingQueue<Outcome> outcomes) {
        for (int i = 0; i < children.size(); i++) {
            if (i != winner) {
                children.get(i).cancellation().cancel(CancellationReason.PARENT);
            }
        }
        if (running > 0) {
            VirtualThreadExecutor.INSTANCE.execute(() -> drain(outcomes, running));
        }
    }

    private static void drain(LinkedBlockingQueue<Outcome> outcomes, int remaining) {
        for (int i = 0; i < remaining; i++) {
            try {
                Outcome late = outcomes.poll(1, TimeUnit.MINUTES);
                if (late == null) {
                    return;
                }
                if (late.response != null) {
                    late.response.close();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static ClientResponse conclude(Outcome outcome) throws IOException {
        if (outcome.response != null) {
            return outcome.response;
        }
        Throwable failure = outcome.failure;
        if (failure instanceof IOException io) {
            throw io;
        }
        if (failure instanceof RuntimeException runtime) {
            throw runtime;
        }
        if (failure instanceof Error error) {
            throw error;
        }
        throw new IOException(failure);
    }

    private static boolean eligible(HttpStatus status) {
        return !status.is5xxServerError() && !status.equals(HttpStatus.TOO_MANY_REQUESTS);
    }
}
