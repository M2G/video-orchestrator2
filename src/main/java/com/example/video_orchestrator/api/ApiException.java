package com.example.video_orchestrator.api;

import org.springframework.http.HttpStatus;

/** Erreur métier renvoyée telle quelle au client : {"error": "..."} avec le statut HTTP voulu. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
