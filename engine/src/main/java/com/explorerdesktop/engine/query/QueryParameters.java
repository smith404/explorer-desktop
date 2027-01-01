// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.TableValue;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Turns the template of a query or file path into what is sent to the data source. Each value becomes a parameter; see
 * {@link QueryTemplate}. Text inside comments is left alone.
 */
public final class QueryParameters {

    private static final Pattern SAFE_PATH_VALUE = Pattern.compile("[\\w .-]+");
    private static final Pattern OTHER_FOLDER = Pattern.compile("(?:^|/)\\.\\.?(?:/|$)");

    /** Parameters SQL Server accepts in one query, less a few that the driver uses. */
    private static final int MAX_SQL_PARAMETERS = 2_000;
    private static final int MAX_DAX_PARAMETERS = 2_000;
    private static final String BLANK = "BLANK()";

    /**
     * SQL with positional markers and the value for each marker.
     *
     * @param readable the same query with the values written in, to show and to keep as a record
     */
    public record PositionalSql(String sql, List<Object> values, String readable) {
    }

    /** DAX with one named parameter for each single value. */
    public record NamedDax(String dax, Map<String, Object> values, String readable) {
    }

    private QueryParameters() {
    }

    /**
     * Makes the SQL for a set of values. A list becomes {@code ?,?,?} for use in <code>IN ({{ name }})</code>; an
     * empty list matches nothing. A table becomes a row source for use as <code>FROM {{ name }} AS t</code>, whatever its size.
     */
    public static PositionalSql sql(String text, Map<String, Object> inputs) {
        QueryTemplate.Rendered query = prepare(text, inputs, false);
        List<Object> values = new ArrayList<>();
        String sql = replace(query, false, (name, chosen) -> sqlText(chosen, value -> {
            values.add(value);
            return "?";
        }));
        requireAtMost(MAX_SQL_PARAMETERS, values.size());
        return new PositionalSql(sql, values, replace(query, false, (name, chosen) -> sqlText(chosen, ReadableValues::sql)));
    }

    private static String sqlText(Object value, Function<Object, String> bind) {
        return switch (value) {
            case QueryName name -> name.quoted(false);
            case TableValue table -> sqlText(QueryTable.of(table), bind);
            case QueryTable table -> "(SELECT * FROM OPENJSON(" + bind.apply(table.toJson()) + ")" + table.sqlColumns() + ")";
            case QueryTable.Values column -> {
                QueryTable table = column.asTable();
                yield "SELECT " + QueryName.column(column.column().name()) + " FROM OPENJSON(" + bind.apply(table.toJson()) + ")" + table.sqlColumns();
            }
            case Collection<?> list -> list.isEmpty() ? "NULL" : list.stream().map(bind).collect(Collectors.joining(","));
            case null, default -> bind.apply(value);
        };
    }

    /**
     * Makes the DAX for a set of values, each with its own parameter. A list becomes {@code @t__1__1, @t__1__2} for use
     * in <code>IN {{{ name }}}</code>. A table becomes a list of rows for use as <code>{{{ name }}}</code>. Nothing chosen
     * becomes {@code BLANK()}.
     */
    public static NamedDax dax(String text, Map<String, Object> inputs) {
        QueryTemplate.Rendered query = prepare(text, inputs, true);
        Map<String, Object> values = new LinkedHashMap<>();
        String dax = replace(query, true, (name, chosen) -> daxText(name, chosen, (parameter, value) -> {
            values.put(parameter, value);
            return "@" + parameter;
        }));
        requireAtMost(MAX_DAX_PARAMETERS, values.size());
        return new NamedDax(dax, values, replace(query, true,
                (name, chosen) -> daxText(name, chosen, (parameter, value) -> ReadableValues.dax(value))));
    }

    private static String daxText(String name, Object value, BiFunction<String, Object, String> bind) {
        return switch (value) {
            case QueryName quoted -> quoted.quoted(true);
            case TableValue table -> daxText(name, QueryTable.of(table), bind);
            case QueryTable table when table.rows().isEmpty() ->
                "(" + String.join(", ", Collections.nCopies(table.columns().size(), BLANK)) + ")";
            case QueryTable table -> {
                List<String> rows = new ArrayList<>();
                for (Map<String, Object> row : table.rows()) {
                    List<Object> cells = table.columns().stream().map(c -> row.get(c.name())).toList();
                    rows.add("(" + daxList(name + "__" + (rows.size() + 1), cells, bind) + ")");
                }
                yield String.join(", ", rows);
            }
            case QueryTable.Values column -> daxText(name, column.items(), bind);
            case Collection<?> list -> list.isEmpty() ? BLANK : daxList(name, list, bind);
            case null, default -> bind.apply(name, value);
        };
    }

