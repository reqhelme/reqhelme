package io.github.reqhelme.core;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class CancellationTest {

    @Test
    void firstReasonWinsAndCallbacksRunOnce() {
        Cancellation cancellation = new Cancellation();
        AtomicInteger calls = new AtomicInteger();
        cancellation.onCancel(calls::incrementAndGet);

        assertThat(cancellation.cancel(CancellationReason.DEADLINE)).isTrue();
        assertThat(cancellation.cancel(CancellationReason.CALLER)).isFalse();
        assertThat(cancellation.reason()).isEqualTo(CancellationReason.DEADLINE);
        assertThat(calls).hasValue(1);
    }

    @Test
    void lateRegistrationRunsImmediately() {
        Cancellation cancellation = new Cancellation();
        cancellation.cancel(CancellationReason.CALLER);
        AtomicInteger calls = new AtomicInteger();
        cancellation.onCancel(calls::incrementAndGet);
        assertThat(calls).hasValue(1);
    }

    @Test
    void unregisteredCallbackDoesNotRun() {
        Cancellation cancellation = new Cancellation();
        AtomicInteger calls = new AtomicInteger();
        Registration registration = cancellation.onCancel(calls::incrementAndGet);
        registration.unregister();
        cancellation.cancel(CancellationReason.CALLER);
        assertThat(calls).hasValue(0);
    }

    @Test
    void failingCallbackDoesNotStopOthers() {
        Cancellation cancellation = new Cancellation();
        AtomicInteger calls = new AtomicInteger();
        cancellation.onCancel(() -> {
            throw new IllegalStateException("boom");
        });
        cancellation.onCancel(calls::incrementAndGet);
        cancellation.cancel(CancellationReason.CALLER);
        assertThat(calls).hasValue(1);
    }

    @RepeatedTest(50)
    void concurrentCancelAndRegisterRunEachCallbackExactlyOnce() throws Exception {
        Cancellation cancellation = new Cancellation();
        AtomicInteger calls = new AtomicInteger();
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads * 2);
        for (int i = 0; i < threads; i++) {
            Thread.ofVirtual().start(() -> {
                await(start);
                cancellation.onCancel(calls::incrementAndGet);
                done.countDown();
            });
            Thread.ofVirtual().start(() -> {
                await(start);
                cancellation.cancel(CancellationReason.CALLER);
                done.countDown();
            });
        }
        start.countDown();
        done.await();
        assertThat(calls).hasValue(threads);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
