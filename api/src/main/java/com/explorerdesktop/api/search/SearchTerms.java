// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.search;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The words that matter in what someone typed. */
final class SearchTerms {

    private static final int MAX_TERMS = 8;
    private static final int MAX_LENGTH = 50;
    private static final int SNIPPET_LENGTH = 180;
    private static final int SNIPPET_BEFORE = 50;
    private static final Set<String> COMMON = Set.of("a", "an", "and", "are", "can", "do", "does", "for", "from", "how", "i", "in", "is", "it",
            "my", "of", "on", "or", "the", "to", "what", "where", "with");

    private SearchTerms() {
    }

    static List<String> parse(String query) {
        List<String> words = Arrays.stream(query.toLowerCase(Locale.ROOT).split("[\\s,;:?!\"()]"))
                .filter(w -> !w.isBlank()).map(w -> w.length() > MAX_LENGTH ? w.substring(0, MAX_LENGTH) : w).distinct().toList();
        List<String> useful = words.stream().filter(w -> !COMMON.contains(w)).toList();
        return (useful.isEmpty() ? words : useful).stream().limit(MAX_TERMS).toList();
    }

    /** Makes a word match itself in a LIKE pattern that uses a backslash as its escape character. */
    static String escape(String term) {
        return term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_").replace("[", "\\[");
    }

    /** The same scoring as the query in {@link SearchService}. Zero if any word is missing. */
    static int score(String phrase, List<String> terms, SystemPage page) {
        int total = page.title.equalsIgnoreCase(phrase) ? 100 : 0;
        for (String term : terms) {
            int score = score(term, page);
            if (score == 0) {
                return 0;
            }
            total += score;
        }
        return total;
    }

    private static int score(String term, SystemPage page) {
        String title = " " + page.title.toLowerCase(Locale.ROOT);
        if (title.contains(" " + term)) {
            return 8;
        }
        if (title.contains(term)) {
            return 5;
        }
        if (page.keywords.contains(term)) {
            return 4;
        }
        return page.description.toLowerCase(Locale.ROOT).contains(term) ? 2 : 0;
    }

    /** The part of a page around the first word found. Null if no word is in it. */
    static String snippet(String body, List<String> terms) {
        if (body == null) {
            return null;
        }
        String text = body.replaceAll("\\s+", " ").trim();
        String lower = text.toLowerCase(Locale.ROOT);
        int found = terms.stream().mapToInt(lower::indexOf).filter(i -> i >= 0).min().orElse(-1);
        if (found < 0) {
            return null;
        }
        int start = found <= SNIPPET_BEFORE ? 0 : text.indexOf(' ', found - SNIPPET_BEFORE) + 1;
        int end = Math.min(text.length(), start + SNIPPET_LENGTH);
        return (start > 0 ? "…" : "") + text.substring(start, end) + (end < text.length() ? "…" : "");
    }
}
