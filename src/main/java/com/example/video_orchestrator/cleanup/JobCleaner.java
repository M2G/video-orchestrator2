package com.example.video_orchestrator.cleanup;

import com.example.video_orchestrator.config.CleanerProperties;
import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.CleanerMetrics;
import com.example.video_orchestrator.repository.VideoJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Purge les anciens jobs DONE (répertoire HLS et MP4 d'origine). Mêmes protections que la version Go :
 * mode simulation par défaut, corbeille avant suppression définitive, plafond par passage,
 * arrêt si trop de jobs sont éligibles, jamais de lien symbolique suivi, verrou (Redis).
 * Les fichiers sont déplacés d'abord, la ligne en base supprimée ensuite : si le processus
 * s'arrête entre les deux, le job reste DONE et sera repris au passage suivant.
 */
@Component
@ConditionalOnProperty(name = "video.cleaner.enabled", havingValue = "true", matchIfMissing = true)
public class JobCleaner {

    private static final Logger log = LoggerFactory.getLogger(JobCleaner.class);

    static final String LOCK_KEY = "lock:cleanup";
    static final String TRASH_DIR = ".trash";
    // le garde-fou sur la proportion de jobs ne s'applique qu'à partir de ce nombre de jobs
    static final long MIN_JOBS_FOR_GUARD = 20;
    private static final Pattern TRASH_ENTRY = Pattern.compile("^(\\d+)-(\\d+)$");
    // corbeille des MP4 d'origine : l'extension .del évite qu'ils soient repris par video_segmenter
    private static final Pattern UPLOAD_TRASH_ENTRY = Pattern.compile("^(\\d+)-(\\d+)\\.mp4\\.del$");

    private final VideoJobRepository repository;
    private final CleanerProperties props;
    private final VideoProperties video;
    private final CleanupLock lock;
    private final CleanerMetrics metrics;
    private final Clock clock;

    @Autowired
    public JobCleaner(VideoJobRepository repository, CleanerProperties props, VideoProperties video,
                      CleanupLock lock, CleanerMetrics metrics) {
        this(repository, props, video, lock, metrics, Clock.systemUTC());
    }

    JobCleaner(VideoJobRepository repository, CleanerProperties props, VideoProperties video,
               CleanupLock lock, CleanerMetrics metrics, Clock clock) {
        this.repository = repository;
        this.props = props;
        this.video = video;
        this.lock = lock;
        this.metrics = metrics;
        this.clock = clock;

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
            purge();
        } catch (RuntimeException e) {
            metrics.error();
            log.error("event=cleanup_failed", e);
        }
    }

    private void purge() {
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

        purgeTrash();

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
            moveToTrash(id);
            moveUploadToTrash(id);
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

    private void moveToTrash(long id) throws IOException {
        Path src = video.streamsDir().resolve(Long.toString(id));

        if (!Files.exists(src, LinkOption.NOFOLLOW_LINKS)) {
            return; // rien à déplacer
        }
        BasicFileAttributes attrs = Files.readAttributes(src, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        // ni lien symbolique, ni fichier : on ne touche qu'à un vrai répertoire
        if (attrs.isSymbolicLink() || !attrs.isDirectory()) {
            throw new IOException(src + " is not a regular directory");
        }

        Path trash = video.streamsDir().resolve(TRASH_DIR);
        Files.createDirectories(trash);
        Path dst = trash.resolve(id + "-" + nowNanos());
        Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE); // même système de fichiers : instantané
    }

    /** Où peut se trouver le MP4 d'origine : video_segmenter le range dans "done" une fois traité. */
    private static final List<String> UPLOAD_SUBDIRS = List.of("", "done");

    /** Déplace le MP4 d'origine vers uploads/.trash/{id}-{ns}.mp4.del ; absent : rien à faire. */
    private void moveUploadToTrash(long id) throws IOException {
        int i = 0;
        for (String sub : UPLOAD_SUBDIRS) {
            Path src = video.uploadDir().resolve(sub).resolve(id + ".mp4");
            if (!Files.exists(src, LinkOption.NOFOLLOW_LINKS)) {
                continue;
            }
            BasicFileAttributes attrs = Files.readAttributes(src, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            // ni lien symbolique, ni répertoire : on ne touche qu'à un vrai fichier
            if (!attrs.isRegularFile()) {
                throw new IOException(src + " is not a regular file");
            }

            Path trash = video.uploadDir().resolve(TRASH_DIR);
            Files.createDirectories(trash);
            // "+ i" : deux originaux du même job ne doivent pas écraser le même nom
            Files.move(src, trash.resolve(id + "-" + (nowNanos() + i++) + ".mp4.del"), StandardCopyOption.ATOMIC_MOVE);
        }
    }

    /** Supprime définitivement les entrées des corbeilles (flux et uploads) plus vieilles que trashTtl. */
    private void purgeTrash() {
        purgeTrashDir(video.streamsDir().resolve(TRASH_DIR), TRASH_ENTRY, true);
        purgeTrashDir(video.uploadDir().resolve(TRASH_DIR), UPLOAD_TRASH_ENTRY, false);
    }

    private void purgeTrashDir(Path trash, Pattern valid, boolean directories) {
        if (!Files.isDirectory(trash, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }

        try (DirectoryStream<Path> entries = Files.newDirectoryStream(trash)) {
            for (Path entry : entries) {
                if (isExpiredTrashEntry(entry, valid, directories)) {
                    deleteTrashEntry(entry);
                }
            }
        } catch (IOException e) {
            log.warn("event=cleanup_trash_read_failed error={}", e.toString());
        }
    }

    /** Entrée valide (nom attendu, bon type, jamais un lien symbolique) plus vieille que trashTtl. */
    private boolean isExpiredTrashEntry(Path entry, Pattern valid, boolean directories) {
        var matcher = valid.matcher(entry.getFileName().toString());
        if (!matcher.matches() || Files.isSymbolicLink(entry)
                || Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS) != directories) {
            return false;
        }
        long nanos;
        try {
            nanos = Long.parseLong(matcher.group(2));
        } catch (NumberFormatException e) {
            return false;
        }
        Instant trashedAt = Instant.ofEpochSecond(nanos / 1_000_000_000L, nanos % 1_000_000_000L);
        return !clock.instant().isBefore(trashedAt.plus(props.trashTtl()));
    }

    private void deleteTrashEntry(Path entry) {
        try {
            FileSystemUtils.deleteRecursively(entry); // ne suit pas les liens symboliques
        } catch (IOException e) {
            metrics.error();
            log.warn("event=cleanup_trash_remove_failed path={} error={}", entry, e.toString());
        }
    }

    private long nowNanos() {
        Instant now = clock.instant();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }
}
