// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.explorerdesktop.api.common.AppProperties;
import com.explorerdesktop.api.common.BusyException;
import com.explorerdesktop.api.runs.ResultCache.Kind;
import com.explorerdesktop.api.runs.ResultCache.Wanted;
import com.explorerdesktop.engine.store.ResultStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks that results cannot fill the memory or the disk of the server. */
class ResultCacheTest {

    private static final int SIZE = 40;
    private final ResultStore store = mock();
    private final ResultCache cache = new ResultCache(store, new AppProperties(null, null, new AppProperties.Results(100, 100, 1, 1, 0), null, false));

    ResultCacheTest() {
        when(store.download(any(), any(), any())).thenAnswer(call -> {
            Path file = Files.createDirectories(call.<Path>getArgument(2)).resolve("part");
            return List.of(Files.write(file, new byte[SIZE]));
        });
    }

    private static List<Wanted> wanted(String path, long bytes) {
        return List.of(new Wanted(path, List.of("part"), bytes));
    }

    private Path read(String path) throws IOException {
        return cache.read(Kind.PAGE, wanted(path, SIZE), files -> files.getFirst().getFirst());
    }

    private static void age(Path file, int minutes) throws IOException {
        Files.setLastModifiedTime(file.getParent(), FileTime.from(Instant.now().minusSeconds(minutes * 60L)));
    }

    @Test
    void removesWhatWasUsedLongestAgoToMakeRoom() throws IOException {
        Path first = read("runs/a");
        Path second = read("runs/b");
        age(first, 1);
        age(second, 2);
        Path third = read("runs/c");
        assertThat(first).exists();
        assertThat(second).doesNotExist();
        assertThat(third).exists();
        assertThatThrownBy(() -> cache.read(Kind.PAGE, wanted("runs/d", 101), files -> null)).hasMessageContaining("too large");
    }

    @Test
    void neverRemovesWhatSomeoneIsReading() throws IOException {
        Path old = read("runs/a");
        Path open = cache.read(Kind.FILE, wanted("runs/b", SIZE), files -> {
            age(files.getFirst().getFirst(), 90);
            age(old, 80);
            read("runs/c");
            cache.removeOldFiles();
            assertThat(files.getFirst().getFirst()).exists();
            return files.getFirst().getFirst();
        });
        assertThat(old).doesNotExist();
        cache.removeOldFiles();
        assertThat(open).doesNotExist();
    }

    @Test
    void limitsHowManyReadAtOnceAndGivesThePlaceBackAfterAProblem() throws IOException {
        cache.read(Kind.FILE, wanted("runs/a", SIZE), files -> {
            assertThatThrownBy(() -> cache.read(Kind.FILE, wanted("runs/b", SIZE), others -> null)).isInstanceOf(BusyException.class);
            // Someone who only looks at a page does not wait for files.
            return read("runs/b");
        });
        assertThatThrownBy(() -> cache.read(Kind.PAGE, wanted("runs/a", SIZE), files -> {
            throw new IOException("broken");
        })).hasMessage("broken");
        assertThat(read("runs/a")).exists();
    }
}
