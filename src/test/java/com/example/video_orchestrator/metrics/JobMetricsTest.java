package com.example.video_orchestrator.metrics;

import com.example.video_orchestrator.model.VideoJobStatus;
import com.example.video_orchestrator.repository.VideoJobRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobMetricsTest {

    @Mock VideoJobRepository repository;

    @Test
    void gaugesExposeEveryStatusEvenAtZero() {
        when(repository.countByStatus()).thenReturn(Map.of(VideoJobStatus.DONE, 3L));
        var registry = new SimpleMeterRegistry();
        new JobMetrics(registry, repository);

        assertEquals(3.0, registry.get("video.jobs").tag("status", "DONE").gauge().value());
        assertEquals(0.0, registry.get("video.jobs").tag("status", "FAILED").gauge().value());
    }

    @Test
    void oneSqlQueryServesAllGaugesWithinTheCacheWindow() {
        when(repository.countByStatus()).thenReturn(Map.of());
        var registry = new SimpleMeterRegistry();
        new JobMetrics(registry, repository);

        for (VideoJobStatus status : VideoJobStatus.values()) {
            registry.get("video.jobs").tag("status", status.name()).gauge().value();
        }

        verify(repository, times(1)).countByStatus();
    }

    @Test
    void countersIncrement() {
        var registry = new SimpleMeterRegistry();
        var metrics = new JobMetrics(registry, repository);

        metrics.jobCreated();
        metrics.jobCreated();
        metrics.jobCompleted();

        assertEquals(2.0, registry.get("video.jobs.submitted").counter().count());
        assertEquals(1.0, registry.get("video.jobs.completed").counter().count());
    }
}
