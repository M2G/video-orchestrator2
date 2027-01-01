package com.example.video_orchestrator.cleanup;

import com.example.video_orchestrator.config.CleanerProperties;
import com.example.video_orchestrator.metrics.CleanerMetrics;
import com.example.video_orchestrator.repository.VideoJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;

/**
 * Un passage de purge : garde-fous, choix des jobs, puis fichiers (corbeille) avant la ligne en base.
 * Si le processus s'arrête entre les deux, le job reste DONE et sera repris au passage suivant.
 */
@Component
@ConditionalOnProperty(name = "video.cleaner.enabled", havingValue = "true", matchIfMissing = true)
class JobPurger {

    private static final Logger log = LoggerFactory.getLogger(JobPurger.class);

    // le garde-fou sur la proportion de jobs ne s'applique qu'à partir de ce nombre de jobs
    static final long MIN_JOBS_FOR_GUARD = 20;

    private final VideoJobRepository repository;
    private final CleanerProperties props;
    private final JobTrash trash;
    private final CleanerMetrics metrics;

    JobPurger(VideoJobRepository repository, CleanerProperties props, JobTrash trash, CleanerMetrics metrics) {
        this.repository = repository;
        this.props = props;
        this.trash = trash;
        this.metrics = metrics;
    }

    void purge() {
        long eligible = repository.countDoneOlderThan(props.retention());
        long total = repository.countByStatus().values().stream().mapToLong(Long::longValue).sum();

        // garde-fou : une règle mal réglée viserait une grande partie des jobs d'un coup
        if (total >= MIN_JOBS_FOR_GUARD && eligible > props.maxRatio() * total) {
            metrics.blocked();
            log.error("event=cleanup_blocked_too_many_jobs eligible={} total={} maxRatio={}",
                    eligible, total, props.maxRatio());
            return;
        }

        List<Long> ids = repository.findDoneOlderThan(props.retention(), props.maxPerRun());

        if (props.dryRun()) {
            metrics.wouldDelete(ids.size());
            log.info("event=cleanup_dry_run wouldDelete={} eligible={} jobIds={}", ids.size(), eligible, ids);
            return;
        }

        trash.purgeExpired();

        int deleted = 0;
        for (long id : ids) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            if (purgeJob(id)) {
                deleted++;
            }
        }
        metrics.deleted(deleted);
        log.info("event=cleanup_done deleted={} eligible={}", deleted, eligible);
    }

    private boolean purgeJob(long id) {
        if (id <= 0) {
            return false;
        }
        try {
            trash.moveStreams(id);
            trash.moveUpload(id);
        } catch (IOException | RuntimeException e) {
            metrics.error();
            log.error("event=cleanup_trash_failed jobId={} error={}", id, e.toString());
            return false;
        }
        try {
            return repository.deleteIfDone(id);
        } catch (RuntimeException e) {
            metrics.error();
            log.error("event=cleanup_db_failed jobId={} error={}", id, e.toString());
            return false;
        }
    }
}
