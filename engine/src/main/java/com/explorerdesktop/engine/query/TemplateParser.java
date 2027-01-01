// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.query.TemplateNode.Assign;
import com.explorerdesktop.engine.query.TemplateNode.Branch;
import com.explorerdesktop.engine.query.TemplateNode.Choice;
import com.explorerdesktop.engine.query.TemplateNode.Comparison;
import com.explorerdesktop.engine.query.TemplateNode.Condition;
import com.explorerdesktop.engine.query.TemplateNode.Expression;
import com.explorerdesktop.engine.query.TemplateNode.Filter;
import com.explorerdesktop.engine.query.TemplateNode.FilterKind;
import com.explorerdesktop.engine.query.TemplateNode.Literal;
import com.explorerdesktop.engine.query.TemplateNode.Loop;
import com.explorerdesktop.engine.query.TemplateNode.Operand;
import com.explorerdesktop.engine.query.TemplateNode.Output;
import com.explorerdesktop.engine.query.TemplateNode.Path;
import com.explorerdesktop.engine.query.TemplateNode.Text;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Reads the part of the Liquid language that queries need. */
final class TemplateParser {

    private static final Pattern WORD = Pattern.compile("'[^']*'|\"[^\"]*\"|-?\\d+(?:\\.\\d+)?|[A-Za-z_]\\w*|[=!<>]=|\\S");
    private static final Set<String> OPERATORS = Set.of("==", "!=", "<", ">", "<=", ">=", "contains");
    private static final int MAX_DEPTH = 20;
    private final String text;
    private final boolean document;
    private int position;
    private int line = 1;
    private int depth;
    /** The tag that ended the block being read, such as {@code endif}. */
    private Tag end;

    /** @param words what follows the name */
    private record Tag(String name, Words words, int line) {
    }

    /** @param document true for a document, which writes values out, and false for a query, which sends them as parameters */
    TemplateParser(String text, boolean document) {
        this.text = text;
        this.document = document;
    }

    List<TemplateNode> parse() {
        List<TemplateNode> nodes = block(Set.of(), null);
        return List.copyOf(nodes);
    }

    /** Reads until one of the closing tags, or to the end of the text if there are none. */
    private List<TemplateNode> block(Set<String> closing, Tag opened) {
        if (++depth > MAX_DEPTH) {
            throw problem(line, "tags are nested too deeply");
        }
        List<TemplateNode> nodes = new ArrayList<>();
        while (position < text.length()) {
            int open = nextOpening();
            if (open > position) {
                nodes.add(new Text(take(open)));
            }
            if (position < text.length()) {
                Tag tag = text.charAt(position + 1) == '{' ? output(nodes) : tag();
                if (tag != null && closing.contains(tag.name())) {
                    end = tag;
                    depth--;
                    return nodes;
                }
                if (tag != null) {
                    nodes.addAll(statement(tag));
                }
            }
        }
        if (opened != null) {
            throw problem(opened.line(), "'" + opened.name() + "' is never closed");
        }
        return nodes;
    }

    private int nextOpening() {
        int open = position;
        while (open < text.length() - 1 && !(text.charAt(open) == '{' && (text.charAt(open + 1) == '{' || text.charAt(open + 1) == '%'))) {
            open++;
        }
        // In {{{ x }}} the outer braces belong to the query, as in the DAX list {@a, @b}.
        while (text.startsWith("{{{", open)) {
            open++;
        }
        return open >= text.length() - 1 ? text.length() : open;
    }

    private String take(int to) {
        String taken = text.substring(position, to);
        line += (int) taken.chars().filter(c -> c == '\n').count();
        position = to;
        return taken;
    }

    /** Reads what is between the marks. Dashes, which remove spaces in Liquid, are allowed and ignored. */
    private String inside(String close) {
        int from = position + 2;
        int to = text.indexOf(close, from);
        if (to < 0) {
            throw problem(line, "'" + text.substring(position, from) + "' is never closed");
        }
        String content = text.substring(from, to).strip();
        take(to + 2);
        content = content.startsWith("-") && !content.matches("(?s)-\\d.*") ? content.substring(1) : content;
        return content.endsWith("-") ? content.substring(0, content.length() - 1) : content;
    }

    private Tag output(List<TemplateNode> nodes) {
        int start = line;
        Words words = new Words(inside("}}"), start);
        nodes.add(new Output(expression(words), start));
        words.requireEnd();
        return null;
    }

    private Tag tag() {
        int start = line;
        Words words = new Words(inside("%}"), start);
        return new Tag(words.next(), words, start);
    }

    private List<TemplateNode> statement(Tag tag) {
        return switch (tag.name()) {
            case "if" -> List.of(choice(tag, false));
            case "unless" -> List.of(choice(tag, true));
            case "for" -> List.of(loop(tag));
            case "assign" -> {
                String name = tag.words().name();
                tag.words().expect("=");
                Expression value = expression(tag.words());
                tag.words().requireEnd();
                yield List.of(new Assign(name, value, tag.line()));
            }
            case "comment" -> {
                block(Set.of("endcomment"), tag);
                yield List.of();
            }
            default -> throw problem(tag.line(), "'" + tag.name() + "' cannot be used here. Tags are if, elsif, else, unless, for, assign and comment");
        };
    }

