package com.example.video_orchestrator.cleanup;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Test contre un vrai Redis, exécuté seulement si REDIS_HOST est défini (ex. REDIS_HOST=localhost
 * avec le port 6379 du compose publié). N'utilise qu'une clé unique, supprimée à la fin.
 */
@EnabledIfEnvironmentVariable(named = "REDIS_HOST", matches = ".+")
class RedisCleanupLockIntegrationTest {

    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;
    private RedisCleanupLock lock;
    private final String key = "test:lock:" + UUID.randomUUID();

    @BeforeEach
    void setUp() {
        int port = Integer.parseInt(System.getenv().getOrDefault("REDIS_PORT", "6379"));
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(System.getenv("REDIS_HOST"), port));
        factory.afterPropertiesSet();
        redis = new StringRedisTemplate(factory);
        redis.afterPropertiesSet();
        lock = new RedisCleanupLock(redis);
    }

    @AfterEach
    void tearDown() {
        redis.delete(key);
        factory.destroy();
    }

    @Test
    void onlyOneHolderAtATime() throws Exception {
        var first = lock.tryAcquire(key, Duration.ofSeconds(30));
        assertTrue(first.isPresent());
        assertTrue(lock.tryAcquire(key, Duration.ofSeconds(30)).isEmpty(), "second holder must be refused");

        first.get().close();

        var again = lock.tryAcquire(key, Duration.ofSeconds(30));
        assertTrue(again.isPresent(), "lock must be free after release");
        again.get().close();
    }

    @Test
    void expiredLockCannotBeReleasedByItsFormerOwner() throws Exception {
        var first = lock.tryAcquire(key, Duration.ofMillis(200));
        assertTrue(first.isPresent());
        Thread.sleep(400);

        var second = lock.tryAcquire(key, Duration.ofSeconds(30));
        assertTrue(second.isPresent());

        first.get().close(); // ne doit pas libérer le verrou du nouveau propriétaire
        assertFalse(lock.tryAcquire(key, Duration.ofSeconds(30)).isPresent());
        second.get().close();
    }
}
