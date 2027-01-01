// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Finds what templates most often get wrong when some choices are empty: words left with nothing to work on, such as
 * {@code WHERE AND}, and brackets that do not match. The data source still has the last word on the rest.
 */
public final class QueryShape {

    private static final String END = "";
    /** Stands for a value, a quoted name or an operator. */
    private static final String OTHER = "?";
    private static final Map<Character, Character> PAIRS = Map.of(')', '(', '}', '{');
    /** Words that need something after them, which cannot be one of {@link #STOPS}. */
    private static final Set<String> NEED_MORE = Set.of("WHERE", "AND", "OR", "NOT", "HAVING", "ON", "BY", "SELECT", "FROM", "JOIN", "IN", "&&", "||", ",");
    private static final Set<String> STOPS = Set.of("WHERE", "AND", "OR", "GROUP", "ORDER", "HAVING", "UNION", "FROM", ")", "}", ",", "&&", "||", END);
    private static final Set<String> NOT_FIRST = Set.of(",", "AND", "OR", "&&", "||");

    private QueryShape() {
    }

    /** What is wrong with a query that is ready to run, if this can tell. */
    public static Optional<String> problem(String query, boolean dax) {
        List<String> words = words(query, dax);
        Deque<Character> open = new ArrayDeque<>();
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            String next = i + 1 < words.size() ? words.get(i + 1) : END;
            Character opening = word.length() == 1 ? PAIRS.get(word.charAt(0)) : null;
            if ("(".equals(word) || "{".equals(word)) {
                open.push(word.charAt(0));
            } else if (opening != null && (open.isEmpty() || !open.pop().equals(opening))) {
                return Optional.of("A closing '%s' has nothing to close".formatted(word));
            }
            Optional<String> gap = gap(word, next, dax);
            if (gap.isPresent()) {
                return gap;
            }
        }
        return open.isEmpty() ? Optional.empty() : Optional.of("A '%s' is never closed".formatted(open.peek()));
    }

    private static Optional<String> gap(String word, String next, boolean dax) {
        // DAX lets some arguments be left out, and has columns and functions with these names.
        boolean needsMore = dax ? "&&".equals(word) || "||".equals(word) : NEED_MORE.contains(word);
        boolean stops = STOPS.contains(next) && !(dax && next.length() > 2);
        if (needsMore && stops) {
            return Optional.of(END.equals(next) ? "The query ends after '%s'".formatted(word) : "'%s' is followed by '%s'".formatted(word, next));
        }
        if ("(".equals(word) && !dax && NOT_FIRST.contains(next)) {
            return Optional.of("A bracket starts with '%s'".formatted(next));
        }
        return Optional.empty();
    }

    /** The query without comments, and with one mark for each piece of text or quoted name. */
    private static List<String> words(String query, boolean dax) {
        List<String> words = new ArrayList<>();
        int i = 0;
        while (i < query.length()) {
            char c = query.charAt(i);
            int end = QueryParameters.skipLiteral(query, i, dax);
            if (end > i) {
                if ("'\"[".indexOf(c) >= 0) {
                    words.add(OTHER);
                }
            } else if (Character.isLetterOrDigit(c) || c == '_') {
                end = i;
                while (end < query.length() && (Character.isLetterOrDigit(query.charAt(end)) || query.charAt(end) == '_')) {
                    end++;
                }
                words.add(query.substring(i, end).toUpperCase(Locale.ROOT));
            } else if (query.startsWith("&&", i) || query.startsWith("||", i)) {
                end = i + 2;
                words.add(query.substring(i, end));
            } else {
                end = i + 1;
                if (!Character.isWhitespace(c)) {
                    words.add("(){},".indexOf(c) >= 0 ? String.valueOf(c) : c == ';' ? END : OTHER);
                }
            }
            i = end;
        }
        while (!words.isEmpty() && END.equals(words.getLast())) {
            words.removeLast();
        }
        return words;
    }
}
