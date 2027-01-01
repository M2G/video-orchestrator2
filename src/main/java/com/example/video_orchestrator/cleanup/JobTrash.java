package com.example.video_orchestrator.cleanup;

import com.example.video_orchestrator.config.CleanerProperties;
import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.CleanerMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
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
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Corbeille du cleaner : les fichiers d'un job y sont déplacés avant la suppression en base,
 * puis supprimés définitivement au bout de trashTtl. Ne suit jamais un lien symbolique.
 */
@Component
@ConditionalOnProperty(name = "video.cleaner.enabled", havingValue = "true", matchIfMissing = true)
class JobTrash {

    private static final Logger log = LoggerFactory.getLogger(JobTrash.class);

    static final String TRASH_DIR = ".trash";
    private static final Pattern TRASH_ENTRY = Pattern.compile("^(\\d+)-(\\d+)$");
    // corbeille des MP4 d'origine : l'extension .del évite qu'ils soient repris par video_segmenter
    private static final Pattern UPLOAD_TRASH_ENTRY = Pattern.compile("^(\\d+)-(\\d+)\\.mp4\\.del$");

    private final VideoProperties video;
    private final CleanerProperties props;
    private final CleanerMetrics metrics;
    private final Clock clock;

    @Autowired
    JobTrash(VideoProperties video, CleanerProperties props, CleanerMetrics metrics) {
        this(video, props, metrics, Clock.systemUTC());
    }

    JobTrash(VideoProperties video, CleanerProperties props, CleanerMetrics metrics, Clock clock) {
        this.video = video;
        this.props = props;
        this.metrics = metrics;
        this.clock = clock;
    }

    /** Déplace le répertoire HLS du job vers streams/.trash/{id}-{ns} ; absent : rien à faire. */
    void moveStreams(long id) throws IOException {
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
    void moveUpload(long id) throws IOException {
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
    void purgeExpired() {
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
