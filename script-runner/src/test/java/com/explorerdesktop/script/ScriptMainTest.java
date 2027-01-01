// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.script;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.PartWriter;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs scripts inside the test process, and checks how the service treats bad requests. */
class ScriptMainTest {

    @TempDir
    Path work;
    private Path output;

    @BeforeEach
    void prepare() throws IOException {
        output = Files.createDirectory(work.resolve("out"));
        Path data = Files.createDirectories(work.resolve("data/numbers"));
        try (PartWriter writer = new PartWriter(work, List.of(Column.of("n", ColumnType.LONG)), 1000, (name, file) -> Files.copy(file, data.resolve(name)))) {
            for (int i = 0; i < 2500; i++) {
                writer.write(new Object[] {i});
            }
            writer.finish();
        }
        Files.writeString(work.resolve("inputs.json"), "{\"by\":\"2\"}");
    }

    private boolean run(String script) throws IOException {
        Files.writeString(work.resolve("script.groovy"), script);
        return ScriptMain.run(work, output);
    }

    private Manifest manifest() throws IOException {
        return Manifest.fromJson(Files.readString(output.resolve("manifest.json")));
    }

    private String error() throws IOException {
        return Files.readString(work.resolve(ScriptMain.ERROR_FILE));
    }

    @Test
    void streamsManyRowsInOrder() throws IOException {
        assertThat(run("eachRow('numbers') { emit(n: it.n * (inputs.by as int)) }")).isTrue();
        assertThat(manifest().rows()).isEqualTo(2500);
    }

    @Test
    void choosesColumnTypesFromTheFirstRows() throws IOException {
        assertThat(run("""
                emit(a: null, b: 1, c: 1, d: null, e: java.time.LocalDate.now(), f: java.time.LocalDateTime.now(), g: true, h: 1G)
                emit(a: 5, b: 2.5, c: 'x', d: null, e: null, f: null, g: false, h: 2.5d)""")).isTrue();
        assertThat(manifest().columns()).extracting(Column::type).containsExactly(ColumnType.LONG, ColumnType.DECIMAL,
                ColumnType.STRING, ColumnType.STRING, ColumnType.DATE, ColumnType.TIMESTAMP, ColumnType.BOOLEAN, ColumnType.DOUBLE);
    }

    @Test
    void keepsFractionsThatAppearLater() throws IOException {
        assertThat(run("""
                (1..3000).each { i -> emit(id: i, exposure: i <= 1000 ? 0 : 1234.56, share: i < 2000 ? 1 : 0.5d, late: i < 2500 ? null : 7, text: null, ok: true) }""")).isTrue();
        assertThat(manifest().columns()).extracting(Column::type).containsExactly(ColumnType.LONG, ColumnType.DECIMAL,
                ColumnType.DOUBLE, ColumnType.LONG, ColumnType.STRING, ColumnType.BOOLEAN);
        assertThat(manifest().rows()).isEqualTo(3000);
        List<Path> files = manifest().parts().stream().map(p -> output.resolve(p.name())).toList();
        assertThat(files).hasSizeGreaterThan(1);
        List<Map<String, Object>> rows = new ArrayList<>();
        new DatasetReader(work).forEachRow(files, rows::add);
        assertThat(rows).extracting(r -> r.get("id")).isSorted().hasSize(3000);
        assertThat(rows.get(0)).containsEntry("exposure", new BigDecimal("0E-10")).containsEntry("share", 1.0).containsEntry("late", null);
        assertThat(rows.get(1000)).containsEntry("exposure", new BigDecimal("1234.5600000000"));
        assertThat(rows.get(2999)).containsEntry("share", 0.5).containsEntry("late", 7L).containsEntry("ok", true);
        for (int i = 0; i < files.size(); i++) {
            assertThat(Files.size(files.get(i))).isEqualTo(manifest().parts().get(i).bytes());
        }
    }

    @Test
    void refusesTextAmongNumbers() throws IOException {
        assertThat(run("(1..1500).each { emit(n: it < 1200 ? it : 'many') }")).isFalse();
        assertThat(error()).contains("Column 'n' holds LONG values but got 'many'");
    }

    @Test
    void explainsMistakes() throws IOException {
        assertThat(run("def x = 1")).isFalse();
        assertThat(error()).contains("did not emit any rows");
        assertThat(run("eachRow('numbers') { it.n < 1500 ? emit(a: 1) : emit(b: 1) }")).isFalse();
        assertThat(error()).contains("'b' first appears after row 1000");
        assertThat(run("this is not groovy (")).isFalse();
        assertThat(error()).contains("Script.groovy");
        assertThat(run("throw new IllegalStateException()")).isFalse();
        assertThat(error()).contains("line 1");
    }

    @Test
    void refusesBadRequests() throws Exception {
        try (ScriptServer server = new ScriptServer(0, Files.createDirectory(work.resolve("jobs")), 1, Duration.ofSeconds(5), "64m")) {
            server.start();
            String base = "http://localhost:" + server.port();
            assertThat(status("GET", base + "/health", "")).isEqualTo(200);
            assertThat(status("GET", base + "/jobs/../../etc/passwd", "")).isEqualTo(404);
            assertThat(status("GET", base + "/jobs/" + UUID.randomUUID(), "")).isEqualTo(404);
            assertThat(status("POST", base + "/jobs/" + UUID.randomUUID(), zip("../escape.txt"))).isEqualTo(400);
            String job = base + "/jobs/" + UUID.randomUUID();
            assertThat(status("POST", job, zip("script.groovy"))).isEqualTo(202);
            assertThat(status("POST", job, zip("script.groovy"))).isEqualTo(409);
        }
    }

    private static String zip(String entry) throws IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry(entry));
            zip.closeEntry();
        }
        return bytes.toString(java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private static int status(String method, String uri, String body) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(uri))
                    .method(method, HttpRequest.BodyPublishers.ofString(body, java.nio.charset.StandardCharsets.ISO_8859_1)).build();
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        }
    }
}
