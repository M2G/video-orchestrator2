package com.example.video_orchestrator.api;

import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.JobMetrics;
import com.example.video_orchestrator.model.VideoJob;
import com.example.video_orchestrator.model.VideoJobDetails;
import com.example.video_orchestrator.model.VideoJobStatus;
import com.example.video_orchestrator.repository.VideoJobRepository;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * API identique à la version Go :
 * POST /jobs, GET /jobs/{id}, GET /jobs/{id}/download, GET /streams/video/{id}/{filename}.
 */
@RestController
public class JobController {

    private static final Logger log = LoggerFactory.getLogger(JobController.class);

    // nom de fichier servi : lettres, chiffres, point, tiret, underscore (jamais de "/" ni de "..")
    private static final Pattern SAFE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private final VideoJobRepository repository;
    private final VideoProperties props;
    private final JobMetrics metrics;

    public JobController(VideoJobRepository repository, VideoProperties props, JobMetrics metrics) {
        this.repository = repository;
        this.props = props;
        this.metrics = metrics;
    }

    @GetMapping("/test")
    public ResponseEntity<Void> test() {
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML).build();
    }

    @PostMapping("/jobs")
    public ResponseEntity<Map<String, Object>> upload(@RequestParam("file") MultipartFile file) throws IOException {
        String originalFilename = file.getOriginalFilename();
        if (originalFilename == null || !originalFilename.endsWith(".mp4")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "only MP4 files are accepted");
        }
        // le nom ne prouve rien : on contrôle la signature "ftyp" (octets 4 à 7 d'un MP4)
        if (!looksLikeMp4(file)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "file is not a valid MP4");
        }

        // fichier temporaire : le préfixe "." et l'extension .part empêchent video_segmenter de le prendre
        Path temp = props.uploadDir().resolve(".tmp-" + System.nanoTime() + ".part");
        try {
            // transferTo(File) déplace le fichier temporaire de Tomcat (même système de fichiers : renommage)
            file.transferTo(temp.toFile());

            // le job donne l'ID dont on a besoin pour nommer le fichier final
            VideoJob job = repository.create(originalFilename);

            // renommage atomique : video_segmenter ne voit jamais un fichier à moitié écrit
            Path finalPath = props.uploadDir().resolve(job.id() + ".mp4");
            Files.move(temp, finalPath, StandardCopyOption.ATOMIC_MOVE);

            metrics.jobCreated();
            log.info("event=job_created jobId={}", job.id());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("job_id", job.id(), "filename", job.filename()));
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(temp);
            throw e;
        }
    }

    @GetMapping("/jobs/{id}")
    public Map<String, Object> getJob(@PathVariable("id") long id) {
        VideoJobDetails job = find(id);
        return Map.of("job_id", job.id(), "filename", job.filename(), "status", job.status().name());
    }

    /**
     * Zip du contenu produit (playlist .m3u8 + segments .ts) d'un job terminé.
     * Écrit en flux, sans fichier temporaire ni compression (les .ts sont déjà compressés).
     * Méthode synchrone : pas de timeout asynchrone de Spring MVC sur les gros téléchargements.
     */
    @GetMapping("/jobs/{id}/download")
    public void download(@PathVariable("id") long id, HttpServletResponse response) throws IOException {
        VideoJobDetails job = find(id);
        if (job.status() != VideoJobStatus.DONE) {
            throw new ApiException(HttpStatus.CONFLICT, "job not done");
        }

        Path dir = props.streamsDir().resolve(Long.toString(id));
        if (!Files.isDirectory(dir)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "no content for this job");
        }

        List<Path> files;
        try (Stream<Path> entries = Files.list(dir)) {
            files = entries
                    .filter(Files::isRegularFile)
                    .filter(p -> isServable(p.getFileName().toString()))
                    .sorted()
                    .toList();
        }

        String name = job.filename().replaceFirst("\\.mp4$", "") + ".zip";
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString());

        try (ZipOutputStream zip = new ZipOutputStream(response.getOutputStream())) {
            zip.setLevel(Deflater.NO_COMPRESSION);
            for (Path file : files) {
                zip.putNextEntry(new ZipEntry(file.getFileName().toString()));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        } catch (IOException e) {
            // en général le client a fermé la connexion
            log.warn("event=zip_failed jobId={} error={}", id, e.toString());
            throw e;
        }
    }

    @GetMapping("/streams/video/{id}/{filename}")
    public ResponseEntity<Resource> stream(@PathVariable("id") long id, @PathVariable("filename") String filename) {
        String contentType;
        if (filename.endsWith(".m3u8")) {
            contentType = "application/vnd.apple.mpegurl";
        } else if (filename.endsWith(".ts")) {
            contentType = "video/mp2t";
        } else {
            throw new ApiException(HttpStatus.FORBIDDEN, "file type not allowed");
        }

        if (!SAFE_NAME.matcher(filename).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "invalid filename");
        }

        Path dir = props.streamsDir().resolve(Long.toString(id)).normalize();
        Path file = dir.resolve(filename).normalize();
        if (!file.startsWith(props.streamsDir()) || !Files.isRegularFile(file)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "file not found");
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic())
                .body(new FileSystemResource(file));
    }

    private static boolean looksLikeMp4(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            byte[] head = in.readNBytes(12);
            return head.length == 12
                    && head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p';
        } catch (IOException e) {
            return false;
        }
    }

    private VideoJobDetails find(long id) {
        return repository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "job not found"));
    }

    // mêmes types que ceux servis par stream()
    private static boolean isServable(String name) {
        return name.endsWith(".m3u8") || name.endsWith(".ts");
    }
}
