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

    private Path playlist(String dirName) throws IOException {
        Path dir = Files.createDirectories(streams.resolve(dirName));
        return Files.writeString(dir.resolve(dirName + ".m3u8"), "#EXTM3U");
    }

    @Test
    void marksJobDoneWhenPlaylistAppears() throws IOException {
        playlist("42");
        when(repository.exists(42)).thenReturn(true);
        when(repository.markDoneOnce(42)).thenReturn(true);

        watcher.scan();

        verify(repository).markDoneOnce(42);
        verify(metrics).jobCompleted();
    }

    @Test
    void ignoresAlreadySeenPlaylist() throws IOException {
        playlist("42");
        when(repository.exists(42)).thenReturn(true);
        when(repository.markDoneOnce(42)).thenReturn(true);

        watcher.scan();
        watcher.scan();
        watcher.scan();

        verify(repository, times(1)).markDoneOnce(42);
    }

    @Test
    void doesNotCountJobAlreadyDone() throws IOException {
        playlist("42");
        when(repository.exists(42)).thenReturn(true);
        when(repository.markDoneOnce(42)).thenReturn(false);

        watcher.scan();

        verify(metrics, never()).jobCompleted();
    }

    @Test
    void ignoresNonNumericDirectory() throws IOException {
        playlist("not-a-number");

        watcher.scan();

        verify(repository, never()).exists(anyLong());
    }

    @Test
    void ignoresUnknownJob() throws IOException {
        playlist("77");
        when(repository.exists(77)).thenReturn(false);

        watcher.scan();

        verify(repository, never()).markDoneOnce(anyLong());
    }

    @Test
    void retriesOnNextScanWhenDatabaseFails() throws IOException {
        playlist("42");
        when(repository.exists(42)).thenReturn(true);
        when(repository.markDoneOnce(42)).thenThrow(new IllegalStateException("db down")).thenReturn(true);

        watcher.scan();
        watcher.scan();

        verify(repository, times(2)).markDoneOnce(42);
        verify(metrics, times(1)).jobCompleted();
    }

    @Test
    void forgetsPlaylistsThatDisappeared() throws IOException {
        Path playlist = playlist("42");
        when(repository.exists(42)).thenReturn(true);
        when(repository.markDoneOnce(42)).thenReturn(true);

        watcher.scan();
        Files.delete(playlist);
        watcher.scan();
        playlist("42");
        watcher.scan();

        verify(repository, times(2)).markDoneOnce(42);
    }

    @Test
    void missingStreamsDirectoryIsNotAnError() throws IOException {
        Files.delete(streams);

        watcher.scan();

        verify(repository, never()).exists(anyLong());
    }
}
