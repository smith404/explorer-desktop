// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.query.TemplateNode.Assign;
import com.explorerdesktop.engine.query.TemplateNode.Choice;
import com.explorerdesktop.engine.query.TemplateNode.Loop;
import com.explorerdesktop.engine.query.TemplateNode.Output;
import com.explorerdesktop.engine.query.TemplateNode.Text;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A query with Liquid tags. Unlike ordinary Liquid, a value is never pasted into the text: each <code>{{ value }}</code>
 * leaves a mark that later becomes a query parameter, or a quoted name if it went through {@code column} or
 * {@code table}. So nothing a user enters can change what a query does.
 */
public final class QueryTemplate {

    private static final String NAME = "t__";
    /** Starts a mark. In DAX a mark is also how the parameter is written. */
    static final String MARK = "@" + NAME;
    /** Finds a mark, and the name of its value. */
    static final Pattern MARKED = Pattern.compile("@(" + NAME + "\\d+)");
    /** Set by the application inside a loop. */
    static final String LOOP = "forloop";
    private static final int MAX_LENGTH = 1_000_000;
    private static final int MAX_TURNS = 100_000;
    private final List<TemplateNode> nodes;

    /**
     * Text with marks.
     *
     * @param marks the value behind each mark, by name
     */
    record Rendered(String text, Map<String, Object> marks) {
    }

    private QueryTemplate(List<TemplateNode> nodes) {
        this.nodes = nodes;
    }

    /** @throws IllegalArgumentException if a tag is wrong, with its line number */
    public static QueryTemplate parse(String text) {
        return new QueryTemplate(new TemplateParser(text, false).parse());
    }

    /** Everything the template reads, whichever branches would be used. */
    public List<TemplateUse> uses() {
        return TemplateUses.of(nodes);
    }

    /** The query with every branch kept and a mark for each value, for checks that do not need the values. */
    String outline() {
        StringBuilder out = new StringBuilder();
        outline(nodes, out);
        return out.toString();
    }

    private static void outline(List<TemplateNode> nodes, StringBuilder out) {
        for (TemplateNode node : nodes) {
            switch (node) {
                case Text text -> out.append(text.text());
                case Output output -> out.append(MARK).append(output.line());
                case Choice choice -> choice.branches().forEach(b -> outline(b.body(), out));
                case Loop loop -> outline(loop.body(), out);
                case Assign ignored -> { }
            }
        }
    }

    Rendered render(Map<String, Object> values) {
        Marks marks = new Marks();
        new TemplateRenderer(values, marks, MAX_TURNS).render(nodes);
        return new Rendered(marks.text.toString(), marks.values);
    }

    /** Leaves a mark in the text for each value. */
    private static final class Marks implements TemplateTarget {

        private final StringBuilder text = new StringBuilder();
        private final Map<String, Object> values = new LinkedHashMap<>();

        @Override
        public void text(String part) {
            text.append(part);
            requireShort();
        }

        @Override
        public void value(Object value) {
            String name = NAME + (values.size() + 1);
            values.put(name, value);
            text.append('@').append(name);
            requireShort();
        }

        private void requireShort() {
            if (text.length() > MAX_LENGTH) {
                throw new IllegalArgumentException("The template makes a query that is too long");
            }
        }
    }
}
