package com.example.video_orchestrator.repository;

import com.example.video_orchestrator.model.VideoJob;
import com.example.video_orchestrator.model.VideoJobDetails;
import com.example.video_orchestrator.model.VideoJobStatus;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface VideoJobRepository {
    void upsert(String filename, String status);
    void markProcessing(long id);
    void markDone(long id);
    void markRetry(long id, int delaySeconds);
    void markFailed(long id);
    void resetStuckJobs();
    List<VideoJob> lockAndMarkProcessing(int limit);

    /** Crée toujours un nouveau job PENDING (plusieurs uploads peuvent avoir le même nom de fichier). */
    VideoJob create(String filename);

    Optional<VideoJobDetails> findById(long id);

    boolean exists(long id);

    /** Passe le job en DONE s'il ne l'est pas déjà. Renvoie true si le statut a changé (idempotent). */
    boolean markDoneOnce(long id);

    /** Passe en FAILED les jobs PENDING créés il y a plus de {@code timeout} ; renvoie leurs ids. */
    List<Long> failStalePending(Duration timeout);

    Map<VideoJobStatus, Long> countByStatus();
}
