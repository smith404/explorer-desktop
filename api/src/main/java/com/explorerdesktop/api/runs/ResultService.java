// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.runs;

import com.explorerdesktop.api.common.AppProperties;
import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.Comparison;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Filter;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.dataset.Summary;
import com.explorerdesktop.documents.DocumentFormat;
import com.explorerdesktop.engine.query.QueryTable;
import com.explorerdesktop.engine.store.ResultStore;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.springframework.http.ContentDisposition;
import org.springframework.stereotype.Service;

/** Reads pages of stored results, downloading only the files a page needs. */
@Service
public class ResultService {

    private static final long MAX_SAFE_INTEGER = 9_007_199_254_740_991L;
    private final ResultStore store;
    private final long maxSortBytes;
    private final ResultCache cache;

    /**
     * One page of rows.
     *
     * @param ignored columns that were to be filtered, but that this result does not have
     */
    public record ResultPage(List<Column> columns, List<List<Object>> rows, long total, List<String> ignored) {
    }

    public ResultService(ResultStore store, ResultCache cache, AppProperties app) {
        this.store = store;
        this.maxSortBytes = app.results().maxSortBytes();
        this.cache = cache;
    }

    public ResultPage page(String path, DatasetReader.Query query) {
        Manifest manifest = rows(path);
        List<Filter> filters = usable(query.filters(), manifest);
        boolean wholeResult = !filters.isEmpty() || query.sortBy() != null || (query.search() != null && !query.search().isBlank());
        if (wholeResult && manifest.bytes() > maxSortBytes) {
            throw new IllegalArgumentException("This result is too large to sort, search or filter. Reduce it in a step first.");
        }
        List<String> names = new ArrayList<>();
        long skipped = 0;
        long position = 0;
        long bytes = 0;
        for (Part part : manifest.parts()) {
            boolean before = position + part.rows() <= query.offset();
            if (!wholeResult && before) {
                skipped += part.rows();
            } else if (wholeResult || names.isEmpty() || position < query.offset() + query.limit()) {
                names.add(part.name());
                bytes += part.bytes();
            }
            position += part.rows();
        }
        if (names.isEmpty()) {
            return new ResultPage(manifest.columns(), List.of(), manifest.rows(), ignored(query.filters(), manifest));
        }
        DatasetReader.Query rest = new DatasetReader.Query(query.offset() - skipped, query.limit(), query.sortBy(), query.descending(), query.search(), filters);
        DatasetReader.Page page = read(List.of(new ResultCache.Wanted(path, names, bytes)), files -> reader().page(files.getFirst(), manifest.columns(), rest));
        return new ResultPage(manifest.columns(), page.rows().stream().map(ResultService::safeForBrowser).toList(),
                wholeResult ? page.total() : manifest.rows(), ignored(query.filters(), manifest));
    }

    /** One filter covers a whole page of a tool, and some results may not have its column. */
    private static List<Filter> usable(List<Filter> filters, Manifest manifest) {
        return filters.stream().filter(f -> has(manifest, f)).toList();
    }

    private static List<String> ignored(List<Filter> filters, Manifest manifest) {
        return filters.stream().filter(f -> !has(manifest, f)).map(Filter::column).distinct().toList();
    }

    private static boolean has(Manifest manifest, Filter filter) {
        return manifest.columns().stream().anyMatch(c -> c.name().equals(filter.column()));
    }

    /** Calculates over a whole result. Columns are the groups followed by the measures. */
    public ResultPage summary(String path, Summary summary) {
        Manifest manifest = rows(path);
        if (manifest.bytes() > maxSortBytes) {
            throw new IllegalArgumentException("This result is too large to chart. Reduce it in a step first.");
        }
        Summary usable = new Summary(summary.groupBy(), summary.measures(), summary.limit(), usable(summary.filters(), manifest));
        DatasetReader.Page page = read(List.of(whole(path, manifest)), files -> reader().summarise(files.getFirst(), manifest.columns(), usable));
        List<Column> columns = Stream.concat(summary.groupBy().stream(), summary.measures().stream().map(Summary.Measure::column))
                .map(name -> column(manifest, name)).toList();
        return new ResultPage(columns, page.rows().stream().map(ResultService::safeForBrowser).toList(), page.total(), ignored(summary.filters(), manifest));
    }

