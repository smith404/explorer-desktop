// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.store;

import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.dataset.WorkDirectories;
import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.ListSpec;
import com.explorerdesktop.engine.model.ListSpec.Item;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;

/** Finds the choices in shared lists. Choices from a query are the stored result of the list's latest run. */
public final class ListStore {

    private static final int MAX_CACHED = 200;
    private final Database db;
    private final ResultStore results;
    /** Stored results never change, so entries never go out of date. */
    private final Map<String, List<Item>> cache = new ConcurrentHashMap<>();

    /** The version of a list that an environment uses. */
    public record Source(String itemId, int version, String name, ToolDefinition definition) {

        public boolean isQuery() {
            return !definition.steps().isEmpty();
        }
    }

    /** A list's latest run. {@code minutesAgo} counts from when it finished, or was requested if it has not. */
    public record LatestRun(String id, String status, String resultPath, int minutesAgo) {
    }

    public ListStore(DataSource dataSource, ResultStore results) {
        this.db = new Database(dataSource);
        this.results = results;
    }

    /** The sandbox uses the sandbox version if there is one, otherwise the live version. */
    public Optional<Source> find(String name, String environment) {
        return db.query("""
                SELECT TOP 1 v.item_id, v.version, v.definition FROM item i JOIN item_version v ON v.item_id = i.id
                WHERE i.kind = 'LIST' AND i.name = ? AND (v.stage = 'LIVE' OR v.stage = ?)
                ORDER BY CASE v.stage WHEN 'SANDBOX' THEN 0 ELSE 1 END""",
                rows -> rows.next() ? Optional.of(new Source(rows.getString(1), rows.getInt(2), name,
                        ToolDefinition.fromJson(rows.getString(3)))) : Optional.empty(), name, environment);
    }

    /** @param succeededOnly ignores runs that failed or have not finished */
    public Optional<LatestRun> latestRun(Source source, String environment, boolean succeededOnly) {
        return db.query("""
                SELECT TOP 1 r.id, r.status, s.result_path,
                    DATEDIFF(MINUTE, COALESCE(r.finished_at, r.requested_at), SYSUTCDATETIME())
                FROM run r JOIN run_step s ON s.run_id = r.id
                WHERE r.item_id = ? AND r.version = ? AND r.environment = ? AND (r.status = 'SUCCEEDED' OR ? = 0)
                ORDER BY r.requested_at DESC, s.position DESC""",
                rows -> rows.next() ? Optional.of(new LatestRun(rows.getString(1), rows.getString(2), rows.getString(3),
                        rows.getInt(4))) : Optional.empty(),
                source.itemId(), source.version(), environment, succeededOnly ? 1 : 0);
    }

    /** Choices from a stored result. */
    public List<Item> items(Source source, LatestRun run) {
        if (cache.size() > MAX_CACHED) {
            cache.clear();
        }
        return cache.computeIfAbsent(run.resultPath(), path -> read(source, path));
    }

    /** The current choices, or empty if they have not been loaded yet. */
    public Optional<List<Item>> current(String name, String environment) {
        return find(name, environment).flatMap(source -> source.isQuery()
                ? latestRun(source, environment, true).map(run -> items(source, run))
                : Optional.of(source.definition().list().items()));
    }

    private List<Item> read(Source source, String path) {
        Path work = WorkDirectories.create("list");
        try {
            ListSpec list = source.definition().list();
            var manifest = results.manifest(path);
            if (manifest.rows() > InputValues.MAX_VALUES) {
                throw new IllegalArgumentException("List '%s' has more than %,d values".formatted(source.name(), InputValues.MAX_VALUES));
            }
            for (String column : new String[] {list.valueColumn(), list.labelColumn(), list.groupColumn()}) {
                if (column != null && manifest.columns().stream().noneMatch(c -> c.name().equals(column))) {
                    throw new IllegalArgumentException("List '%s' has no column named '%s'".formatted(source.name(), column));
                }
            }
            Map<String, Item> items = new LinkedHashMap<>();
            List<Path> files = results.download(path, manifest.parts().stream().map(Part::name).toList(), work.resolve("in"));
            new DatasetReader(work).forEachRow(files, row -> {
                String value = text(row.get(list.valueColumn()));
                if (value != null) {
                    String label = list.labelColumn() == null ? null : text(row.get(list.labelColumn()));
                    String group = list.groupColumn() == null ? null : text(row.get(list.groupColumn()));
                    items.putIfAbsent(value, new Item(value, label, group));
                }
            });
            return List.copyOf(items.values());
        } finally {
            WorkDirectories.delete(work);
        }
    }

    /** Analysis Services has no plain date type, so a time of midnight is shown as a date. */
    private static String text(Object value) {
        return switch (value) {
            case LocalDateTime time when time.toLocalTime().equals(LocalTime.MIDNIGHT) -> time.toLocalDate().toString();
            case Double number when number % 1 == 0 -> InputValues.text(BigDecimal.valueOf(number));
            case null, default -> InputValues.text(value);
        };
    }
}
