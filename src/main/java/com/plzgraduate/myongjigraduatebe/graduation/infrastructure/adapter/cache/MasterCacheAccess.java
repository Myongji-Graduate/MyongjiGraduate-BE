package com.plzgraduate.myongjigraduatebe.graduation.infrastructure.adapter.cache;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.function.LongSupplier;
import lombok.extern.slf4j.Slf4j;

/** Only state transitions are synchronized. No waiting for a permit, Redis or SQL under this monitor. */
@Slf4j
final class MasterCacheAccess {
    private static final long COOLDOWN = Duration.ofSeconds(5).toNanos();
    private final int limit;
    private final LongSupplier clock;
    private final Counter errors;
    private final Counter saturated;
    private final Counter probes;
    private int active;
    private boolean open;
    private boolean probing;
    private long failedAt;

    MasterCacheAccess(int limit, LongSupplier clock, MeterRegistry registry) {
        if (limit < 1) throw new IllegalArgumentException("Shared cache max-concurrent must be positive");
        this.limit = limit;
        this.clock = clock;
        errors = counter(registry, "error");
        saturated = counter(registry, "saturated");
        probes = counter(registry, "probe");
    }

    static Counter counter(MeterRegistry registry, String outcome) {
        return registry.counter("graduation.master.cache", "outcome", outcome);
    }

    synchronized boolean blocked() {
        return open && (active > 0 || clock.getAsLong() - failedAt < COOLDOWN);
    }

    boolean tryRead() {
        return tryEnter(true);
    }

    boolean tryWrite() {
        return tryEnter(false);
    }

    private synchronized boolean tryEnter(boolean read) {
        if (open) {
            // Do not let a late afterCommit write be the recovery probe.
            if (!read || blocked()) return false;
            probing = true;
            probes.increment();
        } else if (active >= limit) {
            saturated.increment();
            return false;
        }
        active++;
        return true;
    }

    synchronized void exit(boolean success) {
        active--;
        // A probe is admitted only after prior requests drain, so no older success can close the circuit.
        if (probing && success) open = false;
        probing = false;
    }

    void fail(RuntimeException cause) {
        boolean warn;
        synchronized (this) {
            warn = !open || probing;
            open = true;
            failedAt = clock.getAsLong();
        }
        errors.increment();
        if (warn) {
            log.warn("Shared graduation cache unavailable, bypassing Redis for 5s ({})",
                cause.getClass().getSimpleName());
        }
    }
}
