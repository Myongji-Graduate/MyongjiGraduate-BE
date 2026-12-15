package com.plzgraduate.myongjigraduatebe.graduation.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.plzgraduate.myongjigraduatebe.core.exception.GraduationQueryBusyException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GraduationQueryBulkheadTest {
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @AfterEach
    void closeRegistry() {
        metrics.close();
    }

    @Test
    void missingSettingsKeepExistingDeploymentsDisabled() {
        new ApplicationContextRunner().withBean(SimpleMeterRegistry.class, () -> metrics)
            .withUserConfiguration(GraduationQueryBulkhead.class)
            .run(context -> {
                assertThat(context).hasNotFailed();
                var gate = context.getBean(GraduationQueryBulkhead.class);
                assertThat(gate.execute(this::active)).isZero();
            });
    }

    @Test
    void disabledLeavesCallsUnrestrictedEvenForSmallPools() {
        var gate = new GraduationQueryBulkhead(false, 8, 96, 500, 2, 4, metrics);
        assertThat(gate.execute(() -> gate.execute(this::active))).isZero();
        assertThat(waitCount()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "0,1,100", "10,1,100", "8,-1,100", "8,192,100", "8,2147483647,100",
        "8,1,-1", "8,1,0", "8,1,1501"
    })
    void rejectsInvalidSettingsAndCapacityThatConsumesTheWholePool(int concurrent, int queued, int ms) {
        assertThatThrownBy(() -> new GraduationQueryBulkhead(true, concurrent, queued, ms, 10, 200, metrics))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void waitsBeforeCallingTheUseCaseAndRejectsOverflowWithoutRunningItsWork() throws Exception {
        var gate = enabled(1, 1500);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> gate.execute(() -> hold(release)));
            try {
                awaitValue("active", 1);
                var second = executor.submit(() -> gate.execute(this::active));
                awaitValue("waiting", 1);
                assertThatThrownBy(() -> gate.execute(this::unexpected)).isInstanceOf(GraduationQueryBusyException.class);
                assertThat(rejected("full")).isEqualTo(1);
                assertThat(second.isDone()).isFalse();
                release.countDown();
                assertThat(first.get(3, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(second.get(3, TimeUnit.SECONDS)).isEqualTo(1);
            } finally {
                release.countDown();
            }
        }
        assertThat(waitCount()).isEqualTo(1);
        assertIdle();
    }

    @Test
    void timeoutReleasesOnlyTheWaitingSlot() {
        var gate = enabled(1, 20);
        gate.execute(() -> {
            for (int i = 0; i < 2; i++) {
                assertThatThrownBy(() -> gate.execute(this::unexpected))
                    .isInstanceOf(GraduationQueryBusyException.class);
                assertThat(active()).isEqualTo(1);
            }
            return null;
        });
        assertThat(rejected("timeout")).isEqualTo(2);
        assertThat(rejected("full")).isZero();
        assertThat(waitCount()).isEqualTo(2);
        assertIdle();
    }

    @Test
    void interruptedWaiterRestoresInterruptFlagWithoutLeakingCapacity() {
        var gate = enabled(1, 1500);
        var waiter = new AtomicReference<Thread>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            gate.execute(() -> {
                var result = executor.submit(() -> {
                    waiter.set(Thread.currentThread());
                    assertThatThrownBy(() -> gate.execute(this::unexpected))
                        .isInstanceOf(GraduationQueryBusyException.class);
                    return Thread.currentThread().isInterrupted();
                });
                awaitValue("waiting", 1);
                waiter.get().interrupt();
                await().atMost(3, TimeUnit.SECONDS).until(result::isDone);
                assertThat(result.resultNow()).isTrue();
                assertThat(active()).isEqualTo(1);
                return null;
            });
        }
        assertThat(rejected("interrupted")).isEqualTo(1);
        assertThat(rejected("timeout")).isZero();
        assertIdle();
    }

    @Test
    void propagatesTheOriginalFailureAndReturnsThePermit() {
        var gate = enabled(0, 0);
        var failure = new IllegalStateException("failed read");
        assertThatThrownBy(() -> gate.execute(() -> { throw failure; })).isSameAs(failure);
        assertThat(gate.execute(this::active)).isEqualTo(1);
        assertThat(rejected("full")).isZero();
        assertIdle();
    }

    private GraduationQueryBulkhead enabled(int queue, int ms) {
        return new GraduationQueryBulkhead(true, 1, queue, ms, 10, 200, metrics);
    }

    private double unexpected() {
        throw new AssertionError("Rejected work reached the use case");
    }

    private double hold(CountDownLatch release) {
        try {
            assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        return active();
    }

    private void awaitValue(String name, int expected) {
        await().pollInterval(5, TimeUnit.MILLISECONDS).atMost(1, TimeUnit.SECONDS)
            .until(() -> metrics.get("graduation.bulkhead." + name).gauge().value() == expected);
    }

    private double active() {
        return metrics.get("graduation.bulkhead.active").gauge().value();
    }

    private long waitCount() {
        return metrics.get("graduation.bulkhead.wait").timer().count();
    }

    private double rejected(String reason) {
        return metrics.get("graduation.bulkhead.rejected").tag("reason", reason).counter().count();
    }

    private void assertIdle() {
        assertThat(active()).isZero();
        assertThat(metrics.get("graduation.bulkhead.waiting").gauge().value()).isZero();
    }
}
