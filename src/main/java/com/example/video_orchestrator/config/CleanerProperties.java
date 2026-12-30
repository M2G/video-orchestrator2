package com.example.video_orchestrator.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configuration "video.cleaner.*" : purge des anciens jobs DONE.
 *
 * @param enabled   active le cleaner
 * @param dryRun    true : seulement des logs et une métrique, rien n'est supprimé
 * @param retention âge minimum d'un job DONE avant purge (au moins 1 h)
 * @param interval  délai entre deux passages
 * @param maxPerRun plafond de jobs traités par passage
 * @param maxRatio  le passage est annulé si plus de cette part des jobs est éligible (0 &lt; x &le; 1)
 * @param trashTtl  durée de conservation dans la corbeille avant suppression définitive
 * @param lock      "local" (une instance) ou "redis" (plusieurs instances)
 */
@ConfigurationProperties(prefix = "video.cleaner")
public record CleanerProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("true") boolean dryRun,
        @DefaultValue("168h") Duration retention,
        @DefaultValue("1h") Duration interval,
        @DefaultValue("50") int maxPerRun,
        @DefaultValue("0.5") double maxRatio,
        @DefaultValue("24h") Duration trashTtl,
        @DefaultValue("local") String lock
) {
    public static final Duration MIN_RETENTION = Duration.ofHours(1);

    public CleanerProperties {
        if (retention.compareTo(MIN_RETENTION) < 0) {
            throw new IllegalArgumentException(
                    "video.cleaner.retention must be at least " + MIN_RETENTION + " (got " + retention + ")");
        }
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("video.cleaner.interval must be positive");
        }
        if (maxPerRun <= 0) {
            throw new IllegalArgumentException("video.cleaner.max-per-run must be positive");
        }
        if (maxRatio <= 0 || maxRatio > 1) {
            throw new IllegalArgumentException("video.cleaner.max-ratio must be in ]0, 1]");
        }
        if (trashTtl.isNegative() || trashTtl.isZero()) {
            throw new IllegalArgumentException("video.cleaner.trash-ttl must be positive");
        }
        if (!lock.equals("local") && !lock.equals("redis")) {
            throw new IllegalArgumentException("video.cleaner.lock must be 'local' or 'redis' (got " + lock + ")");
        }
    }
}
