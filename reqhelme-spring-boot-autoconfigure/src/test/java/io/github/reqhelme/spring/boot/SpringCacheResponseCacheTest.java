package io.github.reqhelme.spring.boot;

import io.github.reqhelme.client.ReqHelmeClient;
import io.github.reqhelme.client.cache.CachedResponse;
import io.github.reqhelme.client.http.HttpHeaders;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SpringCacheResponseCacheTest {

    private static final String CACHE_NAME = "http";

    @Test
    void storesEntriesAsBytesAndDropsUnreadableOnes() {
        ConcurrentMapCache backend = new ConcurrentMapCache(CACHE_NAME);
        SpringCacheResponseCache cache = new SpringCacheResponseCache(backend, true);
        CachedResponse entry = new CachedResponse(200, new HttpHeaders().set(HttpHeaders.ETAG, "\"1\""),
                "body".getBytes(StandardCharsets.UTF_8), Instant.now(), Duration.ofMinutes(1), Map.of());

        cache.put("k", entry);
        assertThat(backend.get("k").get()).isInstanceOf(byte[].class);
        assertThat(cache.get("k").body()).isEqualTo(entry.body());
        assertThat(cache.isShared()).isTrue();

        backend.put("bad", "not bytes");
        backend.put("corrupt", new byte[]{9, 9, 9, 9, 9});
        assertThat(cache.get("bad")).isNull();
        assertThat(cache.get("corrupt")).isNull();
        assertThat(backend.get("corrupt")).isNull();

        cache.invalidateAll();
        assertThat(cache.get("k")).isNull();
    }

    @Test
    void propertySelectsTheSpringCache() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReqHelmeAutoConfiguration.class))
                .withBean(CacheManager.class, () -> new ConcurrentMapCacheManager(CACHE_NAME))
                .withPropertyValues("reqhelme.cache.spring-cache=" + CACHE_NAME)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(ReqHelmeClient.class)).isNotNull();
                });
    }

    @Test
    void unknownCacheNameFailsFast() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ReqHelmeAutoConfiguration.class))
                .withBean(CacheManager.class, () -> new ConcurrentMapCacheManager(CACHE_NAME))
                .withPropertyValues("reqhelme.cache.spring-cache=missing")
                .run(context -> assertThat(context).hasFailed());
    }
}
