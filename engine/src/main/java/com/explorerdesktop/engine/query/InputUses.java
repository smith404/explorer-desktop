// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.PdfLayout;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.query.TemplateNode.Assign;
import com.explorerdesktop.engine.query.TemplateNode.Branch;
import com.explorerdesktop.engine.query.TemplateNode.Choice;
import com.explorerdesktop.engine.query.TemplateNode.Comparison;
import com.explorerdesktop.engine.query.TemplateNode.Condition;
import com.explorerdesktop.engine.query.TemplateNode.Expression;
import com.explorerdesktop.engine.query.TemplateNode.FilterKind;
import com.explorerdesktop.engine.query.TemplateNode.Literal;
import com.explorerdesktop.engine.query.TemplateNode.Loop;
import com.explorerdesktop.engine.query.TemplateNode.Operand;
import com.explorerdesktop.engine.query.TemplateNode.Output;
import com.explorerdesktop.engine.query.TemplateNode.Path;
import com.explorerdesktop.engine.query.TemplateNode.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Follows each choice from the page into the steps that use it. */
public final class InputUses {

    /** What a query has just before a single value. */
    private static final Pattern COMPARES = Pattern.compile("(?:[=<>]|\\bLIKE)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern IN_SCRIPT = Pattern.compile("\\binputs(?:\\??\\.(\\w+)|\\[\\s*['\"](\\w+)['\"]\\s*])");
    private final String step;
    /** In a path, an equals sign is only part of a name. */
    private final boolean path;
    private final List<InputUse> found = new ArrayList<>();

    private InputUses(StepSpec step) {
        this.step = step.id();
        this.path = step.type() == StepType.STORAGE;
    }

    /** Steps whose text cannot be read are left out, because the other checks explain what is wrong with them. */
    public static List<InputUse> of(ToolDefinition tool) {
        return tool.steps().stream().filter(s -> s.id() != null && s.type() != null).flatMap(s -> of(s).stream()).distinct().toList();
    }

    private static List<InputUse> of(StepSpec step) {
        InputUses uses = new InputUses(step);
        try {
            switch (step.type()) {
                case SQL, DAX, STORAGE -> uses.query(step);
                case SCRIPT -> uses.script(step.code());
                case DOCUMENT -> uses.document(step);
                case LIST -> { }
            }
        } catch (IllegalArgumentException _) {
            return List.of();
        }
        return uses.found;
    }

    private void add(String name, int line, boolean guarded, boolean compared) {
        found.add(new InputUse(step, name, line, guarded, compared));
    }

    private static int lineOf(String code, String text) {
        return 1 + (int) code.substring(0, Math.max(0, code.indexOf(text))).chars().filter(c -> c == '\n').count();
    }

    private void script(String code) {
        Matcher matcher = IN_SCRIPT.matcher(code);
        while (matcher.find()) {
            // Whether a script copes with an empty choice cannot be told from its text.
            add(matcher.group(1) == null ? matcher.group(2) : matcher.group(1), lineOf(code.substring(0, matcher.end()), matcher.group()), true, false);
        }
    }

    /** A document shows nothing where nothing was chosen, which is not a mistake. */
    private void document(StepSpec document) {
        TextTemplate.parse(document.code()).uses().forEach(u -> add(u.name(), u.line(), true, false));
        PdfLayout layout = document.layout();
        if (layout != null) {
            Stream<String> texts = Stream.concat(Stream.of(layout.header(), layout.footer()), layout.blocks().stream()
                    .flatMap(b -> Stream.concat(Stream.of(b.text()), b.figures().stream().flatMap(f -> Stream.of(f.label(), f.text())))));
            texts.filter(Objects::nonNull).flatMap(t -> TextTemplate.parse(t).uses().stream()).forEach(u -> add(u.name(), 0, true, false));
        }
    }

    private void query(StepSpec query) {
        collect(new TemplateParser(query.code(), path).parse(), new HashMap<>(), Set.of());
    }

    /**
     * @param known names made by the template itself, and where each one's value comes from
     * @param sure what must have a value for this part to be used
     */
    private void collect(List<TemplateNode> nodes, Map<String, Path> known, Set<String> sure) {
        String before = "";
        for (TemplateNode node : nodes) {
            switch (node) {
                case Text ignored -> { }
                case Output output -> output(output, known, sure, COMPARES.matcher(before).find());
                case Assign assign -> {
                    read(assign.value().operand(), known, assign.line());
                    known.put(assign.name(), TemplateUses.origin(assign.value().operand(), known));
                }
                case Choice choice -> choose(choice, known, sure);
                case Loop loop -> {
                    read(loop.list().operand(), known, loop.line());
                    Path list = TemplateUses.origin(loop.list().operand(), known);
                    Map<String, Path> inner = new HashMap<>(known);
                    inner.put(loop.item(), list);
                    inner.put(QueryTemplate.LOOP, null);
                    collect(loop.body(), inner, list == null ? sure : with(sure, Set.of(list.root())));
                }
            }
            before = node instanceof Text text ? text.text() : "";
        }
    }

    /** Asking about a value, or repeating over it, is safe when there is none. */
    private void read(Operand operand, Map<String, Path> known, int line) {
        Path origin = TemplateUses.origin(operand, known);
        if (origin != null) {
            add(origin.root(), line, true, false);
        }
    }

    private void output(Output output, Map<String, Path> known, Set<String> sure, boolean compared) {
        Expression value = output.value();
        Path origin = TemplateUses.origin(value.operand(), known);
        if (origin != null) {
            boolean counted = origin.parts().contains("size") || value.filters().stream().anyMatch(f -> f.kind() == FilterKind.SIZE);
            boolean replaced = value.filters().stream().anyMatch(f -> f.kind() == FilterKind.DEFAULT);
            boolean whole = !path && origin.parts().isEmpty() && value.filters().isEmpty();
            add(origin.root(), output.line(), counted || replaced || sure.contains(origin.root()), compared && whole);
        }
        value.filters().forEach(f -> read(f.argument(), known, output.line()));
    }

    private void choose(Choice choice, Map<String, Path> known, Set<String> sure) {
        Set<String> otherwise = sure;
        for (Branch branch : choice.branches()) {
            Condition condition = branch.condition();
            if (condition == null) {
                collect(branch.body(), known, otherwise);
                continue;
            }
            condition.comparisons().stream().flatMap(c -> Stream.of(c.left(), c.right() == null ? c.left() : c.right())).distinct()
                    .forEach(o -> read(o, known, choice.line()));
            Set<String> filled = filled(condition, known);
            collect(branch.body(), known, condition.negated() ? otherwise : with(otherwise, filled));
            // After "unless x" fails, x has a value.
            otherwise = condition.negated() ? with(otherwise, filled) : otherwise;
        }
    }

    /** What must have a value for a condition to hold, leaving aside whether it is turned round. */
    private static Set<String> filled(Condition condition, Map<String, Path> known) {
        if (!condition.all() && condition.comparisons().size() > 1) {
            return Set.of();
        }
        Set<String> names = new HashSet<>();
        for (Comparison comparison : condition.comparisons()) {
            Path origin = TemplateUses.origin(comparison.left(), known);
            boolean asksForNothing = "!=".equals(comparison.operator()) != isNothing(comparison.right());
            if (origin != null && (comparison.operator() == null || !asksForNothing)) {
                names.add(origin.root());
            }
        }
        return names;
    }

    private static boolean isNothing(Operand operand) {
        return operand instanceof Literal literal && literal.value() == null;
    }

    private static Set<String> with(Set<String> some, Set<String> more) {
        Set<String> all = new HashSet<>(some);
        all.addAll(more);
        return all;
    }
}
