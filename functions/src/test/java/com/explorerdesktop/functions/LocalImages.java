// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.testcontainers.utility.DockerImageName;

/** Gives tests the versions of SQL Server and the storage emulator that the local application uses. */
final class LocalImages {

    private LocalImages() {
    }

    static DockerImageName of(String repository) {
        try (var lines = Files.lines(Path.of("../docker-compose.yml"))) {
            String image = lines.map(String::strip).filter(line -> line.startsWith("image: " + repository + ":")).findFirst().orElseThrow();
            return DockerImageName.parse(repository + image.substring(image.indexOf('@')));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
