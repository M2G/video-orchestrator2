package com.example.video_orchestrator.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.file.Path;
import java.time.Duration;

/**
 * Configuration "video.*".
 *
 * @param uploadDir      dossier où l'API dépose les MP4 ({id}.mp4), surveillé par video_segmenter
 * @param streamsDir     dossier où video_segmenter écrit les playlists .m3u8 et les segments .ts
 * @param pendingTimeout durée au-delà de laquelle un job resté PENDING passe en FAILED
 */
@ConfigurationProperties(prefix = "video")
public record VideoProperties(
        Path uploadDir,
        Path streamsDir,
        @DefaultValue("1h") Duration pendingTimeout
) {
    public VideoProperties {
        uploadDir = uploadDir.toAbsolutePath().normalize();
        streamsDir = streamsDir.toAbsolutePath().normalize();
    }
}
