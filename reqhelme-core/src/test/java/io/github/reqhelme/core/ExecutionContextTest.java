package io.github.reqhelme.core;

import io.github.reqhelme.core.event.LifecycleEvent;
import io.github.reqhelme.core.exception.ReqHelmeCancelledException;
import io.github.reqhelme.core.exception.ReqHelmeTimeoutException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExecutionContextTest {

    private final ManualClock clock = new ManualClock();

    @Test
    void recordsPhaseDurations() {
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofSeconds(5), clock), null,
                ExecutionPhase.ADMISSION);
        clock.advance(Duration.ofMillis(10));
        context.enterPhase(ExecutionPhase.AWAIT_RESPONSE);
        clock.advance(Duration.ofMillis(40));
        context.complete(null);

        assertThat(context.phaseDurations())
                .containsEntry(ExecutionPhase.ADMISSION, Duration.ofMillis(10))
                .containsEntry(ExecutionPhase.AWAIT_RESPONSE, Duration.ofMillis(40));
        assertThat(context.phase()).isEqualTo(ExecutionPhase.COMPLETED);
    }

    @Test
    void timeoutBeforeSendingIsNotSent() {
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofMillis(100), clock), null,
                ExecutionPhase.ADMISSION);
        clock.advance(Duration.ofMillis(100));
        assertThatThrownBy(context::checkActive)
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                        e -> assertThat(e.getRemoteOutcome()).isEqualTo(RemoteOutcome.NOT_SENT));
    }

    @Test
    void timeoutAfterSendingIsUnknown() {
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofMillis(100), clock), null,
                ExecutionPhase.ADMISSION);
        context.enterPhase(ExecutionPhase.AWAIT_RESPONSE);
        clock.advance(Duration.ofMillis(150));
        assertThatThrownBy(context::checkActive)
                .isInstanceOfSatisfying(ReqHelmeTimeoutException.class,
                        e -> assertThat(e.getRemoteOutcome()).isEqualTo(RemoteOutcome.UNKNOWN));
    }

    @Test
    void callerCancellationIsReportedAsCancellation() {
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofSeconds(1), clock), null,
                ExecutionPhase.ADMISSION);
        context.cancellation().cancel(CancellationReason.CALLER);
        assertThatThrownBy(context::checkActive).isInstanceOf(ReqHelmeCancelledException.class);
    }

    @Test
    void completesOnceAndEmitsEvents() {
        List<LifecycleEvent> events = new ArrayList<>();
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofSeconds(1), clock), events::add,
                ExecutionPhase.ADMISSION);
        assertThat(context.complete(null)).isTrue();
        assertThat(context.complete(new RuntimeException())).isFalse();
        assertThat(events).extracting(LifecycleEvent::type)
                .containsExactly(LifecycleEvent.Type.PHASE_STARTED, LifecycleEvent.Type.PHASE_ENDED,
                        LifecycleEvent.Type.SUCCEEDED);
    }

    @Test
    void watchdogCancelsAtTheDeadline() throws Exception {
        ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofMillis(50)), null,
                ExecutionPhase.ADMISSION);
        context.armWatchdog(DeadlineScheduler.shared());
        Thread.sleep(300);
        assertThat(context.cancellation().reason()).isEqualTo(CancellationReason.DEADLINE);
    }

    @Test
    void completionRemovesTheWatchdog() {
        DeadlineScheduler scheduler = DeadlineScheduler.create(1);
        try {
            ExecutionContext context = ExecutionContext.start(Deadline.after(Duration.ofMinutes(5)), null,
                    ExecutionPhase.ADMISSION);
            context.armWatchdog(scheduler);
            assertThat(scheduler.pendingTasks()).isEqualTo(1);
            context.complete(null);
            assertThat(scheduler.pendingTasks()).isZero();
        } finally {
            scheduler.shutdown();
        }
    }
}
