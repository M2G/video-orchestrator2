package com.example.video_orchestrator.storage;

import com.example.video_orchestrator.config.VideoProperties;
import com.example.video_orchestrator.metrics.JobMetrics;
import com.example.video_orchestrator.repository.VideoJobRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StreamsWatcherTest {

    @Mock VideoJobRepository repository;
    @Mock JobMetrics metrics;
    @TempDir Path tmp;

    Path streams;
    StreamsWatcher watcher;

    @BeforeEach
    void setup() throws IOException {
        streams = Files.createDirectories(tmp.resolve("streams"));
        var props = new VideoProperties(tmp.resolve("uploads"), streams, Duration.ofHours(1));
        watcher = new StreamsWatcher(repository, props, metrics);
    }

    private void playlist(String dirName) throws IOException {
        Path dir = Files.createDirectories(streams.resolve(dirName));
        Files.writeString(dir.resolve(dirName + ".m3u8"), "#EXTM3U");
    }

    @Test
    void marksJobDoneWhenPlaylistAppears() throws IOException {
        playlist("42");
        when(repository.findActiveIds()).thenReturn(List.of(42L));
        when(repository.markDoneOnce(42)).thenReturn(true);

        watcher.scan();

        verify(repository).markDoneOnce(42);
        verify(metrics).jobCompleted();
    }

    @Test
    void doesNotCountJobAlreadyDone() throws IOException {
        playlist("42");
        when(repository.findActiveIds()).thenReturn(List.of(42L));
        when(repository.markDoneOnce(42)).thenReturn(false);

        watcher.scan();

        verify(metrics, never()).jobCompleted();
    }

    @Test
    void ignoresJobWithoutOutputYet() {
        when(repository.findActiveIds()).thenReturn(List.of(42L));

        watcher.scan();

        verify(repository, never()).markDoneOnce(anyLong());
    }

    @Test
    void ignoresDirectoryWithoutPlaylist() throws IOException {
        Path dir = Files.createDirectories(streams.resolve("42"));
        Files.writeString(dir.resolve("segment-1.ts"), "x");
        when(repository.findActiveIds()).thenReturn(List.of(42L));

        watcher.scan();

        verify(repository, never()).markDoneOnce(anyLong());
    }

    @Test
    void onlyLooksAtActiveJobs() throws IOException {
        playlist("99"); // job déjà terminé : absent de la liste des jobs actifs
        when(repository.findActiveIds()).thenReturn(List.of());

        watcher.scan();

        verify(repository, never()).markDoneOnce(anyLong());
    }

    @Test
    void retriesOnNextScanWhenDatabaseFails() throws IOException {
        playlist("42");
        when(repository.findActiveIds()).thenReturn(List.of(42L));
        when(repository.markDoneOnce(42)).thenThrow(new IllegalStateException("db down")).thenReturn(true);

        watcher.scan();
        watcher.scan();

        verify(repository, times(2)).markDoneOnce(42);
        verify(metrics, times(1)).jobCompleted();
    }

    @Test
    void oneFailingJobDoesNotBlockTheOthers() throws IOException {
        playlist("1");
        playlist("2");
        when(repository.findActiveIds()).thenReturn(List.of(1L, 2L));
        when(repository.markDoneOnce(1)).thenThrow(new IllegalStateException("boom"));
        when(repository.markDoneOnce(2)).thenReturn(true);

        watcher.scan();

        verify(repository).markDoneOnce(2);
        verify(metrics, times(1)).jobCompleted();
    }

    @Test
    void databaseErrorWhileListingIsNotFatal() {
        when(repository.findActiveIds()).thenThrow(new IllegalStateException("db down"));

        watcher.scan();

        verify(repository, never()).markDoneOnce(anyLong());
    }

    @Test
    void missingStreamsDirectoryIsNotAnError() throws IOException {
        Files.delete(streams);
        when(repository.findActiveIds()).thenReturn(List.of(42L));

        watcher.scan();

        verify(repository, never()).markDoneOnce(anyLong());
    }
}
