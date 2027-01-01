// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatasetTest {

    private static final List<Column> COLUMNS = List.of(
            Column.of("id", ColumnType.LONG), Column.of("na\"me", ColumnType.STRING),
            new Column("amount", ColumnType.DECIMAL, 2), Column.of("day", ColumnType.DATE),
            Column.of("at", ColumnType.TIMESTAMP), Column.of("ok", ColumnType.BOOLEAN),
            Column.of("ratio", ColumnType.DOUBLE));

    @TempDir
    Path work;
    private Path stored;
    private final List<Path> files = new ArrayList<>();

    @BeforeEach
    void createStore() throws Exception {
        stored = Files.createDirectory(work.resolve("stored"));
    }

    private void keep(String name, Path file) throws java.io.IOException {
        files.add(Files.copy(file, stored.resolve(name)));
    }

    private Manifest write(int rows, int rowsPerPart) {
        try (PartWriter writer = new PartWriter(work, COLUMNS, rowsPerPart, this::keep)) {
            for (int i = 0; i < rows; i++) {
                writer.write(new Object[] {i, "n" + i, new BigDecimal("1.005"), LocalDate.of(2026, 1, 1).plusDays(i),
                    LocalDateTime.of(2026, 1, 1, 12, 30), i % 2 == 0, i == 0 ? null : 0.5});
            }
            return writer.finish();
        }
    }

    @Test
    void splitsRowsIntoPartsAndKeepsOrder() {
        Manifest manifest = write(25, 10);
        assertThat(manifest.parts()).extracting(Part::rows).containsExactly(10L, 10L, 5L);
        assertThat(manifest.rows()).isEqualTo(25);
        List<Map<String, Object>> read = new ArrayList<>();
        new DatasetReader(work).forEachRow(files, read::add);
        assertThat(read).extracting(r -> r.get("id")).startsWith(0L, 1L, 2L).endsWith(23L, 24L).hasSize(25);
        assertThat(read.getFirst()).containsEntry("na\"me", "n0").containsEntry("amount", new BigDecimal("1.01"))
                .containsEntry("day", LocalDate.of(2026, 1, 1)).containsEntry("ratio", null)
                .containsEntry("at", LocalDateTime.of(2026, 1, 1, 12, 30)).containsEntry("ok", true);
    }

    @Test
    void exactMultipleOfPartSizeHasNoEmptyTrailingPart() {
        assertThat(write(20, 10).parts()).hasSize(2);
    }

    @Test
    void emptyResultKeepsItsColumns() {
        Manifest manifest = write(0, 10);
        assertThat(manifest.parts()).hasSize(1);
        assertThat(new DatasetReader(work).page(files, COLUMNS, new DatasetReader.Query(0, 5, null, false, "", List.of())).total())
                .isZero();
    }

    @Test
    void manifestSurvivesJson() {
        Manifest manifest = write(3, 10);
        assertThat(Manifest.fromJson(manifest.toJson())).isEqualTo(manifest);
    }

    @Test
    void pagesSortsAndSearches() {
        write(25, 10);
        DatasetReader reader = new DatasetReader(work);
        var sorted = reader.page(files, COLUMNS, new DatasetReader.Query(1, 2, "id", true, null, List.of()));
        assertThat(sorted.total()).isEqualTo(25);
        assertThat(sorted.rows()).extracting(List::getFirst).containsExactly(23L, 22L);
        var found = reader.page(files, COLUMNS, new DatasetReader.Query(0, 5, null, false, "N24", List.of()));
        assertThat(found.total()).isEqualTo(1);
    }

    @Test
    void filtersByValuesOfEveryType() {
        write(25, 10);
        DatasetReader reader = new DatasetReader(work);
        var first = reader.page(files, COLUMNS, new DatasetReader.Query(0, 1, "id", false, null, List.of())).rows().getFirst();
        for (int i = 0; i < COLUMNS.size(); i++) {
            String name = COLUMNS.get(i).name();
            String text = first.get(i) == null ? null : first.get(i).toString();
            var rows = reader.page(files, COLUMNS, new DatasetReader.Query(0, 1, "id", false, "", List.of(new Filter(name, Arrays.asList(text))))).rows();
            assertThat(rows).as(name).containsExactly(first);
        }
        List<Filter> both = List.of(new Filter("id", List.of("3", "4", "x' OR 1=1")), new Filter("id", Arrays.asList("4", null)));
        assertThat(reader.page(files, COLUMNS, new DatasetReader.Query(0, 5, null, false, "N", both)).rows()).extracting(List::getFirst).containsExactly(4L);
        assertThat(reader.summarise(files, COLUMNS, new Summary(List.of("id"), List.of(Summary.Measure.parse("COUNT:id")), 1, both)).rows()).containsExactly(List.of(4L, 1L));
        assertThat(reader.page(files, COLUMNS, new DatasetReader.Query(0, 5, null, false, null, List.of(new Filter("id", null)))).total()).isZero();
        List<Filter> unknown = List.of(new Filter("x\" OR 1=1 --", List.of("1")));
        var query = new DatasetReader.Query(0, 5, null, false, null, unknown);
        assertThatThrownBy(() -> reader.page(files, COLUMNS, query)).hasMessageContaining("Unknown column");
    }

    @Test
    void rejectsUnknownSortColumn() {
        write(1, 10);
        DatasetReader reader = new DatasetReader(work);
        var query = new DatasetReader.Query(0, 5, "id; DROP TABLE x", false, null, List.of());
        assertThatThrownBy(() -> reader.page(files, COLUMNS, query)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsValuesOfTheWrongType() {
        try (PartWriter writer = new PartWriter(work, COLUMNS, 10, this::keep)) {
            Object[] row = {"text", null, null, null, null, null, null};
            assertThatThrownBy(() -> writer.write(row)).isInstanceOf(UnstorableValueException.class).hasMessageContaining("id");
        }
    }

    @Test
    void refusesToCutNumbers() {
        List<Column> columns = List.of(Column.of("n", ColumnType.LONG));
        for (Object number : List.of(new BigDecimal("1234.56"), 0.5, Double.NaN, new BigDecimal("1e30"))) {
            Object[] row = {number};
            try (PartWriter writer = new PartWriter(work, columns, 10, this::keep)) {
                writer.write(new Object[] {new BigDecimal("5.00")});
                assertThatThrownBy(() -> writer.write(row)).isInstanceOf(UnstorableValueException.class).hasMessageContaining("holds whole numbers but got " + number);
            }
        }
    }

    @Test
    void tellsValuesThatDoNotFitFromStorageThatFails() {
        List<Column> columns = List.of(new Column("n", ColumnType.DECIMAL, 18));
        Object[] large = {new BigDecimal("1e25")};
        Object[] fits = {BigDecimal.ONE};
        try (PartWriter writer = new PartWriter(work, columns, 10, this::keep)) {
            assertThatThrownBy(() -> writer.write(large)).isInstanceOf(UnstorableValueException.class);
        }
        try (PartWriter writer = new PartWriter(work, columns, 1, (name, file) -> {
            throw new java.io.IOException("away");
        })) {
            assertThatThrownBy(() -> writer.write(fits)).isInstanceOf(DatasetException.class).isNotInstanceOf(UnstorableValueException.class);
        }
    }

    @Test
    void describesAFileFromWhatIsInIt() {
        write(7, 100);
        assertThat(new DatasetReader(work).describe(files.getFirst())).isEqualTo(new Manifest(COLUMNS, List.of(new Part("part-00000.parquet", 7, files.getFirst().toFile().length()))));
        assertThatThrownBy(() -> new DatasetReader(work).describe(work.resolve("missing.parquet"))).isInstanceOf(DatasetException.class);
    }

    @Test
    void filesStayInTheFolderOfTheirResult() {
        for (String name : new String[] {"../../other/part-00000.parquet", "a\\b", "..", " ", null}) {
            assertThatThrownBy(() -> new Part(name, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void showsEveryRowOnceWhenManyHaveTheSameValue() {
        for (String second : List.of("id", "file_row_number")) {
            files.clear();
            List<Column> columns = List.of(Column.of("same", ColumnType.LONG), Column.of(second, ColumnType.LONG));
            try (PartWriter writer = new PartWriter(work, columns, 20_000, (name, file) -> files.add(Files.copy(file, stored.resolve(second + name))))) {
                for (long i = 0; i < 50_000; i++) {
                    writer.write(new Object[] {i % 3, i});
                }
                writer.finish();
            }
            DatasetReader reader = new DatasetReader(work);
            List<Object> ids = new ArrayList<>();
            for (int page = 0; page < 20; page++) {
                reader.page(files, columns, new DatasetReader.Query(page * 50L, 50, "same", true, null, List.of())).rows().forEach(r -> ids.add(r.get(1)));
            }
            assertThat(ids).hasSize(1000).startsWith(2L, 5L, 8L).isSortedAccordingTo((a, b) -> Long.compare((Long) a, (Long) b)).doesNotHaveDuplicates();
        }
    }

    @Test
    void convertsCsvAndJson() throws Exception {
        Path csv = Files.writeString(work.resolve("in.csv"), "region,amount,day\nNorth,1.5,2026-01-02\nSouth,2,2026-01-03\n");
        Manifest fromCsv = new DatasetReader(work).convert(List.of(csv), DatasetReader.Format.CSV, 100, this::keep);
        assertThat(fromCsv.columns()).extracting(Column::type)
                .containsExactly(ColumnType.STRING, ColumnType.DOUBLE, ColumnType.DATE);
        files.clear();
        Files.list(stored).forEach(f -> f.toFile().delete());
        Path json = Files.writeString(work.resolve("in.json"), "[{\"a\":1,\"b\":\"x\"},{\"a\":2,\"b\":null}]");
        assertThat(new DatasetReader(work).convert(List.of(json), DatasetReader.Format.JSON, 100, this::keep).rows())
                .isEqualTo(2);
    }

    @Test
    void workDirectoriesArePrivateAndRemovable() throws Exception {
        Path directory = WorkDirectories.create("test");
        assertThat(Files.getPosixFilePermissions(directory)).hasSize(3);
        Files.writeString(Files.createDirectory(directory.resolve("inner")).resolve("file"), "x");
        WorkDirectories.delete(directory);
        assertThat(directory).doesNotExist();
        assertThatCode(() -> WorkDirectories.delete(directory)).doesNotThrowAnyException();
        assertThatThrownBy(() -> WorkDirectories.create("missing/parent")).isInstanceOf(RuntimeException.class);
    }

    @Test
    void summarises() {
        write(25, 10);
        DatasetReader reader = new DatasetReader(work);
        var all = reader.summarise(files, COLUMNS, new Summary(List.of(), List.of(Summary.Measure.parse("COUNT:id"),
                Summary.Measure.parse("SUM:id"), Summary.Measure.parse("DISTINCT:id"), Summary.Measure.parse("AVERAGE:ratio"),
                Summary.Measure.parse("MIN:day"), Summary.Measure.parse("MAX:na\"me")), 5, List.of()));
        assertThat(all.rows()).hasSize(1);
        assertThat(all.rows().getFirst().getFirst()).isEqualTo(25L);
        var grouped = reader.summarise(files, COLUMNS, new Summary(List.of("id"), List.of(Summary.Measure.parse("SUM:amount")), 5, List.of()));
        assertThat(grouped.rows()).hasSize(5);
        assertThat(grouped.total()).isEqualTo(6);
        var text = new Summary(List.of(), List.of(Summary.Measure.parse("SUM:na\"me")), 5, List.of());
        assertThatThrownBy(() -> reader.summarise(files, COLUMNS, text)).hasMessageContaining("does not hold numbers");
        assertThatThrownBy(() -> Summary.Measure.parse("DROP:id")).hasMessageContaining("Unknown function");
        assertThatThrownBy(() -> Summary.Measure.parse("id")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void passesOnEveryMatch() {
        Manifest manifest = write(25, 10);
        List<Object> ids = new ArrayList<>();
        new DatasetReader(work).forEachMatch(files, manifest.columns(), new DatasetReader.Query(5, 1, "id", true, null,
                List.of(new Filter("ok", List.of("true")))), row -> ids.add(row.getFirst()));
        assertThat(ids).hasSize(13).startsWith(24L, 22L).endsWith(0L);
    }

    private List<Path> result(String name, Object[]... rows) {
        List<Path> parts = new ArrayList<>();
        List<Column> columns = List.of(Column.of("country", ColumnType.STRING), new Column("loss", ColumnType.DECIMAL, 2), Column.of("ratio", ColumnType.DOUBLE), Column.of("n", ColumnType.LONG));
        try (PartWriter writer = new PartWriter(work, columns, 2, (n, f) -> parts.add(Files.copy(f, stored.resolve(name + n))))) {
            for (Object[] row : rows) {
                writer.write(row);
            }
            writer.finish();
        }
        return parts;
    }

    @Test
    void comparesTwoResults() {
        List<Column> columns = List.of(Column.of("country", ColumnType.STRING), new Column("loss", ColumnType.DECIMAL, 2), Column.of("ratio", ColumnType.DOUBLE), Column.of("n", ColumnType.LONG));
        List<Path> before = result("a", new Object[] {"IT", new BigDecimal("10.00"), 0.1, 1L}, new Object[] {"IT", new BigDecimal("5.00"), 0.2, 1L},
                new Object[] {"ES", new BigDecimal("7.00"), 0.3, 1L}, new Object[] {"FR", new BigDecimal("1.00"), 0.4, 1L}, new Object[] {null, new BigDecimal("2.00"), null, 1L});
        List<Path> after = result("b", new Object[] {"IT", new BigDecimal("20.00"), 0.30000000000000004, 1L}, new Object[] {"ES", new BigDecimal("7.00"), 0.3, 1L},
                new Object[] {"DE", new BigDecimal("3.00"), 0.4, 1L}, new Object[] {null, new BigDecimal("2.50"), null, 1L});
        DatasetReader reader = new DatasetReader(work);
        DatasetReader.Page changed = reader.compare(before, after, columns, new Comparison(List.of("country"), List.of("loss"), false, 10));
        assertThat(changed.total()).isEqualTo(4);
        assertThat(changed.rows()).containsExactly(Arrays.asList("IT", new BigDecimal("15.00"), new BigDecimal("20.00"), new BigDecimal("5.00")),
                Arrays.asList("DE", null, new BigDecimal("3.00"), new BigDecimal("3.00")), Arrays.asList("FR", new BigDecimal("1.00"), null, new BigDecimal("-1.00")),
                Arrays.asList(null, new BigDecimal("2.00"), new BigDecimal("2.50"), new BigDecimal("0.50")));
        assertThat(reader.compare(before, after, columns, new Comparison(List.of("country"), List.of("loss"), true, 2))).satisfies(all -> {
            assertThat(all.total()).isEqualTo(5);
            assertThat(all.rows()).hasSize(2);
        });
        // 0.1 + 0.2 is not quite 0.3, which is not a change.
        assertThat(reader.compare(before, after, columns, new Comparison(List.of("country"), List.of("ratio"), false, 10)).rows()).extracting(List::getFirst)
                .containsExactlyInAnyOrder("DE", "FR");
        assertThat(reader.compare(before, after, columns, new Comparison(List.of(), List.of("loss", "n"), true, 10)).rows()).singleElement().asString()
                .isEqualTo("[25.00, 32.50, 7.50, 5, 4, -1]");
        Comparison text = new Comparison(List.of(), List.of("country"), true, 10);
        assertThatThrownBy(() -> reader.compare(before, after, columns, text)).hasMessageContaining("does not hold numbers");
    }
}
