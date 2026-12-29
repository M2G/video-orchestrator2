package com.example.video_orchestrator.storage;

import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.repository.VideoJobRepository;
import com.example.video_orchestrator.runner.StaleJobReaper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StaleJobReaperTest {

    @Mock VideoJobRepository repository;

    private StaleJobReaper reaper(Duration timeout) {
        return new StaleJobReaper(repository, new VideoProperties(Path.of("u"), Path.of("s"), timeout));
    }

    @Test
    void failsStalePendingJobsWithConfiguredTimeout() {
        when(repository.failStalePending(Duration.ofMinutes(90))).thenReturn(List.of(1L, 2L));

        reaper(Duration.ofMinutes(90)).run();

        verify(repository).failStalePending(Duration.ofMinutes(90));
    }

    @Test
    void databaseErrorDoesNotStopTheScheduler() {
        when(repository.failStalePending(Duration.ofHours(1))).thenThrow(new IllegalStateException("db down"));

        assertDoesNotThrow(() -> reaper(Duration.ofHours(1)).run());
    }
}
