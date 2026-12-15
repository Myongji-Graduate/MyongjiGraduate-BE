package com.plzgraduate.myongjigraduatebe.graduation.infrastructure.adapter.cache;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.TimeoutOptions;
import java.time.Duration;
import org.springframework.data.redis.connection.RedisConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

/** Private client for the shared cache. Never register a second application RedisConnectionFactory. */
final class GraduationMasterRedis implements AutoCloseable {
    private final LettuceConnectionFactory factory;

    GraduationMasterRedis(LettuceConnectionFactory source, Duration timeout) {
        if (timeout.compareTo(Duration.ofMillis(1)) < 0 || timeout.compareTo(Duration.ofSeconds(2)) > 0) {
            throw new IllegalArgumentException("Shared cache timeout must be between 1ms and 2s");
        }
        var original = source.getClientConfiguration();
        var options = original.getClientOptions().orElseGet(ClientOptions::create);
        var client = LettuceClientConfiguration.builder()
            .commandTimeout(timeout)
            .shutdownTimeout(Duration.ZERO)
            .clientOptions(options.mutate()
                .socketOptions(options.getSocketOptions().mutate().connectTimeout(timeout).build())
                .timeoutOptions(TimeoutOptions.enabled(timeout))
                .disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS)
                .build());
        original.getClientResources().ifPresent(client::clientResources);
        original.getClientName().ifPresent(client::clientName);
        original.getRedisCredentialsProviderFactory().ifPresent(client::redisCredentialsProviderFactory);
        original.getReadFrom().ifPresent(client::readFrom);
        if (original.isUseSsl()) {
            var ssl = client.useSsl();
            if (original.isStartTls()) ssl.startTls();
        }
        factory = new LettuceConnectionFactory(endpoint(source), client.build());
        factory.afterPropertiesSet();
    }

    private static RedisConfiguration endpoint(LettuceConnectionFactory source) {
        if (source.getClusterConfiguration() != null) return source.getClusterConfiguration();
        if (source.getSentinelConfiguration() != null) return source.getSentinelConfiguration();
        if (source.getSocketConfiguration() != null) return source.getSocketConfiguration();
        return source.getStandaloneConfiguration();
    }

    LettuceConnectionFactory factory() {
        return factory;
    }

    @Override
    public void close() {
        factory.destroy();
    }
}
