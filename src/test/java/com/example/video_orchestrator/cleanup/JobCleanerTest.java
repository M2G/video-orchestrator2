package com.example.video_orchestrator.cleanup;

import com.example.video_orchestrator.config.CleanerProperties;
import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.CleanerMetrics;
import com.example.video_orchestrator.model.VideoJobStatus;
import com.example.video_orchestrator.repository.VideoJobRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JobCleanerTest {

    @TempDir
    Path streams;

    @TempDir
    Path uploads;

    VideoJobRepository repo = mock(VideoJobRepository.class);
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    CleanerMetrics metrics = new CleanerMetrics(registry);
    Clock clock = Clock.fixed(Instant.parse("2027-01-10T12:00:00Z"), ZoneOffset.UTC);
    boolean lockHeld = false;
    int released = 0;

    CleanupLock lock = (key, ttl) -> {
        if (lockHeld) {
            return Optional.empty();
        }
        return Optional.of(() -> released++);
    };

    VideoProperties video;

    @BeforeEach
    void setUp() {
        video = new VideoProperties(uploads, streams, Duration.ofHours(1));
    }

    CleanerProperties props(boolean dryRun) {
        return new CleanerProperties(true, dryRun, Duration.ofDays(7), Duration.ofHours(1), 50, 0.5,
                Duration.ofHours(24), "local");
    }

    JobCleaner cleaner(CleanerProperties p) {
        JobTrash trash = new JobTrash(video, p, metrics, clock);
        return new JobCleaner(lock, new JobPurger(repo, p, trash, metrics), metrics, p);
    }

    void jobDirs(String... ids) throws IOException {
        for (String id : ids) {
            Path dir = Files.createDirectories(streams.resolve(id));
            Files.writeString(dir.resolve(id + ".m3u8"), "x");
        }
    }

    void db(long eligible, long total, Long... ids) {
        when(repo.countDoneOlderThan(any())).thenReturn(eligible);
        when(repo.countByStatus()).thenReturn(Map.of(VideoJobStatus.DONE, total));
        when(repo.findDoneOlderThan(any(), anyInt())).thenReturn(List.of(ids));
        when(repo.deleteIfDone(anyLong())).thenReturn(true);
    }

    double counter(String name) {
        var c = registry.find(name).counter();
        return c == null ? 0 : c.count();
    }

    @Test
    void dryRunChangesNothing() throws IOException {
        jobDirs("1", "2");
        db(2, 2, 1L, 2L);

        cleaner(props(true)).runOnce();

        verify(repo, never()).deleteIfDone(anyLong());
        assertTrue(Files.isDirectory(streams.resolve("1")));
        assertTrue(Files.isDirectory(streams.resolve("2")));
        assertFalse(Files.exists(streams.resolve(".trash")));
        assertEquals(2, counter("video.cleaner.would.delete"));
        assertEquals(1, released);
    }

    @Test
    void movesDirsToTrashAndDeletesJobs() throws IOException {
        jobDirs("1", "2", "3");
        db(2, 3, 1L, 2L);

        cleaner(props(false)).runOnce();

        verify(repo).deleteIfDone(1L);
        verify(repo).deleteIfDone(2L);
        assertFalse(Files.exists(streams.resolve("1")));
        assertFalse(Files.exists(streams.resolve("2")));
        assertTrue(Files.isDirectory(streams.resolve("3")));
        try (var trash = Files.list(streams.resolve(".trash"))) {
            assertEquals(2, trash.count());
        }
        assertEquals(2, counter("video.cleaner.deleted"));
    }

    @Test
    void skipsWhenLockHeld() {
        lockHeld = true;

        cleaner(props(false)).runOnce();

        verify(repo, never()).findDoneOlderThan(any(), anyInt());
        verify(repo, never()).deleteIfDone(anyLong());
    }

    @Test
    void doesNothingWhenLockCannotBeAcquired() {
        lock = (key, ttl) -> {
            throw new IllegalStateException("redis down");
        };

        cleaner(props(false)).runOnce();

        verify(repo, never()).deleteIfDone(anyLong());
        assertEquals(1, counter("video.cleaner.errors"));
    }

    @Test
    void blocksWhenTooManyJobsAreEligible() throws IOException {
        jobDirs("1");
        db(80, 100, 1L); // 80 % éligibles pour un ratio max de 50 %

        cleaner(props(false)).runOnce();

        verify(repo, never()).findDoneOlderThan(any(), anyInt());
        verify(repo, never()).deleteIfDone(anyLong());
        assertTrue(Files.isDirectory(streams.resolve("1")));
        assertEquals(1, counter("video.cleaner.blocked"));
    }

    @Test
    void guardIsIgnoredOnSmallDatabases() throws IOException {
        jobDirs("1");
        db(5, 5, 1L);

        cleaner(props(false)).runOnce();

        verify(repo).deleteIfDone(1L);
    }

    @Test
    void neverFollowsSymlinks() throws IOException {
        Path outside = Files.createTempDirectory("outside");
        Files.writeString(outside.resolve("precious.txt"), "x");
        try {
            Files.createSymbolicLink(streams.resolve("7"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            return; // liens symboliques indisponibles sur ce système
        }
        db(1, 1, 7L);

        cleaner(props(false)).runOnce();

        assertTrue(Files.exists(outside.resolve("precious.txt")));
        verify(repo, never()).deleteIfDone(anyLong());
        assertEquals(1, counter("video.cleaner.errors"));
    }

    @Test
    void purgesOnlyExpiredTrashEntries() throws IOException {
        Path trash = Files.createDirectories(streams.resolve(".trash"));
        long nowNanos = clock.instant().getEpochSecond() * 1_000_000_000L;
        Path expired = Files.createDirectories(trash.resolve("5-1"));
        Path fresh = Files.createDirectories(trash.resolve("6-" + nowNanos));
        Path foreign = Files.createDirectories(trash.resolve("keep-me"));
        db(0, 0);

        cleaner(props(false)).runOnce();

        assertFalse(Files.exists(expired), "expired entry must be removed");
        assertTrue(Files.exists(fresh), "recent entry must be kept");
        assertTrue(Files.exists(foreign), "unknown entries must never be removed");
    }

    @Test
    void respectsMaxPerRunWhenQuerying() {
        db(3, 3, 1L, 2L, 3L);
        var p = new CleanerProperties(true, false, Duration.ofDays(7), Duration.ofHours(1), 2, 0.5,
                Duration.ofHours(24), "local");

        cleaner(p).runOnce();

        verify(repo).findDoneOlderThan(Duration.ofDays(7), 2);
    }

    @Test
    void movesOriginalUploadToTrash() throws IOException {
        jobDirs("1", "2");
        Files.writeString(uploads.resolve("1.mp4"), "video");
        Files.writeString(uploads.resolve("2.mp4"), "video");
        db(1, 2, 1L);

        cleaner(props(false)).runOnce();

        assertFalse(Files.exists(uploads.resolve("1.mp4")));
        assertTrue(Files.exists(uploads.resolve("2.mp4")), "the original of another job must be kept");
        try (var trash = Files.list(uploads.resolve(".trash"))) {
            var names = trash.map(p -> p.getFileName().toString()).toList();
            assertEquals(1, names.size());
            assertTrue(names.get(0).endsWith(".mp4.del"));
        }
    }

    @Test
    void movesOriginalFromDoneSubdir() throws IOException {
        // video_segmenter range le MP4 traité dans uploads/done/
        Path done = Files.createDirectories(uploads.resolve("done"));
        Files.writeString(done.resolve("1.mp4"), "video");
        Files.writeString(done.resolve("2.mp4"), "video");
        db(1, 2, 1L);

        cleaner(props(false)).runOnce();

        assertFalse(Files.exists(done.resolve("1.mp4")));
        assertTrue(Files.exists(done.resolve("2.mp4")), "the original of another job must be kept");
        try (var trash = Files.list(uploads.resolve(".trash"))) {
            assertEquals(1, trash.count());
        }
    }

    @Test
    void missingOriginalUploadIsFine() throws IOException {
        jobDirs("1");
        db(1, 1, 1L);

        cleaner(props(false)).runOnce();

        verify(repo).deleteIfDone(1L);
    }

    @Test
    void dryRunKeepsOriginalUpload() throws IOException {
        Files.writeString(uploads.resolve("1.mp4"), "video");
        db(1, 1, 1L);

        cleaner(props(true)).runOnce();

        assertTrue(Files.exists(uploads.resolve("1.mp4")));
        assertFalse(Files.exists(uploads.resolve(".trash")));
    }

    @Test
    void neverFollowsUploadSymlink() throws IOException {
        Path outside = Files.createTempFile("precious", ".mp4");
        try {
            Files.createSymbolicLink(uploads.resolve("1.mp4"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            Files.deleteIfExists(outside);
            return; // liens symboliques indisponibles sur ce système
        }
        try {
            db(1, 1, 1L);

            cleaner(props(false)).runOnce();

            assertTrue(Files.exists(outside), "the target of a symlink must never be touched");
            verify(repo, never()).deleteIfDone(anyLong());
            assertEquals(1, counter("video.cleaner.errors"));
        } finally {
            Files.deleteIfExists(outside);
        }
    }

    @Test
    void purgesOnlyExpiredUploadTrashEntries() throws IOException {
        Path trash = Files.createDirectories(uploads.resolve(".trash"));
        long nowNanos = clock.instant().getEpochSecond() * 1_000_000_000L;
        Path expired = Files.writeString(trash.resolve("5-1.mp4.del"), "x");
        Path fresh = Files.writeString(trash.resolve("6-" + nowNanos + ".mp4.del"), "x");
        Path foreign = Files.writeString(trash.resolve("keep-me.mp4"), "x");
        db(0, 0);

        cleaner(props(false)).runOnce();

        assertFalse(Files.exists(expired), "expired entry must be removed");
        assertTrue(Files.exists(fresh), "recent entry must be kept");
        assertTrue(Files.exists(foreign), "unknown entries must never be removed");
    }

    @Test
    void rejectsUnsafeConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> new CleanerProperties(
                true, true, Duration.ofSeconds(1), Duration.ofHours(1), 50, 0.5, Duration.ofHours(24), "local"));
        assertThrows(IllegalArgumentException.class, () -> new CleanerProperties(
                true, true, Duration.ofDays(7), Duration.ofHours(1), 0, 0.5, Duration.ofHours(24), "local"));
        assertThrows(IllegalArgumentException.class, () -> new CleanerProperties(
                true, true, Duration.ofDays(7), Duration.ofHours(1), 50, 1.5, Duration.ofHours(24), "local"));
        assertThrows(IllegalArgumentException.class, () -> new CleanerProperties(
                true, true, Duration.ofDays(7), Duration.ofHours(1), 50, 0.5, Duration.ofHours(24), "etcd"));
    }
}
