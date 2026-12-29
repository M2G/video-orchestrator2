package com.example.video_orchestrator.runner;

import com.example.video_orchestrator.services.OrchestratorService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Désactivé par défaut : dans le flux principal, video_segmenter traite les fichiers et
 * le StreamsWatcher passe les jobs en DONE. Activer avec video.orchestrator.enabled=true
 * pour utiliser l'ancien mode (file de jobs + JobHandler + retries).
 */
@Component
@ConditionalOnProperty(name = "video.orchestrator.enabled", havingValue = "true")
public class OrchestratorRunner {
    // Service principal
    private final OrchestratorService orchestrator;

    public OrchestratorRunner(OrchestratorService orchestrator) {
        this.orchestrator = orchestrator;
    }
    // Scheduler principal
    @Scheduled(fixedDelay = 1000)
    public void tick() {
        orchestrator.runOnce();
    }
}




