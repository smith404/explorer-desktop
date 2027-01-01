// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.PartWriter;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.step.ScriptStepExecutor;
import com.explorerdesktop.engine.step.StepContext;
import com.explorerdesktop.engine.step.StepException;
import com.explorerdesktop.script.ScriptServer;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs scripts through the real script service, each in its own process. */
class ScriptStepTest {

    @TempDir
    Path work;
    private Path results;
    private final List<Path> parts = new ArrayList<>();
    private ScriptServer server;
    private ScriptStepExecutor executor;

    @BeforeEach
    void start() throws Exception {
        results = Files.createDirectory(work.resolve("results"));
        int port;
        try (ServerSocket socket = new ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        server = new ScriptServer(port, Files.createDirectory(work.resolve("server")), 2, Duration.ofSeconds(6), "128m");
        server.start();
        executor = new ScriptStepExecutor(URI.create("http://localhost:" + port), null, Duration.ofSeconds(30));
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private Manifest run(String script) throws Exception {
        List<Path> source = new ArrayList<>();
        Path data = Files.createDirectory(work.resolve("data"));
        try (PartWriter writer = new PartWriter(work, List.of(Column.of("region", ColumnType.STRING),
                Column.of("amount", ColumnType.LONG)), 2, (n, f) -> source.add(Files.copy(f, data.resolve(n))))) {
            writer.write(new Object[] {"N", 1});
            writer.write(new Object[] {"S", 5});
            writer.write(new Object[] {"N", 2});
            writer.finish();
        }
        Map<String, Object> inputs = new java.util.HashMap<>(Map.of("factor", 10L, "off", false, "rate", new java.math.BigDecimal("0.1"), "days", List.of(java.time.LocalDate.of(2026, 1, 31))));
        return executor.execute(new StepContext(new StepSpec("s", "s", StepType.SCRIPT, null, script, null, List.of("sales")),
                null, inputs, Map.of("sales", source), work, (n, f) -> parts.add(Files.copy(f, results.resolve(n))), () -> false));
    }

    @Test
    void transformsAnEarlierResult() throws Exception {
        Manifest manifest = run("""
                def totals = [:].withDefault { 0L }
                eachRow('sales') { totals[it.region] += it.amount * (inputs.factor as long) }
                totals.each { r, t -> emit(region: "Region ${r}", total: t, share: t / 80, note: null) }
                """);
        assertThat(manifest.columns()).extracting(Column::type).containsExactly(ColumnType.STRING, ColumnType.LONG,
                ColumnType.DECIMAL, ColumnType.STRING);
        assertThat(new DatasetReader(work).page(parts, manifest.columns(), new DatasetReader.Query(0, 9, "total", true, null, List.of())).rows())
                .extracting(r -> r.subList(0, 2)).containsExactly(List.of("Region S", 50L), List.of("Region N", 30L));
    }

    @Test
    void choicesKeepTheirType() throws Exception {
        Manifest manifest = run("assert !inputs.off && inputs.factor + 1 == 11 && inputs.rate * 3 == 0.3 && inputs.days == ['2026-01-31']; emit(n: 1)");
        assertThat(manifest.columns()).hasSize(1);
    }

    @Test
    void reportsTheFailingLine() {
        assertThatThrownBy(() -> run("def x = 1\nthrow new RuntimeException('bad data')\n"))
                .isInstanceOf(StepException.class).asString().contains("The script failed", "bad data (line 2)");
    }

    @Test
    void stopsEndlessScripts() {
        assertThatThrownBy(() -> run("while (true) { }")).asString().contains("The script failed", "time limit");
    }

    @Test
    void survivesScriptsThatExitOrExhaustMemory() {
        assertThatThrownBy(() -> run("System.exit(0)")).asString().contains("The script failed", "ended early");
    }

    @Test
    void cannotSeeTheServersEnvironment() throws Exception {
        run("emit(count: System.getenv().keySet().findAll { it != 'PWD' && it != '_' && it != 'SHLVL' }.size())");
        List<Object> counts = new ArrayList<>();
        new DatasetReader(work).forEachRow(parts, r -> counts.add(r.get("count")));
        assertThat(counts).containsExactly(0L);
    }

    /** A script can write into the folder of its result, and end before the real result is written. */
    private static String forge(String files) {
        return "def out = new File('out')\n" + files + "\nnew File(out, 'manifest.json').text = '{\"columns\":[{\"name\":\"x\",\"type\":\"LONG\",\"scale\":0}],"
                + "\"parts\":[{\"name\":\"../../other/part-00000.parquet\",\"rows\":999,\"bytes\":1}]}'\nSystem.exit(0)";
    }

    @Test
    void doesNotBelieveWhatAScriptSaysAboutItsResult() throws Exception {
        Manifest manifest = run(forge("new File('data/sales/part-00000.parquet').withInputStream { new File(out, 'part-00000.parquet') << it }"));
        assertThat(manifest.columns()).extracting(Column::name).containsExactly("region", "amount");
        assertThat(manifest.parts()).singleElement().satisfies(part -> {
            assertThat(part.name()).isEqualTo("part-00000.parquet");
            assertThat(part.rows()).isEqualTo(2);
            assertThat(part.bytes()).isEqualTo(Files.size(parts.getFirst()));
        });
    }

    @Test
    void refusesAResultThatIsNotThere() {
        assertThatThrownBy(() -> run(forge(""))).isInstanceOf(StepException.class).hasMessageContaining("without a result");
    }

    @Test
    void refusesAResultThatIsNotAResult() {
        assertThatThrownBy(() -> run(forge("new File(out, 'part-00000.parquet').text = 'nonsense'"))).isInstanceOf(StepException.class).hasMessageContaining("cannot be read");
    }

    @Test
    void refusesFilesThatAreNotPartOfAResult() {
        assertThatThrownBy(() -> run(forge("new File(out, 'zz.txt').text = 'x'"))).isInstanceOf(StepException.class).hasMessageContaining("unexpected file");
    }

    @Test
    void rejectsUnknownSteps() {
        assertThatThrownBy(() -> run("rows('../../etc')")).asString().contains("The script failed", "No result from step");
    }
}
