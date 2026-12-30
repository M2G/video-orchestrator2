package com.example.video_orchestrator.repository;

import com.example.video_orchestrator.model.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
@Transactional
public class JpaVideoJobRepository implements VideoJobRepository {

    private final VideoJobJpaRepository jpa;

    public JpaVideoJobRepository(VideoJobJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public void resetStuckJobs() {
        jpa.findByStatusAndUpdatedAtBefore(
                        VideoJobStatus.PROCESSING, LocalDateTime.now().minusMinutes(10))
                .forEach(job -> job.setStatus(VideoJobStatus.PENDING));
    }

    @Override
    public VideoJob create(String filename) {
        var saved = jpa.save(new VideoJobEntity(filename, VideoJobStatus.PENDING));
        return new VideoJob(saved.getId(), saved.getFilename(), saved.getRetryCount());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<VideoJobDetails> findById(long id) {
        return jpa.findById(id)
                .map(j -> new VideoJobDetails(j.getId(), j.getFilename(), j.getStatus()));
    }

    @Override
    @Transactional(readOnly = true)
    public boolean exists(long id) {
        return jpa.existsById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findActiveIds() {
        return jpa.findIdsByStatusIn(List.of(VideoJobStatus.PENDING, VideoJobStatus.PROCESSING));
    }

    @Override
    public boolean markDoneOnce(long id) {
        var job = load(id);
        if (job.getStatus() == VideoJobStatus.DONE) {
            return false;
        }
        job.setStatus(VideoJobStatus.DONE);
        return true;
    }

    @Override
    public List<Long> failStalePending(Duration timeout) {
        var stale = jpa.findByStatusAndCreatedAtBefore(
                VideoJobStatus.PENDING, LocalDateTime.now().minus(timeout));
        stale.forEach(job -> job.setStatus(VideoJobStatus.FAILED));
        return stale.stream().map(VideoJobEntity::getId).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<VideoJobStatus, Long> countByStatus() {
        Map<VideoJobStatus, Long> counts = new EnumMap<>(VideoJobStatus.class);
        for (var row : jpa.countByStatus()) {
            counts.put(row.getStatus(), row.getTotal());
        }
        return counts;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> findDoneOlderThan(Duration retention, int limit) {
        return jpa.findByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
                        VideoJobStatus.DONE, LocalDateTime.now().minus(retention), PageRequest.of(0, limit))
                .stream().map(VideoJobEntity::getId).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public long countDoneOlderThan(Duration retention) {
        return jpa.countByStatusAndUpdatedAtBefore(VideoJobStatus.DONE, LocalDateTime.now().minus(retention));
    }

    @Override
    public boolean deleteIfDone(long id) {
        return jpa.purgeByIdAndStatus(id, VideoJobStatus.DONE) > 0;
    }

    private VideoJobEntity load(long id) {
        return jpa.findById(id).orElseThrow();
    }
}