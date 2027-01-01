package com.example.video_orchestrator.cleanup;

import com.example.video_orchestrator.config.CleanerProperties;
import com.example.video_orchestrator.metrics.CleanerMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Lance la purge des anciens jobs DONE (répertoire HLS et MP4 d'origine) : verrou distribué (Redis),
 * échec fermé si le verrou est indisponible. Mêmes protections que la version Go : mode simulation
 * par défaut, corbeille avant suppression définitive, plafond par passage, arrêt si trop de jobs
 * sont éligibles (voir JobPurger), jamais de lien symbolique suivi (voir JobTrash).
 */
@Component
@ConditionalOnProperty(name = "video.cleaner.enabled", havingValue = "true", matchIfMissing = true)
public class JobCleaner {

    private static final Logger log = LoggerFactory.getLogger(JobCleaner.class);

    static final String LOCK_KEY = "lock:cleanup";

    private final CleanupLock lock;
    private final JobPurger purger;
    private final CleanerMetrics metrics;

    JobCleaner(CleanupLock lock, JobPurger purger, CleanerMetrics metrics, CleanerProperties props) {
        this.lock = lock;
        this.purger = purger;
        this.metrics = metrics;

        metrics.dryRun(props.dryRun());
        log.info("event=cleaner_started dryRun={} retention={} maxPerRun={}",
                props.dryRun(), props.retention(), props.maxPerRun());
    }

    // intervalle au format ISO-8601 (PT1H) : c'est le seul que @Scheduled accepte dans une propriété
    @Scheduled(initialDelayString = "${video.cleaner.initial-delay:PT10S}",
            fixedDelayString = "${video.cleaner.interval:PT1H}")
    public void run() {
        runOnce();
    }

    void runOnce() {
        Optional<CleanupLock.Handle> handle;
        try {
            handle = lock.tryAcquire(LOCK_KEY, Duration.ofMinutes(5));
        } catch (RuntimeException e) {
            // Redis injoignable : on ne supprime rien (échec fermé)
            metrics.error();
            log.error("event=cleanup_lock_failed error={}", e.toString());
            return;
        }
        if (handle.isEmpty()) {
            log.debug("event=cleanup_skipped_lock_held");
            return;
        }

        try (CleanupLock.Handle ignored = handle.get()) {
            purger.purge();
        } catch (RuntimeException e) {
            metrics.error();
            log.error("event=cleanup_failed", e);
        }
    }
}
