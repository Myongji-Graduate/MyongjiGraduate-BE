package com.plzgraduate.myongjigraduatebe.graduation.api;

import com.plzgraduate.myongjigraduatebe.core.exception.GraduationQueryBusyException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Shared by the two synchronous graduation reads, before their transactional use cases. */
@Component
public final class GraduationQueryBulkhead {
    private static final String REJECTIONS = "graduation.bulkhead.rejected";
    private static final String REASON_TAG = "reason";
    private final boolean enabled;
    private final int waitTimeoutMs;
    private final Semaphore running;
    private final Semaphore waiting;
    private final Counter full;
    private final Counter timeout;
    private final Counter interrupted;
    private final Timer waitTime;

    public GraduationQueryBulkhead(
        @Value("${graduation.bulkhead.enabled:false}") boolean enabled,
        @Value("${graduation.bulkhead.max-concurrent:8}") int maxConcurrent,
        @Value("${graduation.bulkhead.max-queued:96}") int maxQueued,
        @Value("${graduation.bulkhead.wait-timeout-ms:500}") int waitTimeoutMs,
        @Value("${spring.datasource.hikari.maximum-pool-size:10}") int poolSize,
        @Value("${server.tomcat.threads.max:200}") int httpThreads,
        MeterRegistry metrics
    ) {
        if (enabled) {
            validate(maxConcurrent, maxQueued, waitTimeoutMs, poolSize, httpThreads);
        }
        this.enabled = enabled;
        this.waitTimeoutMs = waitTimeoutMs;
        this.running = new Semaphore(maxConcurrent, true);
        this.waiting = new Semaphore(maxQueued);
        metrics.gauge("graduation.bulkhead.active", running, permits -> maxConcurrent - permits.availablePermits());
        metrics.gauge("graduation.bulkhead.waiting", waiting, permits -> maxQueued - permits.availablePermits());
        full = metrics.counter(REJECTIONS, REASON_TAG, "full");
        timeout = metrics.counter(REJECTIONS, REASON_TAG, "timeout");
        interrupted = metrics.counter(REJECTIONS, REASON_TAG, "interrupted");
        waitTime = metrics.timer("graduation.bulkhead.wait");
    }

    private static void validate(int concurrent, int queued, int waitMs, int poolSize, int httpThreads) {
        if (concurrent < 1 || concurrent >= poolSize) {
            throw new IllegalArgumentException("Graduation concurrency must leave at least one DB connection free");
        }
        if (queued < 0 || (long) concurrent + queued >= httpThreads) {
            throw new IllegalArgumentException("Graduation capacity must leave room for other HTTP requests");
        }
        if (waitMs < 0 || waitMs > 1500 || (queued > 0 && waitMs == 0)) {
            throw new IllegalArgumentException("Graduation wait must be 1..1500ms, or 0ms without a queue");
        }
    }

    public <T> T execute(Supplier<T> query) {
        if (!enabled) {
            return query.get();
        }
        boolean acquired = false;
        try {
            // The timed overload honors existing waiters even for an immediate attempt.
            acquired = running.tryAcquire(0, TimeUnit.MILLISECONDS);
            if (!acquired) {
                if (!waiting.tryAcquire()) {
                    throw rejected(full);
                }
                long start = System.nanoTime();
                try {
                    acquired = running.tryAcquire(waitTimeoutMs, TimeUnit.MILLISECONDS);
                } finally {
                    waiting.release();
                    waitTime.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
                }
                if (!acquired) {
                    throw rejected(timeout);
                }
            }
            return query.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw rejected(interrupted);
        } finally {
            if (acquired) {
                running.release();
            }
        }
    }

    private GraduationQueryBusyException rejected(Counter reason) {
        reason.increment();
        return new GraduationQueryBusyException();
    }
}