    private static String daxList(String name, Collection<?> list, BiFunction<String, Object, String> bind) {
        List<String> names = new ArrayList<>();
        for (Object value : list) {
            names.add(bind.apply(name + "__" + (names.size() + 1), value));
        }
        return String.join(", ", names);
    }

    private static QueryTemplate.Rendered prepare(String text, Map<String, Object> inputs, boolean dax) {
        QueryTemplate.Rendered rendered = QueryTemplate.parse(text).render(inputs);
        requireNotQuoted(rendered.text(), dax);
        return rendered;
    }

    /** Checks a template before there are any values. */
    public static void check(String text, boolean dax) {
        requireNotQuoted(QueryTemplate.parse(text).outline(), dax);
    }

    /** Inside quotes a mark would be left as text, and the query would quietly look for the wrong thing. */
    private static void requireNotQuoted(String text, boolean dax) {
        int i = 0;
        while (i < text.length()) {
            int end = skipLiteral(text, i, dax);
            if (end > i && "'\"[".indexOf(text.charAt(i)) >= 0) {
                String quoted = text.substring(i, end);
                if (QueryTemplate.MARKED.matcher(quoted).find()) {
                    throw new IllegalArgumentException("Take the quotes or brackets away from around " + QueryTemplate.MARKED.matcher(quoted)
                            .replaceAll("{{ }}") + ". The application adds what is needed");
                }
            }
            i = Math.max(end, i + 1);
        }
    }

    private static void requireAtMost(int limit, int count) {
        if (count > limit) {
            throw new IllegalArgumentException(
                    "This query was given %,d values but can take %,d. Choose fewer."
                            .formatted(count, limit));
        }
    }

    /** Fills in a storage path. Values cannot introduce extra folders. */
    public static String path(String template, Map<String, Object> inputs) {
        StringBuilder out = new StringBuilder();
        TextTemplate.parse(template).render(inputs, new TemplateTarget() {
            @Override
            public void text(String text) {
                out.append(text);
            }

            @Override
            public void value(Object value) {
                String part = InputValues.text(PlainValues.single(value));
                if (part == null || part.isBlank()) {
                    throw new IllegalArgumentException("a part of the file path is empty");
                }
                if (!SAFE_PATH_VALUE.matcher(part).matches()) {
                    throw new IllegalArgumentException("'" + part + "' cannot be part of a file path");
                }
                out.append(part);
            }
        });
        if (OTHER_FOLDER.matcher(out).find()) {
            throw new IllegalArgumentException("A file path cannot have '.' or '..' as a folder");
        }
        return out.toString();
    }

    /** Puts something in place of each mark that is not in a comment. */
    private static String replace(QueryTemplate.Rendered query, boolean dax, BiFunction<String, Object, String> replacement) {
        String text = query.text();
        Matcher mark = QueryTemplate.MARKED.matcher(text);
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < text.length()) {
            int end = skipLiteral(text, i, dax);
            if (end == i && text.startsWith(QueryTemplate.MARK, i) && mark.find(i)) {
                String name = mark.group(1);
                out.append(replacement.apply(name, query.marks().get(name)));
                i = mark.end();
            } else {
                end = Math.max(end, i + 1);
                out.append(text, i, end);
                i = end;
            }
        }
        return out.toString();
    }

    /** Returns the end of a string, quoted name or comment starting at {@code i}, or {@code i} if none does. */
    static int skipLiteral(String text, int i, boolean dax) {
        char c = text.charAt(i);
        if (c == '\'' || c == '"') {
            return closing(text, i, c);
        }
        if (c == '[') {
            return closing(text, i, ']');
        }
        if (text.startsWith("--", i) || (dax && text.startsWith("//", i))) {
            int newline = text.indexOf('\n', i);
            return newline < 0 ? text.length() : newline;
        }
        if (text.startsWith("/*", i)) {
            int close = text.indexOf("*/", i + 2);
            return close < 0 ? text.length() : close + 2;
        }
        return i;
    }

    /** A doubled closing character is an escape, not the end. */
    private static int closing(String text, int start, char close) {
        int i = start + 1;
        while (i < text.length()) {
            if (text.charAt(i) == close) {
                if (i + 1 < text.length() && text.charAt(i + 1) == close) {
                    i++;
                } else {
                    return i + 1;
                }
            }
            i++;
        }
        return text.length();
    }
}
