package com.example.video_orchestrator.repository;

import com.example.video_orchestrator.model.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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

    private static final int MAX_RETRY = 5;
    private final VideoJobJpaRepository jpa;

    public JpaVideoJobRepository(VideoJobJpaRepository jpa) {
        this.jpa = jpa;
    }

    @Override
    public void upsert(String filename, String status) {
        var target = VideoJobStatus.valueOf(status);
        jpa.findFirstByFilenameOrderByIdDesc(filename).ifPresentOrElse(
                job -> job.setStatus(target),
                () -> jpa.save(new VideoJobEntity(filename, target)));
    }

    @Override
    public void markProcessing(long id) { load(id).setStatus(VideoJobStatus.PROCESSING); }

    @Override
    public void markDone(long id) { load(id).setStatus(VideoJobStatus.DONE); }

    @Override
    public void markFailed(long id) { load(id).setStatus(VideoJobStatus.FAILED); }

    @Override
    public void markRetry(long id, int delaySeconds) {
        var job = load(id);
        job.setRetryCount(job.getRetryCount() + 1);
        job.setNextRetryAt(LocalDateTime.now().plusSeconds(delaySeconds));
        job.setStatus(VideoJobStatus.PENDING);
    }

    @Override
    public void resetStuckJobs() {
        jpa.findByStatusAndUpdatedAtBefore(
                        VideoJobStatus.PROCESSING, LocalDateTime.now().minusMinutes(10))
                .forEach(job -> job.setStatus(VideoJobStatus.PENDING));
    }

    @Override
    public List<VideoJob> lockAndMarkProcessing(int limit) {
        var jobs = jpa.findByStatusAndRetryCountLessThanAndNextRetryAtLessThanEqual(
                VideoJobStatus.PENDING, MAX_RETRY, LocalDateTime.now(),
                PageRequest.of(0, limit, Sort.by("createdAt")));

        jobs.forEach(job -> job.setStatus(VideoJobStatus.PROCESSING));

        return jobs.stream()
                .map(j -> new VideoJob(j.getId(), j.getFilename(), j.getRetryCount()))
                .toList();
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

    private VideoJobEntity load(long id) {
        return jpa.findById(id).orElseThrow();
    }
}