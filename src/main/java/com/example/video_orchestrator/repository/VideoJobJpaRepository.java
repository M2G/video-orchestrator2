package com.example.video_orchestrator.repository;

import com.example.video_orchestrator.model.VideoJobEntity;
import com.example.video_orchestrator.model.VideoJobStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface VideoJobJpaRepository extends JpaRepository<VideoJobEntity, Long> {

    @Query("select e.id from VideoJobEntity e where e.status in :statuses order by e.id")
    List<Long> findIdsByStatusIn(@Param("statuses") Collection<VideoJobStatus> statuses);

    List<VideoJobEntity> findByStatusAndUpdatedAtBefore(
            VideoJobStatus status, LocalDateTime before);

    List<VideoJobEntity> findByStatusAndCreatedAtBefore(
            VideoJobStatus status, LocalDateTime before);

    List<VideoJobEntity> findByStatusAndUpdatedAtBeforeOrderByUpdatedAtAsc(
            VideoJobStatus status, LocalDateTime before, Pageable page);

    long countByStatusAndUpdatedAtBefore(VideoJobStatus status, LocalDateTime before);

    @Modifying
    @Query("delete from VideoJobEntity e where e.id = :id and e.status = :status")
    int purgeByIdAndStatus(@Param("id") long id, @Param("status") VideoJobStatus status);

    @Query("select e.status as status, count(e) as total from VideoJobEntity e group by e.status")
    List<StatusCount> countByStatus();

    interface StatusCount {
        VideoJobStatus getStatus();

        long getTotal();
    }
}