    private Choice choice(Tag tag, boolean negated) {
        String closing = "end" + tag.name();
        List<Branch> branches = new ArrayList<>();
        Condition condition = condition(tag.words(), negated);
        boolean last = false;
        while (!last) {
            branches.add(new Branch(condition, block(condition == null ? Set.of(closing) : Set.of("elsif", "else", closing), tag)));
            last = end.name().equals(closing);
            condition = "elsif".equals(end.name()) ? condition(end.words(), false) : null;
            end.words().requireEnd();
        }
        return new Choice(branches, tag.line());
    }

    private Loop loop(Tag tag) {
        String item = tag.words().name();
        tag.words().expect("in");
        Expression list = expression(tag.words());
        tag.words().requireEnd();
        return new Loop(item, list, block(Set.of("endfor"), tag), tag.line());
    }

    private static Condition condition(Words words, boolean negated) {
        List<Comparison> comparisons = new ArrayList<>();
        String joiner = null;
        do {
            Operand left = operand(words);
            boolean compared = OPERATORS.contains(words.peek());
            comparisons.add(compared ? new Comparison(left, words.next(), operand(words)) : new Comparison(left, null, null));
            if (words.hasNext()) {
                String word = words.next();
                if (!Set.of("and", "or").contains(word) || (joiner != null && !joiner.equals(word))) {
                    throw words.problem("use either 'and' or 'or' between conditions, and a second 'if' inside the first to mix them");
                }
                joiner = word;
            } else {
                return new Condition(comparisons, !"or".equals(joiner), negated);
            }
        } while (true);
    }

    private Expression expression(Words words) {
        Operand operand = operand(words);
        List<Filter> filters = new ArrayList<>();
        while (words.skip("|")) {
            String name = words.name();
            List<FilterKind> allowed = Arrays.stream(FilterKind.values()).filter(k -> k.suits(document)).toList();
            FilterKind kind = allowed.stream().filter(k -> k.word().equals(name)).findFirst().orElseThrow(() -> words.problem(
                    "there is no filter '" + name + "' here. Filters are " + allowed.stream().map(FilterKind::word).collect(Collectors.joining(", "))));
            Operand argument = null;
            if (kind == FilterKind.DEFAULT || kind == FilterKind.FORMAT) {
                words.expect(":");
                argument = operand(words);
            }
            filters.add(new Filter(kind, argument));
        }
        return new Expression(operand, filters);
    }

    private static Operand operand(Words words) {
        String word = words.next();
        char first = word.charAt(0);
        if (first == '\'' || first == '"') {
            return new Literal(unquoted(word, words));
        }
        if (Character.isDigit(first) || word.length() > 1 && first == '-') {
            try {
                return new Literal(word.contains(".") ? InputValues.number(word) : (Object) Long.valueOf(word));
            } catch (NumberFormatException e) {
                throw words.problem("'" + word + "' is not a number");
            }
        }
        return switch (word) {
            case "true" -> new Literal(true);
            case "false" -> new Literal(false);
            case "nil", "null" -> new Literal(null);
            default -> path(word, words);
        };
    }

    private static String unquoted(String word, Words words) {
        if (word.length() < 2) {
            throw words.problem("a quote is never closed");
        }
        return word.substring(1, word.length() - 1);
    }

    /** {@code a.b} or, for names with spaces, {@code a['b c']}. */
    private static Path path(String root, Words words) {
        if (!Character.isLetter(root.charAt(0)) && root.charAt(0) != '_') {
            throw words.problem("'" + root + "' is not expected");
        }
        List<String> parts = new ArrayList<>();
        while (true) {
            if (words.skip(".")) {
                parts.add(words.name());
            } else if (words.skip("[")) {
                parts.add(unquoted(words.next(), words));
                words.expect("]");
            } else {
                return new Path(root, List.copyOf(parts));
            }
        }
    }

    private static IllegalArgumentException problem(int line, String text) {
        return new TemplateException(line, text);
    }

    /** The words inside one tag. */
    private static final class Words {

        private final List<String> all;
        private final int line;
        private int next;

        Words(String content, int line) {
            this.all = WORD.matcher(content).results().map(java.util.regex.MatchResult::group).toList();
            this.line = line;
        }

        boolean hasNext() {
            return next < all.size();
        }

        String peek() {
            return hasNext() ? all.get(next) : "";
        }

        String next() {
            if (!hasNext()) {
                throw problem("something is missing at the end of a tag");
            }
            return all.get(next++);
        }

        boolean skip(String word) {
            boolean found = peek().equals(word);
            next += found ? 1 : 0;
            return found;
        }

        void expect(String word) {
            if (!skip(word)) {
                throw problem("expected '" + word + "'" + (hasNext() ? " but found '" + peek() + "'" : ""));
            }
        }

        String name() {
            String word = next();
            if (!Character.isLetter(word.charAt(0)) && word.charAt(0) != '_') {
                throw problem("expected a name but found '" + word + "'");
            }
            return word;
        }

        void requireEnd() {
            if (hasNext()) {
                throw problem("'" + peek() + "' is not expected");
            }
        }

        IllegalArgumentException problem(String text) {
            return TemplateParser.problem(line, text);
        }
    }
}
