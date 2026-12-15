package com.plzgraduate.myongjigraduatebe.graduation.infrastructure.adapter.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.plzgraduate.myongjigraduatebe.graduation.application.port.FindOptionalMandatoryPolicyPort;
import com.plzgraduate.myongjigraduatebe.graduation.infrastructure.adapter.persistence.OptionalMandatoryPolicyPersistenceAdapter;
import com.plzgraduate.myongjigraduatebe.lecture.application.port.FindBasicAcademicalCulturePort;
import com.plzgraduate.myongjigraduatebe.lecture.application.port.FindCommonCulturePort;
import com.plzgraduate.myongjigraduatebe.lecture.application.port.FindCoreCulturePort;
import com.plzgraduate.myongjigraduatebe.lecture.application.port.FindMajorPort;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.FindBasicAcademicalCulturePersistenceAdapter;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.FindCommonCulturePersistenceAdapter;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.FindCoreCulturePersistenceAdapter;
import com.plzgraduate.myongjigraduatebe.lecture.infrastructure.adapter.persistence.FindMajorPersistenceAdapter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.connection.RedisClusterConfiguration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.connection.RedisSentinelConfiguration;
import org.springframework.data.redis.connection.RedisSocketConfiguration;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

class GraduationMasterCacheConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
        .withInitializer(ctx -> ctx.getBeanFactory().setConversionService(ApplicationConversionService.getSharedInstance()))
        .withUserConfiguration(GraduationMasterCacheConfiguration.class)
        .withBean(ObjectMapper.class, ObjectMapper::new)
        .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
        .withBean(LettuceConnectionFactory.class, LettuceConnectionFactory::new)
        .withBean(FindCommonCulturePersistenceAdapter.class, () -> mock(FindCommonCulturePersistenceAdapter.class))
        .withBean(FindCoreCulturePersistenceAdapter.class, () -> mock(FindCoreCulturePersistenceAdapter.class))
        .withBean(FindMajorPersistenceAdapter.class, () -> mock(FindMajorPersistenceAdapter.class))
        .withBean(FindBasicAcademicalCulturePersistenceAdapter.class,
            () -> mock(FindBasicAcademicalCulturePersistenceAdapter.class))
        .withBean(OptionalMandatoryPolicyPersistenceAdapter.class,
            () -> mock(OptionalMandatoryPolicyPersistenceAdapter.class));

    @Test
    void disabledByDefaultAndKeepsOriginalPorts() {
        runner.run(context -> {
            assertThat(context).hasNotFailed()
                .doesNotHaveBean(GraduationMasterCache.class)
                .doesNotHaveBean(GraduationMasterRedis.class);
            assertThat(context.getBean(FindMajorPort.class))
                .isSameAs(context.getBean(FindMajorPersistenceAdapter.class));
            assertThat(context).hasSingleBean(FindCommonCulturePort.class)
                .hasSingleBean(FindCoreCulturePort.class)
                .hasSingleBean(FindBasicAcademicalCulturePort.class)
                .hasSingleBean(FindOptionalMandatoryPolicyPort.class);
        });
    }

    @Test
    void enabledDecoratorsArePrimaryWithoutReplacingPersistenceAdapters() {
        runner.withPropertyValues("cache.graduation-master.enabled=true",
            "cache.graduation-master.namespace=test", "cache.graduation-master.version=data-1")
            .run(context -> {
                assertThat(context).hasNotFailed().hasSingleBean(GraduationMasterCache.class);
                assertThat(context.getBeansOfType(RedisConnectionFactory.class)).hasSize(1);
                var master = context.getBean(GraduationMasterRedis.class).factory();
                assertThat(master).isNotSameAs(context.getBean(LettuceConnectionFactory.class));
                assertThat(master.getClientConfiguration().getCommandTimeout()).hasMillis(200);
                assertThat(context.getBean(FindCommonCulturePort.class))
                    .isNotSameAs(context.getBean(FindCommonCulturePersistenceAdapter.class));
                assertThat(context.getBean(FindCoreCulturePort.class))
                    .isNotSameAs(context.getBean(FindCoreCulturePersistenceAdapter.class));
                assertThat(context.getBean(FindMajorPort.class))
                    .isNotSameAs(context.getBean(FindMajorPersistenceAdapter.class));
                assertThat(context.getBean(FindBasicAcademicalCulturePort.class))
                    .isNotSameAs(context.getBean(FindBasicAcademicalCulturePersistenceAdapter.class));
                assertThat(context.getBean(FindOptionalMandatoryPolicyPort.class))
                    .isNotSameAs(context.getBean(OptionalMandatoryPolicyPersistenceAdapter.class));
            });
    }

    @Test
    void enabledCacheFailsStartupWithoutNamespaceOrWithInvalidVersion() {
        runner.withPropertyValues("cache.graduation-master.enabled=true")
            .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("cache.graduation-master.enabled=true",
            "cache.graduation-master.namespace=test", "cache.graduation-master.version=bad:version")
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void enabledCacheCanStartWithoutManuallyConfiguredVersion() {
        runner.withPropertyValues("cache.graduation-master.enabled=true", "cache.graduation-master.namespace=test")
            .run(context -> assertThat(context).hasNotFailed().hasSingleBean(GraduationMasterCache.class));
    }

    @ParameterizedTest
    @ValueSource(strings = {"timeout=0ms", "timeout=-1ms", "timeout=2001ms", "max-concurrent=0"})
    void rejectsInvalidLimitsWhenEnabled(String property) {
        runner.withPropertyValues("cache.graduation-master.enabled=true",
            "cache.graduation-master.namespace=test", "cache.graduation-master." + property)
            .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void configuredTimeoutDoesNotMutateOrDestroyTheDefaultClient() {
        runner.withPropertyValues("cache.graduation-master.enabled=true", "cache.graduation-master.namespace=test",
            "cache.graduation-master.timeout=500ms", "cache.graduation-master.max-concurrent=2")
            .run(context -> {
                var redis = context.getBean(GraduationMasterRedis.class);
                var app = context.getBean(LettuceConnectionFactory.class);
                var client = redis.factory().getClientConfiguration();
                assertThat(client.getCommandTimeout()).hasMillis(500);
                var options = client.getClientOptions().orElseThrow();
                assertThat(options.getSocketOptions().getConnectTimeout()).hasMillis(500);
                assertThat(app.getClientConfiguration().getCommandTimeout()).isNotEqualTo(client.getCommandTimeout());
                redis.close();
                assertThat(redis.factory().isRunning()).isFalse();
                assertThat(app.isRunning()).isTrue();
            });
    }

    @Test
    void sharedClientPreservesClusterEndpoint() {
        var cluster = new RedisClusterConfiguration().clusterNode("localhost", 7200);
        try (var redis = new GraduationMasterRedis(new LettuceConnectionFactory(cluster), Duration.ofMillis(200))) {
            assertThat(redis.factory().getClusterConfiguration()).isSameAs(cluster);
        }
    }

    @Test
    void sharedClientPreservesSentinelEndpoint() {
        var sentinel = new RedisSentinelConfiguration().master("test").sentinel("localhost", 26379);
        try (var redis = new GraduationMasterRedis(new LettuceConnectionFactory(sentinel), Duration.ofMillis(200))) {
            assertThat(redis.factory().getSentinelConfiguration()).isSameAs(sentinel);
        }
    }

    @Test
    void sharedClientPreservesSocketEndpoint() {
        var socket = new RedisSocketConfiguration("/tmp/test-redis.sock");
        try (var redis = new GraduationMasterRedis(new LettuceConnectionFactory(socket), Duration.ofMillis(200))) {
            assertThat(redis.factory().getSocketConfiguration()).isSameAs(socket);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sharedClientPreservesTlsMode(boolean startTls) {
        var ssl = LettuceClientConfiguration.builder().useSsl();
        if (startTls) {
            ssl.startTls();
        }
        var source = new LettuceConnectionFactory(new RedisStandaloneConfiguration(), ssl.build());
        try (var redis = new GraduationMasterRedis(source, Duration.ofMillis(200))) {
            var client = redis.factory().getClientConfiguration();
            assertThat(client.isUseSsl()).isTrue();
            assertThat(client.isStartTls()).isEqualTo(startTls);
        }
    }

    @Test
    void omittedVersionIsUniqueAndDeploymentSuppliedVersionIsPreserved() {
        String first = GraduationMasterCacheConfiguration.resolveVersion("");
        String second = GraduationMasterCacheConfiguration.resolveVersion("");
        assertThat(first).matches("startup-[0-9a-f-]{36}").isNotEqualTo(second);
        assertThat(GraduationMasterCacheConfiguration.resolveVersion("gha-12345-2"))
            .isEqualTo("gha-12345-2");
    }
}
