// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.common.AppProperties;
import com.explorerdesktop.api.common.BusyException;
import com.explorerdesktop.dataset.WorkDirectories;
import com.explorerdesktop.engine.store.ResultStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Downloaded results. Limits how many are read at the same time, because each needs memory, and how much disk they use. Files that someone
 * is reading are never removed.
 */
@Component
public class ResultCache {

    private static final Duration KEEP = Duration.ofHours(1);
    private final ResultStore store;
    private final AppProperties.Results limits;
    private final Path folder = WorkDirectories.create("results");
    private final Map<Kind, Semaphore> places;
    /** How many readers each result has, by its folder. */
    private final Map<Path, Integer> readers = new HashMap<>();

    /** Writing a file can take minutes, so it must not keep others from seeing their pages. */
    enum Kind { PAGE, FILE }

    /** The files of one result that are needed, and their size. */
    record Wanted(String path, List<String> names, long bytes) {
    }

    /** Works with downloaded files, in the order in which they were asked for. */
    @FunctionalInterface
    interface Reader<T> {
        T read(List<List<Path>> files) throws IOException;
    }

    /** One downloaded result. */
    private record Entry(Path directory, FileTime used, long bytes) {
    }

    public ResultCache(ResultStore store, AppProperties app) {
        this.store = store;
        this.limits = app.results();
        this.places = Map.of(Kind.PAGE, new Semaphore(limits.pagesAtOnce(), true), Kind.FILE, new Semaphore(limits.filesAtOnce(), true));
    }

    /** Where readers can put temporary files. */
    Path folder() {
        return folder;
    }

    /** @throws BusyException if too many others are reading */
    <T> T read(Kind kind, List<Wanted> results, Reader<T> reader) throws IOException {
        long bytes = results.stream().mapToLong(Wanted::bytes).sum();
        if (bytes > limits.maxDiskBytes()) {
            throw new IllegalArgumentException("This result is too large to read here. Reduce it in a step first.");
        }
        Semaphore place = places.get(kind);
        enter(place);
        List<Path> directories = results.stream().map(r -> folder.resolve(r.path().replace('/', '_'))).toList();
        try {
            use(directories, bytes);
            try {
                List<List<Path>> files = new ArrayList<>();
                for (int i = 0; i < directories.size(); i++) {
                    files.add(store.download(results.get(i).path(), results.get(i).names(), directories.get(i)));
                    Files.setLastModifiedTime(directories.get(i), FileTime.from(Instant.now()));
                }
                return reader.read(files);
            } finally {
                release(directories);
            }
        } finally {
            place.release();
        }
    }

    private void enter(Semaphore place) {
        try {
            if (!place.tryAcquire(limits.waitSeconds(), TimeUnit.SECONDS)) {
                throw new BusyException("Many people are reading results at the moment. Try again in a minute.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException("The server is stopping. Try again in a minute.");
        }
    }

    private synchronized void use(List<Path> directories, long bytes) throws IOException {
        directories.forEach(directory -> readers.merge(directory, 1, Integer::sum));
        try {
            makeRoom(bytes);
        } catch (IOException | RuntimeException e) {
            release(directories);
            throw e;
        }
    }

    private synchronized void release(List<Path> directories) {
        directories.forEach(directory -> readers.computeIfPresent(directory, (d, count) -> count == 1 ? null : count - 1));
    }

    /** Removes what was used longest ago. */
    private void makeRoom(long bytes) throws IOException {
        List<Entry> entries = entries();
        long used = entries.stream().mapToLong(Entry::bytes).sum();
        for (Entry entry : entries) {
            if (used + bytes <= limits.maxDiskBytes()) {
                return;
            }
            if (!readers.containsKey(entry.directory())) {
                WorkDirectories.delete(entry.directory());
                used -= entry.bytes();
            }
        }
    }

    private List<Entry> entries() throws IOException {
        List<Entry> entries = new ArrayList<>();
        try (Stream<Path> directories = Files.list(folder)) {
            for (Path directory : directories.filter(Files::isDirectory).toList()) {
                entries.add(new Entry(directory, Files.getLastModifiedTime(directory), size(directory)));
            }
        }
        entries.sort(Comparator.comparing(Entry::used));
        return entries;
    }

    private static long size(Path directory) throws IOException {
        long[] bytes = {0};
        // A download that is going on renames its files, so one can be gone by the time it is looked at.
        try (Stream<Path> files = Files.find(directory, Integer.MAX_VALUE, (file, about) -> add(bytes, about))) {
            files.forEach(file -> { });
        } catch (UncheckedIOException e) {
            return bytes[0];
        }
        return bytes[0];
    }

    private static boolean add(long[] bytes, BasicFileAttributes about) {
        bytes[0] += about.isRegularFile() ? about.size() : 0;
        return false;
    }

    @Scheduled(fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    synchronized void removeOldFiles() throws IOException {
        FileTime limit = FileTime.from(Instant.now().minus(KEEP));
        for (Entry entry : entries()) {
            if (entry.used().compareTo(limit) < 0 && !readers.containsKey(entry.directory())) {
                WorkDirectories.delete(entry.directory());
            }
        }
    }
}
