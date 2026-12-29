package com.example.video_orchestrator.storage;

import com.example.video_orchestrator.config.VideoProperties;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;

/**
 * Crée les dossiers au démarrage (avant que le serveur web accepte une requête),
 * une seule fois : plus de mkdir à chaque upload.
 * Le sous-dossier .tmp reçoit les fichiers temporaires de Tomcat : sur le même
 * système de fichiers que uploadDir, le déplacement final est un simple renommage.
 */
@Component
public class StorageInitializer {

    public StorageInitializer(VideoProperties props) throws IOException {
        Files.createDirectories(props.uploadDir().resolve(".tmp"));
        Files.createDirectories(props.streamsDir());
    }
}
