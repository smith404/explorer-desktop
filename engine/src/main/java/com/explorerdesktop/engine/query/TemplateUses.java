// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.query.TemplateNode.Assign;
import com.explorerdesktop.engine.query.TemplateNode.Choice;
import com.explorerdesktop.engine.query.TemplateNode.Comparison;
import com.explorerdesktop.engine.query.TemplateNode.Expression;
import com.explorerdesktop.engine.query.TemplateNode.Loop;
import com.explorerdesktop.engine.query.TemplateNode.Operand;
import com.explorerdesktop.engine.query.TemplateNode.Output;
import com.explorerdesktop.engine.query.TemplateNode.Path;
import com.explorerdesktop.engine.query.TemplateNode.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/** Finds what a template reads from outside itself. */
final class TemplateUses {

    private TemplateUses() {
    }

    static List<TemplateUse> of(List<TemplateNode> nodes) {
        List<TemplateUse> uses = new ArrayList<>();
        collect(nodes, new HashMap<>(), uses);
        return uses;
    }

    /** @param known names made by the template itself, and where each one's value comes from */
    private static void collect(List<TemplateNode> nodes, Map<String, Path> known, List<TemplateUse> uses) {
        for (TemplateNode node : nodes) {
            switch (node) {
                case Text ignored -> { }
                case Output output -> use(output.value(), known, output.line(), uses);
                case Assign assign -> {
                    use(assign.value(), known, assign.line(), uses);
                    known.put(assign.name(), origin(assign.value().operand(), known));
                }
                case Choice choice -> choice.branches().forEach(branch -> {
                    if (branch.condition() != null) {
                        branch.condition().comparisons().stream().flatMap(TemplateUses::operands)
                                .forEach(o -> use(new Expression(o, List.of()), known, choice.line(), uses));
                    }
                    collect(branch.body(), known, uses);
                });
                case Loop loop -> {
                    use(loop.list(), known, loop.line(), uses);
                    Map<String, Path> inner = new HashMap<>(known);
                    inner.put(loop.item(), origin(loop.list().operand(), known));
                    inner.put(QueryTemplate.LOOP, null);
                    collect(loop.body(), inner, uses);
                }
            }
        }
    }

    private static Stream<Operand> operands(Comparison comparison) {
        return comparison.right() == null ? Stream.of(comparison.left()) : Stream.of(comparison.left(), comparison.right());
    }

    private static void use(Expression expression, Map<String, Path> known, int line, List<TemplateUse> uses) {
        Stream.concat(Stream.of(expression.operand()), expression.filters().stream().map(TemplateNode.Filter::argument))
                .map(o -> origin(o, known)).filter(Objects::nonNull)
                .forEach(p -> uses.add(new TemplateUse(p.root(), p.parts(), expression.isName(), line)));
    }

    /** Follows names made by the template back to an input or step. Null for fixed values. */
    static Path origin(Operand operand, Map<String, Path> known) {
        if (!(operand instanceof Path path)) {
            return null;
        }
        if (!known.containsKey(path.root())) {
            return path;
        }
        Path from = known.get(path.root());
        return from == null ? null : new Path(from.root(), Stream.concat(from.parts().stream(), path.parts().stream()).toList());
    }
}
