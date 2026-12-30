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

/**
 * Passe en DONE les jobs dont video_segmenter a écrit la playlist streams/{id}/*.m3u8
 * (écrite en dernier). Ne regarde que les dossiers des jobs encore en attente : le coût d'un
 * passage ne dépend pas du nombre de vidéos déjà terminées.
 */
@Component
public class StreamsWatcher {

    private static final Logger log = LoggerFactory.getLogger(StreamsWatcher.class);

    private final VideoJobRepository repository;
    private final VideoProperties props;
    private final JobMetrics metrics;

    public StreamsWatcher(VideoJobRepository repository, VideoProperties props, JobMetrics metrics) {
        this.repository = repository;
        this.props = props;
        this.metrics = metrics;
    }

    @Scheduled(fixedDelayString = "${video.watcher.interval-ms:2000}")
    public void scan() {
        java.util.List<Long> active;
        try {
            active = repository.findActiveIds();
        } catch (RuntimeException e) {
            log.error("event=watcher_scan_failed error={}", e.toString());
            return;
        }

        for (long id : active) {
            handle(id);
        }
    }

    private void handle(long id) {
        if (!hasPlaylist(props.streamsDir().resolve(Long.toString(id)))) {
            return;
        }
        try {
            if (repository.markDoneOnce(id)) {
                metrics.jobCompleted();
                log.info("event=job_complete jobId={}", id);
            }
        } catch (RuntimeException e) {
            // le job reste actif : nouvel essai au prochain passage
            log.error("event=mark_done_failed jobId={} error={}", id, e.toString());
        }
    }

    private static boolean hasPlaylist(Path dir) {
        try (DirectoryStream<Path> playlists = Files.newDirectoryStream(dir, "*.m3u8")) {
            return playlists.iterator().hasNext();
        } catch (NoSuchFileException e) {
            return false; // pas encore traité par video_segmenter
        } catch (IOException e) {
            log.error("event=watcher_dir_failed dir={} error={}", dir, e.toString());
            return false;
        }
    }
}
