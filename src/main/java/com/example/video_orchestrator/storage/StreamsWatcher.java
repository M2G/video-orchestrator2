package com.example.video_orchestrator.storage;

import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.JobMetrics;
import com.example.video_orchestrator.repository.VideoJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Détecte les fichiers streams/{id}/*.m3u8 (écrits en dernier par video_segmenter)
 * et passe le job correspondant en DONE. Un seul thread, traitement séquentiel.
 */
@Component
public class StreamsWatcher {

    private static final Logger log = LoggerFactory.getLogger(StreamsWatcher.class);

    private final VideoJobRepository repository;
    private final VideoProperties props;
    private final JobMetrics metrics;

    // fichiers déjà traités ; purgé des fichiers disparus à chaque scan (ne grossit pas indéfiniment)
    private final Set<Path> seen = new HashSet<>();

    public StreamsWatcher(VideoJobRepository repository, VideoProperties props, JobMetrics metrics) {
        this.repository = repository;
        this.props = props;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${video.watcher.interval-ms:2000}")
    public synchronized void scan() {
        Set<Path> current = new HashSet<>();

        try (DirectoryStream<Path> dirs = Files.newDirectoryStream(props.streamsDir())) {
            for (Path dir : dirs) {
                if (!Files.isDirectory(dir)) {
                    continue;
                }
                try (DirectoryStream<Path> playlists = Files.newDirectoryStream(dir, "*.m3u8")) {
                    for (Path playlist : playlists) {
                        current.add(playlist);
                        handle(playlist);
                    }
                }
            }
        } catch (NoSuchFileException e) {
            return; // dossier pas encore créé
        } catch (IOException e) {
            log.error("event=watcher_scan_failed error={}", e.toString());
            return;
        }

        seen.retainAll(current);
    }

    private void handle(Path playlist) {
        if (!seen.add(playlist)) {
            return;
        }

        long id;
        try {
            id = Long.parseLong(playlist.getParent().getFileName().toString());
        } catch (NumberFormatException e) {
            log.warn("event=invalid_video_id dir={}", playlist.getParent());
            return;
        }

        try {
            if (!repository.exists(id)) {
                log.warn("event=job_not_found jobId={}", id);
                return;
            }
            if (repository.markDoneOnce(id)) {
                metrics.jobCompleted();
                log.info("event=job_complete jobId={}", id);
            }
        } catch (RuntimeException e) {
            log.error("event=mark_done_failed jobId={} error={}", id, e.toString());
            seen.remove(playlist); // retry au prochain scan
        }
    }
}
