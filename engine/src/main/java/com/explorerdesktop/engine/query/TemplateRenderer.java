// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import com.explorerdesktop.engine.model.InputValues;
import com.explorerdesktop.engine.model.TableValue;
import com.explorerdesktop.engine.query.TemplateNode.Assign;
import com.explorerdesktop.engine.query.TemplateNode.Branch;
import com.explorerdesktop.engine.query.TemplateNode.Choice;
import com.explorerdesktop.engine.query.TemplateNode.Comparison;
import com.explorerdesktop.engine.query.TemplateNode.Condition;
import com.explorerdesktop.engine.query.TemplateNode.Expression;
import com.explorerdesktop.engine.query.TemplateNode.Filter;
import com.explorerdesktop.engine.query.TemplateNode.Literal;
import com.explorerdesktop.engine.query.TemplateNode.Loop;
import com.explorerdesktop.engine.query.TemplateNode.Operand;
import com.explorerdesktop.engine.query.TemplateNode.Output;
import com.explorerdesktop.engine.query.TemplateNode.Path;
import com.explorerdesktop.engine.query.TemplateNode.Text;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** Fills in a template once. */
final class TemplateRenderer {

    private final Map<String, Object> names;
    private final TemplateTarget target;
    private final int maxTurns;
    private int turns;

    TemplateRenderer(Map<String, Object> values, TemplateTarget target, int maxTurns) {
        this.names = new HashMap<>(values);
        this.target = target;
        this.maxTurns = maxTurns;
    }

    void render(List<TemplateNode> nodes) {
        for (TemplateNode node : nodes) {
            switch (node) {
                case Text text -> target.text(text.text());
                case Output output -> atLine(output.line(), () -> write(output.value()));
                case Assign assign -> atLine(assign.line(), () -> names.put(assign.name(), evaluate(assign.value())));
                case Choice choice -> choose(choice);
                case Loop loop -> repeat(loop);
            }
        }
    }

    private static void atLine(int line, Runnable action) {
        try {
            action.run();
        } catch (TemplateException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new TemplateException(line, e.getMessage(), e);
        }
    }

    private void write(Expression expression) {
        Object value = evaluate(expression);
        if (value instanceof Map<?, ?> row) {
            throw new IllegalArgumentException("'%s' is a whole row. Choose one of its columns: %s".formatted(expression.operand(), row.keySet()));
        }
        target.value(value);
    }

    private void choose(Choice choice) {
        Branch[] chosen = new Branch[1];
        atLine(choice.line(), () -> chosen[0] = choice.branches().stream()
                .filter(b -> b.condition() == null || holds(b.condition())).findFirst().orElse(null));
        if (chosen[0] != null) {
            render(chosen[0].body());
        }
    }

    private void repeat(Loop loop) {
        List<Object> items = new ArrayList<>();
        atLine(loop.line(), () -> items.addAll(items(evaluate(loop.list()))));
        if (items.isEmpty() && target.fillsOnce(loop.body().getFirst() instanceof Text text ? text.text() : "")) {
            items.add(null);
        }
        Map<String, Object> before = new HashMap<>(names);
        int count = items.size();
        for (int i = 0; i < count; i++) {
            if (++turns > maxTurns) {
                throw new TemplateException(loop.line(), "the loop repeats too many times");
            }
            names.put(loop.item(), items.get(i));
            names.put(QueryTemplate.LOOP, Map.of("index", (long) i + 1, "first", i == 0, "last", i == count - 1));
            target.enter(i);
            render(loop.body());
            target.leave();
        }
        for (String name : List.of(loop.item(), QueryTemplate.LOOP)) {
            if (before.containsKey(name)) {
                names.put(name, before.get(name));
            } else {
                names.remove(name);
            }
        }
    }

    private static List<?> items(Object value) {
        return switch (value) {
            case null -> List.of();
            case Collection<?> list -> new ArrayList<>(list);
            case TableValue table -> table.rows();
            case QueryTable table -> table.rows();
            case QueryTable.Values column -> column.items();
            default -> throw new IllegalArgumentException("only a list or table can be repeated over");
        };
    }

