package io.github.reqhelme.core;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeadlineTest {

    private final ManualClock clock = new ManualClock();

    @Test
    void remainingDecreasesAndExpires() {
        Deadline deadline = Deadline.after(Duration.ofSeconds(2), clock);
        assertThat(deadline.remaining()).isEqualTo(Duration.ofSeconds(2));

        clock.advance(Duration.ofMillis(1500));
        assertThat(deadline.remaining()).isEqualTo(Duration.ofMillis(500));
        assertThat(deadline.isExpired()).isFalse();

        clock.advance(Duration.ofMillis(500));
        assertThat(deadline.isExpired()).isTrue();
        assertThat(deadline.remainingNanos()).isZero();
    }

    @Test
    void childNeverExtendsParent() {
        Deadline parent = Deadline.after(Duration.ofSeconds(1), clock);
        Deadline child = parent.child(Duration.ofSeconds(10));
        assertThat(child.remaining()).isEqualTo(Duration.ofSeconds(1));

        Deadline shorter = parent.child(Duration.ofMillis(200));
        assertThat(shorter.remaining()).isEqualTo(Duration.ofMillis(200));
    }

    @Test
    void capNanosUsesTheSmallerLimit() {
        Deadline deadline = Deadline.after(Duration.ofMillis(300), clock);
        assertThat(deadline.capNanos(Duration.ofSeconds(5))).isEqualTo(Duration.ofMillis(300).toNanos());
        assertThat(deadline.capNanos(Duration.ofMillis(100))).isEqualTo(Duration.ofMillis(100).toNanos());
    }

    @Test
    void hugeBudgetsDoNotOverflow() {
        Deadline deadline = Deadline.after(Duration.ofSeconds(Long.MAX_VALUE), clock);
        assertThat(deadline.isExpired()).isFalse();
        assertThat(deadline.remainingNanos()).isEqualTo(Deadline.MAX_BUDGET_NANOS);
    }

    @Test
    void negativeBudgetIsRejected() {
        assertThatThrownBy(() -> Deadline.after(Duration.ofMillis(-1), clock))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noneIsUnbounded() {
        assertThat(Deadline.none().isBounded()).isFalse();
        assertThat(Deadline.none().isExpired()).isFalse();
        assertThat(Deadline.none().remainingNanos()).isEqualTo(Long.MAX_VALUE);
    }
}
