package com.example.video_orchestrator.cleanup;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Verrou Redis (SET NX PX) : plusieurs instances de l'orchestrateur ne purgent pas en même temps.
 * Le verrou n'est libéré que par son propriétaire (jeton comparé dans un script Lua).
 * Si Redis est injoignable, une exception remonte : le cleaner ne supprime alors rien.
 */
@Component
@ConditionalOnProperty(name = "video.cleaner.lock", havingValue = "redis")
public class RedisCleanupLock implements CleanupLock {

    private static final DefaultRedisScript<Long> RELEASE = new DefaultRedisScript<>("""
            if redis.call('get', KEYS[1]) == ARGV[1] then
              return redis.call('del', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;

    public RedisCleanupLock(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Optional<Handle> tryAcquire(String key, Duration ttl) {
        String token = UUID.randomUUID().toString();

        Boolean acquired = redis.opsForValue().setIfAbsent(key, token, ttl);
        if (!Boolean.TRUE.equals(acquired)) {
            return Optional.empty();
        }
        return Optional.of(() -> redis.execute(RELEASE, List.of(key), token));
    }
}