    private Object evaluate(Expression expression) {
        Object value = evaluate(expression.operand());
        for (Filter filter : expression.filters()) {
            value = switch (filter.kind()) {
                case COLUMN -> new QueryName(InputValues.text(value), false);
                case TABLE -> new QueryName(InputValues.text(value), true);
                case SIZE -> part(value, "size");
                case FIRST -> part(value, "first");
                case LAST -> part(value, "last");
                case DEFAULT -> hasValue(value) ? value : evaluate(filter.argument());
                case FORMAT -> PlainValues.formatted(value, InputValues.text(evaluate(filter.argument())));
                case SUM -> PlainValues.sum(value);
            };
        }
        return value;
    }

    private Object evaluate(Operand operand) {
        return switch (operand) {
            case Literal literal -> literal.value();
            case Path path -> {
                if (!names.containsKey(path.root())) {
                    throw new IllegalArgumentException("there is no input or linked step called '" + path.root() + "'");
                }
                Object value = names.get(path.root());
                for (String part : path.parts()) {
                    value = part(value, part);
                }
                yield value;
            }
        };
    }

    /** A column comes before the words size, first and last, in case one has such a name. */
    private static Object part(Object value, String part) {
        return switch (value) {
            case null -> "size".equals(part) ? 0L : null;
            case Map<?, ?> row -> {
                if (!row.containsKey(part)) {
                    throw new IllegalArgumentException("There is no column '%s'. The columns are: %s".formatted(part, row.keySet()));
                }
                yield row.get(part);
            }
            case TableValue table -> part(QueryTable.of(table), part);
            case QueryTable table when table.columns().stream().anyMatch(c -> c.name().equals(part)) || !isListWord(part) -> table.column(part);
            case String text when "size".equals(part) -> (long) text.length();
            default -> {
                if (!isListWord(part)) {
                    throw new IllegalArgumentException("'" + part + "' cannot be taken from a single value");
                }
                List<?> items = items(value);
                yield switch (part) {
                    case "size" -> (long) items.size();
                    case "first" -> items.isEmpty() ? null : items.getFirst();
                    default -> items.isEmpty() ? null : items.getLast();
                };
            }
        };
    }

    private static boolean isListWord(String part) {
        return List.of("size", "first", "last").contains(part);
    }

    private boolean holds(Condition condition) {
        Predicate<Comparison> check = this::holds;
        boolean result = condition.all() ? condition.comparisons().stream().allMatch(check) : condition.comparisons().stream().anyMatch(check);
        return result != condition.negated();
    }

    private boolean holds(Comparison comparison) {
        Object left = evaluate(comparison.left());
        if (comparison.operator() == null) {
            return hasValue(left);
        }
        Object right = evaluate(comparison.right());
        if ("contains".equals(comparison.operator())) {
            return left instanceof String text ? right != null && text.contains(InputValues.text(right))
                    : items(left).stream().anyMatch(item -> compare(item, right) == 0);
        }
        if (left == null || right == null) {
            return switch (comparison.operator()) {
                case "==" -> left == right;
                case "!=" -> left != right;
                default -> false;
            };
        }
        int order = compare(left, right);
        return switch (comparison.operator()) {
            case "==" -> order == 0;
            case "!=" -> order != 0;
            case "<" -> order < 0;
            case ">" -> order > 0;
            case "<=" -> order <= 0;
            default -> order >= 0;
        };
    }

    /** Compares as numbers if both are, otherwise as text. Dates sort correctly as text. */
    private static int compare(Object left, Object right) {
        if (left == null || right == null) {
            return left == right ? 0 : 1;
        }
        if (left instanceof Number || right instanceof Number) {
            try {
                return new BigDecimal(InputValues.text(left)).compareTo(new BigDecimal(InputValues.text(right)));
            } catch (NumberFormatException e) {
                return 1;
            }
        }
        return InputValues.text(left).compareTo(InputValues.text(right));
    }

    /** Nothing chosen counts as no value, whether that is an empty box, list or table. */
    private static boolean hasValue(Object value) {
        return switch (value) {
            case null -> false;
            case Boolean yes -> yes;
            case String text -> !text.isBlank();
            case Collection<?> list -> !list.isEmpty();
            case TableValue table -> !table.rows().isEmpty();
            case QueryTable table -> !table.rows().isEmpty();
            case QueryTable.Values column -> !column.items().isEmpty();
            default -> true;
        };
    }
}
