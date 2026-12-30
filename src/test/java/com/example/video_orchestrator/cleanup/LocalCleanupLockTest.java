package com.example.video_orchestrator.cleanup;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalCleanupLockTest {

    @Test
    void secondAcquireFailsUntilReleased() {
        var lock = new LocalCleanupLock();

        var first = lock.tryAcquire("k", Duration.ofMinutes(1));
        assertTrue(first.isPresent());
        assertFalse(lock.tryAcquire("k", Duration.ofMinutes(1)).isPresent());

        first.get().close();
        assertTrue(lock.tryAcquire("k", Duration.ofMinutes(1)).isPresent());
    }

    @Test
    void expiredLockCanBeTaken() throws InterruptedException {
        var lock = new LocalCleanupLock();

        assertTrue(lock.tryAcquire("k", Duration.ofMillis(20)).isPresent());
        Thread.sleep(50);

        assertTrue(lock.tryAcquire("k", Duration.ofMillis(20)).isPresent());
    }

    @Test
    void differentKeysAreIndependent() {
        var lock = new LocalCleanupLock();

        assertTrue(lock.tryAcquire("a", Duration.ofMinutes(1)).isPresent());
        assertTrue(lock.tryAcquire("b", Duration.ofMinutes(1)).isPresent());
    }
}
