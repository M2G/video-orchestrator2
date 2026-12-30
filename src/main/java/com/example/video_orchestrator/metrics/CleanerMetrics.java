package com.example.video_orchestrator.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Métriques du cleaner, mêmes noms que la version Go :
 * video_cleaner_deleted_total, video_cleaner_would_delete_total, video_cleaner_errors_total,
 * video_cleaner_blocked_total, video_cleaner_dry_run.
 * Aucun nom ne finit par "_created" (suffixe réservé par le client Prometheus).
 */
@Component
public class CleanerMetrics {

    private final Counter deleted;
    private final Counter wouldDelete;
    private final Counter errors;
    private final Counter blocked;
    private final AtomicInteger dryRun = new AtomicInteger(1);

    public CleanerMetrics(MeterRegistry registry) {
        this.deleted = Counter.builder("video.cleaner.deleted")
                .description("Old DONE jobs purged by the cleaner.").register(registry);
        this.wouldDelete = Counter.builder("video.cleaner.would.delete")
                .description("Jobs the cleaner would have purged (dry-run mode).").register(registry);
        this.errors = Counter.builder("video.cleaner.errors")
                .description("Errors met by the cleaner.").register(registry);
        this.blocked = Counter.builder("video.cleaner.blocked")
                .description("Cleaner runs aborted because too many jobs were eligible.").register(registry);
        Gauge.builder("video.cleaner.dry.run", dryRun, AtomicInteger::get)
                .description("1 when the cleaner runs in dry-run mode.").register(registry);
    }

    public void deleted(int n) { deleted.increment(n); }

    public void wouldDelete(int n) { wouldDelete.increment(n); }

    public void error() { errors.increment(); }

    public void blocked() { blocked.increment(); }

    public void dryRun(boolean value) { dryRun.set(value ? 1 : 0); }
}
