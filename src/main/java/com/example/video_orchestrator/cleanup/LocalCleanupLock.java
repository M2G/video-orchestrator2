package com.example.video_orchestrator.cleanup;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Verrou en mémoire : suffisant pour une instance unique (video.cleaner.lock=local, par défaut). */
@Component
@ConditionalOnProperty(name = "video.cleaner.lock", havingValue = "local", matchIfMissing = true)
public class LocalCleanupLock implements CleanupLock {

    private final Map<String, Instant> until = new ConcurrentHashMap<>();

    @Override
    public Optional<Handle> tryAcquire(String key, Duration ttl) {
        Instant now = Instant.now();
        boolean[] acquired = {false};

        until.compute(key, (k, expiry) -> {
            if (expiry == null || !now.isBefore(expiry)) {
                acquired[0] = true;
                return now.plus(ttl);
            }
            return expiry;
        });

        if (!acquired[0]) {
            return Optional.empty();
        }
        return Optional.of(() -> until.remove(key));
    }
}
