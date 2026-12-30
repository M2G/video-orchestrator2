package com.example.video_orchestrator.cleanup;

import java.time.Duration;
import java.util.Optional;

/** Verrou pour qu'une seule instance purge à la fois. */
public interface CleanupLock {

    /** Renvoie un verrou à libérer avec close(), ou vide s'il est déjà tenu ailleurs. */
    Optional<Handle> tryAcquire(String key, Duration ttl);

    @FunctionalInterface
    interface Handle extends AutoCloseable {
        @Override
        void close();
    }
}
