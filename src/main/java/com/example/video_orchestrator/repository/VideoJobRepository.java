package com.example.video_orchestrator.repository;

import com.example.video_orchestrator.model.VideoJob;
import com.example.video_orchestrator.model.VideoJobDetails;
import com.example.video_orchestrator.model.VideoJobStatus;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface VideoJobRepository {
    void resetStuckJobs();

    /** Crée toujours un nouveau job PENDING (plusieurs uploads peuvent avoir le même nom de fichier). */
    VideoJob create(String filename);

    Optional<VideoJobDetails> findById(long id);

    boolean exists(long id);

    /** Ids des jobs en attente de traitement (PENDING ou PROCESSING), du plus ancien au plus récent. */
    List<Long> findActiveIds();

    /** Passe le job en DONE s'il ne l'est pas déjà. Renvoie true si le statut a changé (idempotent). */
    boolean markDoneOnce(long id);

    /** Passe en FAILED les jobs PENDING créés il y a plus de {@code timeout} ; renvoie leurs ids. */
    List<Long> failStalePending(Duration timeout);

    Map<VideoJobStatus, Long> countByStatus();

    /** Ids des jobs DONE plus vieux que {@code retention}, du plus ancien au plus récent. */
    List<Long> findDoneOlderThan(Duration retention, int limit);

    long countDoneOlderThan(Duration retention);

    /** Supprime un job, uniquement s'il est DONE. Renvoie true si une ligne a été supprimée. */
    boolean deleteIfDone(long id);
}
