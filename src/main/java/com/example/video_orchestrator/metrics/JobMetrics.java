package com.example.video_orchestrator.metrics;

import com.example.video_orchestrator.model.VideoJobStatus;
import com.example.video_orchestrator.repository.VideoJobRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Métriques métier (mêmes noms que la version Go une fois exportées par Prometheus) :
 * video_jobs{status}, video_jobs_submitted_total, video_jobs_completed_total.
 * Les requêtes HTTP, le pool Hikari et la JVM sont déjà mesurés par Spring Boot Actuator.
 */
@Component
public class JobMetrics {

    private static final Logger log = LoggerFactory.getLogger(JobMetrics.class);
    private static final long CACHE_MS = 5_000;

    private final VideoJobRepository repository;
    private final Counter created;
    private final Counter completed;

    private volatile Map<VideoJobStatus, Long> cache = Map.of();
    private volatile long cachedAt = 0;

    public JobMetrics(MeterRegistry registry, VideoJobRepository repository) {
        this.repository = repository;
        this.created = Counter.builder("video.jobs.submitted")
                .description("Jobs created by uploads.").register(registry);
        this.completed = Counter.builder("video.jobs.completed")
                .description("Jobs marked DONE by the watcher.").register(registry);

        // une gauge par statut, toujours présente (même à 0)
        for (VideoJobStatus status : VideoJobStatus.values()) {
            Gauge.builder("video.jobs", this, m -> m.count(status))
                    .description("Number of jobs by status.")
                    .tag("status", status.name())
                    .register(registry);
        }
    }

    public void jobCreated() {
        created.increment();
    }

    public void jobCompleted() {
        completed.increment();
    }

    private double count(VideoJobStatus status) {
        refreshIfStale();
        return cache.getOrDefault(status, 0L);
    }

    // une seule requête SQL pour les 4 gauges, au plus toutes les 5 s
    private synchronized void refreshIfStale() {
        long now = System.currentTimeMillis();
        if (now - cachedAt < CACHE_MS) {
            return;
        }
        cachedAt = now;
        try {
            cache = repository.countByStatus();
        } catch (RuntimeException e) {
            log.warn("event=job_count_failed error={}", e.toString());
        }
    }
}
