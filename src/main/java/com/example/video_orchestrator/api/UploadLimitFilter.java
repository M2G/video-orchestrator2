package com.example.video_orchestrator.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;

/**
 * Limite le nombre d'uploads simultanés (POST /jobs). Placé en filtre, avant la lecture du corps :
 * un contrôleur ne serait appelé qu'une fois le fichier entièrement reçu, donc trop tard pour
 * protéger le disque. Au-delà de la limite : 429 avec Retry-After.
 */
@Component
public class UploadLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(UploadLimitFilter.class);

    private final Semaphore permits;

    public UploadLimitFilter(@Value("${video.max-concurrent-uploads:4}") int maxConcurrentUploads) {
        if (maxConcurrentUploads < 1) {
            throw new IllegalArgumentException("video.max-concurrent-uploads must be >= 1");
        }
        this.permits = new Semaphore(maxConcurrentUploads);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !("POST".equals(request.getMethod()) && "/jobs".equals(request.getRequestURI()));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!permits.tryAcquire()) {
            log.warn("event=upload_rejected reason=too_many_concurrent_uploads");
            response.setStatus(429);
            response.setHeader("Retry-After", "5");
            response.setContentType("application/json");
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"error\":\"too many concurrent uploads\"}");
            return;
        }
        try {
            chain.doFilter(request, response);
        } finally {
            permits.release();
        }
    }
}
