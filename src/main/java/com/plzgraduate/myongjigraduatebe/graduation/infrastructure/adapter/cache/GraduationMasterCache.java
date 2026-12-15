package com.plzgraduate.myongjigraduatebe.graduation.infrastructure.adapter.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.cache.Cache;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

final class GraduationMasterCache {
    private final MasterCacheAccess access;
    private final Cache cache;
    private final ObjectMapper mapper;
    private final Object[] locks = new Object[256];
    private final Counter hits;
    private final Counter misses;
    private final Counter loads;
    private final Counter bypasses;

    GraduationMasterCache(Cache cache, ObjectMapper mapper, MeterRegistry registry,
        LongSupplier ticker, int maxConcurrent) {
        this.cache = cache;
        this.mapper = mapper;
        access = new MasterCacheAccess(maxConcurrent, ticker, registry);
        Arrays.setAll(locks, ignored -> new Object());
        hits = MasterCacheAccess.counter(registry, "hit");
        misses = MasterCacheAccess.counter(registry, "miss");
        loads = MasterCacheAccess.counter(registry, "load");
        bypasses = MasterCacheAccess.counter(registry, "bypass");
    }

    String key(String kind, Object... arguments) {
        try {
            return mapper.writeValueAsString(List.of(kind, Arrays.asList(arguments)));
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Cannot encode graduation master cache key", exception);
        }
    }

    <T> List<T> get(String key, Class<T> entryType, Supplier<List<T>> loader) {
        boolean attempted = false;
        if (!access.blocked()) {
            // Coalesce local misses. Run failure/saturation fallback outside the stripe lock.
            synchronized (locks[Math.floorMod(key.hashCode(), locks.length)]) {
                attempted = access.tryRead();
                if (attempted) {
                    Optional<List<T>> result = readOrPopulate(key, entryType, loader);
                    if (result.isPresent()) {
                        return result.get();
                    }
                }
            }
        }
        if (!attempted) {
            bypasses.increment();
        }
        return load(loader);
    }

    // Empty means retry outside the lock. A successful lookup can itself contain an empty list.
    private <T> Optional<List<T>> readOrPopulate(String key, Class<T> entryType, Supplier<List<T>> loader) {
        boolean success = false;
        try {
            Cache.ValueWrapper entry = cache.get(key);
            if (entry != null) {
                List<T> result = validated(entry.get(), entryType);
                hits.increment();
                success = true;
                return Optional.of(result);
            }
            success = true;
        } catch (RuntimeException exception) {
            access.fail(exception);
            return Optional.empty();
        } finally {
            access.exit(success);
        }
        misses.increment();
        List<T> result = load(loader);
        publishAfterCommit(key, result);
        return Optional.of(result);
    }

    private static <T> List<T> validated(Object entry, Class<T> entryType) {
        if (!(entry instanceof List<?> values) || values.stream().anyMatch(value -> !entryType.isInstance(value))) {
            throw new IllegalStateException("Unexpected graduation master cache schema");
        }
        return values.stream().map(entryType::cast).toList();
    }

    private <T> List<T> load(Supplier<List<T>> loader) {
        loads.increment();
        // DB failures must propagate, rather than being mistaken for cache failures.
        return List.copyOf(loader.get());
    }

    private void publishAfterCommit(String key, List<?> value) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            put(key, value);
        } else if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    put(key, value);
                }
            });
        }
    }

    private void put(String key, List<?> value) {
        if (!access.tryWrite()) {
            return;
        }
        try {
            cache.put(key, value);
        } catch (RuntimeException exception) {
            access.fail(exception);
        } finally {
            access.exit(false);
        }
    }
}
