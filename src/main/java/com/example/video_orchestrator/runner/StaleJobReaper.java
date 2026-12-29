package com.example.video_orchestrator.runner;

import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.repository.VideoJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Évite qu'un job dont le traitement a planté reste PENDING pour toujours : il passe en FAILED. */
@Component
public class StaleJobReaper {

    private static final Logger log = LoggerFactory.getLogger(StaleJobReaper.class);

    private final VideoJobRepository repository;
    private final VideoProperties props;

    public StaleJobReaper(VideoJobRepository repository, VideoProperties props) {
        this.repository = repository;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${video.reaper.interval-ms:60000}")
    public void run() {
        try {
            for (long id : repository.failStalePending(props.pendingTimeout())) {
                log.warn("event=job_timed_out jobId={}", id);
            }
        } catch (RuntimeException e) {
            log.error("event=reaper_failed error={}", e.toString());
        }
    }
}
