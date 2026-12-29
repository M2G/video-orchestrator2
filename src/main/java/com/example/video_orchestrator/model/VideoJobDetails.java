package com.example.video_orchestrator.model;

// Vue d'un job pour l'API (avec son statut)
public record VideoJobDetails(long id, String filename, VideoJobStatus status) {
}
