package com.example.video_orchestrator.api;

import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.JobMetrics;
import com.example.video_orchestrator.model.VideoJob;
import com.example.video_orchestrator.model.VideoJobDetails;
import com.example.video_orchestrator.model.VideoJobStatus;
import com.example.video_orchestrator.repository.VideoJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class JobControllerTest {

    @Mock VideoJobRepository repository;
    @Mock JobMetrics metrics;
    @TempDir Path tmp;

    Path uploads;
    Path streams;
    MockMvc mvc;

    @BeforeEach
    void setup() throws IOException {
        uploads = Files.createDirectories(tmp.resolve("uploads"));
        streams = Files.createDirectories(tmp.resolve("streams"));
        var props = new VideoProperties(uploads, streams, Duration.ofHours(1));
        mvc = MockMvcBuilders
                .standaloneSetup(new JobController(repository, props, metrics))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    // 4 octets de taille + "ftyp" + "isom" : le début d'un vrai MP4
    private static final byte[] MP4 = {0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 0, 0};

    private static VideoJobDetails details(long id, VideoJobStatus status) {
        return new VideoJobDetails(id, "clip.mp4", status);
    }

    // ---------- upload

    @Test
    void uploadRejectsFileThatIsNotAnMp4EvenWithMp4Name() throws Exception {
        var file = new MockMultipartFile("file", "clip.mp4", "video/mp4", "not a video at all".getBytes());

        mvc.perform(multipart("/jobs").file(file)).andExpect(status().isBadRequest());

        verifyNoInteractions(repository);
    }

    @Test
    void uploadCreatesJobAndNamesFileWithItsId() throws Exception {
        when(repository.create("clip.mp4")).thenReturn(new VideoJob(7, "clip.mp4", 0));
        var file = new MockMultipartFile("file", "clip.mp4", "video/mp4", MP4);

        MvcResult result = mvc.perform(multipart("/jobs").file(file))
                .andExpect(status().isCreated())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertTrue(body.contains("\"job_id\":7"), body);
        assertTrue(body.contains("\"filename\":\"clip.mp4\""), body);
        assertTrue(Files.exists(uploads.resolve("7.mp4")));
        verify(metrics).jobCreated();

        // aucun fichier temporaire ne doit rester dans le dossier surveillé
        try (Stream<Path> files = Files.list(uploads)) {
            List<String> names = files.map(p -> p.getFileName().toString()).toList();
            assertTrue(names.stream().noneMatch(n -> n.startsWith(".tmp-")), names.toString());
        }
    }

    @Test
    void uploadRejectsNonMp4WithoutTouchingTheDatabase() throws Exception {
        var file = new MockMultipartFile("file", "notes.txt", "text/plain", "x".getBytes());

        mvc.perform(multipart("/jobs").file(file)).andExpect(status().isBadRequest());

        verifyNoInteractions(repository);
        verify(metrics, never()).jobCreated();
    }

    @Test
    void uploadWithoutFilePartReturns400() throws Exception {
        mvc.perform(multipart("/jobs")).andExpect(status().isBadRequest());
    }

    @Test
    void uploadCleansTemporaryFileWhenJobCreationFails() throws Exception {
        when(repository.create("clip.mp4")).thenThrow(new IllegalStateException("db down"));
        var file = new MockMultipartFile("file", "clip.mp4", "video/mp4", MP4);

        mvc.perform(multipart("/jobs").file(file)).andExpect(status().isInternalServerError());

        try (Stream<Path> files = Files.list(uploads)) {
            assertEquals(0, files.count());
        }
    }

    // ---------- GET /jobs/{id}

    @Test
    void getJobReturnsStatus() throws Exception {
        when(repository.findById(3)).thenReturn(Optional.of(details(3, VideoJobStatus.PENDING)));

        String body = mvc.perform(get("/jobs/3")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertTrue(body.contains("\"status\":\"PENDING\""), body);
        assertTrue(body.contains("\"job_id\":3"), body);
    }

    @Test
    void getUnknownJobReturns404() throws Exception {
        when(repository.findById(99)).thenReturn(Optional.empty());

        mvc.perform(get("/jobs/99")).andExpect(status().isNotFound());
    }

    @Test
    void getJobWithInvalidIdReturns400() throws Exception {
        mvc.perform(get("/jobs/abc")).andExpect(status().isBadRequest());
    }

    @Test
    void databaseErrorReturns500NotFound() throws Exception {
        when(repository.findById(5)).thenThrow(new IllegalStateException("connection refused"));

        mvc.perform(get("/jobs/5")).andExpect(status().isInternalServerError());
    }

    // ---------- download

    @Test
    void downloadBeforeDoneReturns409() throws Exception {
        when(repository.findById(5)).thenReturn(Optional.of(details(5, VideoJobStatus.PENDING)));

        mvc.perform(get("/jobs/5/download")).andExpect(status().isConflict());
    }

    @Test
    void downloadWithoutContentReturns404() throws Exception {
        when(repository.findById(5)).thenReturn(Optional.of(details(5, VideoJobStatus.DONE)));

        mvc.perform(get("/jobs/5/download")).andExpect(status().isNotFound());
    }

    @Test
    void downloadReturnsZipWithPlaylistAndSegmentsOnly() throws Exception {
        when(repository.findById(5)).thenReturn(Optional.of(details(5, VideoJobStatus.DONE)));
        Path dir = Files.createDirectories(streams.resolve("5"));
        Files.writeString(dir.resolve("5.m3u8"), "#EXTM3U");
        Files.writeString(dir.resolve("seg0.ts"), "ts-data");
        Files.writeString(dir.resolve("notes.txt"), "ignored");

        MvcResult result = mvc.perform(get("/jobs/5/download")).andExpect(status().isOk()).andReturn();

        assertEquals("application/zip", result.getResponse().getContentType());
        List<String> names = new ArrayList<>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(result.getResponse().getContentAsByteArray()))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                names.add(e.getName());
            }
        }
        assertEquals(List.of("5.m3u8", "seg0.ts"), names);
    }

    // ---------- HLS

    @Test
    void streamServesPlaylistWithHlsContentType() throws Exception {
        Path dir = Files.createDirectories(streams.resolve("1"));
        Files.writeString(dir.resolve("index.m3u8"), "#EXTM3U");

        MvcResult result = mvc.perform(get("/streams/video/1/index.m3u8")).andExpect(status().isOk()).andReturn();

        assertEquals("application/vnd.apple.mpegurl", result.getResponse().getContentType());
        assertEquals("#EXTM3U", result.getResponse().getContentAsString());
    }

    @Test
    void streamRejectsOtherFileTypes() throws Exception {
        mvc.perform(get("/streams/video/1/secret.txt")).andExpect(status().isForbidden());
    }

    @Test
    void streamMissingFileReturns404() throws Exception {
        mvc.perform(get("/streams/video/1/missing.ts")).andExpect(status().isNotFound());
    }
}