    /** Writes a result to a response as a file. Problems are found before the first byte is sent. */
    public void export(String path, DatasetReader.Query query, ResultFile.Format format, Map<String, String> about, HttpServletResponse response,
            Runnable sending) throws IOException {
        long total = page(path, query).total();
        if (total > format.maxRows) {
            throw new IllegalArgumentException("This has %,d rows, and the file can hold %,d. Filter or search first.".formatted(total, format.maxRows));
        }
        Manifest manifest = rows(path);
        DatasetReader.Query usable = new DatasetReader.Query(0, 1, query.sortBy(), query.descending(), query.search(), usable(query.filters(), manifest));
        cache.read(ResultCache.Kind.FILE, List.of(whole(path, manifest)), files -> {
            sending.run();
            response.setContentType(format.mediaType);
            response.setHeader("Content-Disposition", "attachment");
            ResultFile.write(format, manifest.columns(), files.getFirst().isEmpty() ? row -> { }
                    : row -> reader().forEachMatch(files.getFirst(), manifest.columns(), usable, row), about, response.getOutputStream());
            return null;
        });
    }

    /** Compares the same step of two runs. */
    public ResultPage compare(String before, String after, Comparison comparison) {
        Manifest old = rows(before);
        Manifest now = rows(after);
        if (old.bytes() + now.bytes() > maxSortBytes) {
            throw new IllegalArgumentException("These results are too large to compare. Reduce them in a step first.");
        }
        if (old.parts().isEmpty() || now.parts().isEmpty()) {
            throw new IllegalArgumentException("One of the results has no rows");
        }
        List<String> wanted = Stream.concat(comparison.keys().stream(), comparison.measures().stream()).toList();
        for (String name : wanted) {
            if (old.columns().stream().noneMatch(c -> c.name().equals(name))) {
                throw new IllegalArgumentException("The earlier result has no column '" + name + "'");
            }
        }
        DatasetReader.Page page = read(List.of(whole(before, old), whole(after, now)),
                files -> reader().compare(files.getFirst(), files.getLast(), now.columns(), comparison));
        List<Column> columns = new ArrayList<>();
        comparison.keys().forEach(name -> columns.add(column(now, name)));
        for (String name : comparison.measures()) {
            Column measure = column(now, name);
            Stream.of(" before", " after", " change").forEach(part -> columns.add(new Column(name + part, measure.type(), measure.scale())));
        }
        return new ResultPage(columns, page.rows().stream().map(ResultService::safeForBrowser).toList(), page.total(), List.of());
    }

    private static Column column(Manifest manifest, String name) {
        return manifest.columns().stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
    }

    /** A whole result, for showing the query of a step that reads it. */
    public QueryTable table(String path, String step) {
        Manifest manifest = store.manifest(path);
        // Checked here as well, so that a result that is too large is not downloaded first.
        ResultStore.requireSmall(step, manifest);
        return read(List.of(whole(path, manifest)), files -> ResultStore.table(manifest, files.getFirst(), cache.folder()));
    }

    public List<Column> columns(String path) {
        return rows(path).columns();
    }

    /** A document has no columns, and is not something that can be shown as rows. */
    private Manifest rows(String path) {
        Manifest manifest = store.manifest(path);
        if (manifest.columns().isEmpty()) {
            throw new IllegalArgumentException("This step makes a document. Download it to see it");
        }
        return manifest;
    }

    /** Sends a document that a run made. Returns its format. */
    public void sendDocument(String path, HttpServletResponse response, Consumer<DocumentFormat> sending) throws IOException {
        Manifest manifest = store.manifest(path);
        if (!manifest.columns().isEmpty()) {
            throw new IllegalArgumentException("This step does not make a document");
        }
        String name = manifest.parts().getFirst().name();
        DocumentFormat format = DocumentFormat.ofFile(name);
        cache.read(ResultCache.Kind.FILE, List.of(whole(path, manifest)), files -> {
            sending.accept(format);
            Path file = files.getFirst().getFirst();
            response.setContentType(format.mediaType);
            response.setContentLengthLong(Files.size(file));
            response.setHeader("Content-Disposition", ContentDisposition.attachment().filename(name, StandardCharsets.UTF_8).build().toString());
            Files.copy(file, response.getOutputStream());
            return null;
        });
    }

    private static ResultCache.Wanted whole(String path, Manifest manifest) {
        return new ResultCache.Wanted(path, manifest.parts().stream().map(Part::name).toList(), manifest.bytes());
    }

    private DatasetReader reader() {
        return new DatasetReader(cache.folder());
    }

    private <T> T read(List<ResultCache.Wanted> results, ResultCache.Reader<T> reader) {
        try {
            return cache.read(ResultCache.Kind.PAGE, results, reader);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read a stored result", e);
        }
    }

    /** Browsers round large numbers and decimals, so those are sent as text. */
    private static List<Object> safeForBrowser(List<Object> row) {
        List<Object> safe = new ArrayList<>(row.size());
        for (Object value : row) {
            safe.add(switch (value) {
                case BigDecimal decimal -> decimal.toPlainString();
                case Long number when Math.abs(number) > MAX_SAFE_INTEGER -> number.toString();
                case null, default -> value;
            });
        }
        return safe;
    }
}
