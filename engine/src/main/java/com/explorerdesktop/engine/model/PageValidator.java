// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import com.explorerdesktop.engine.model.WidgetSpec.Type;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Finds problems in a designed page. */
final class PageValidator {

    private static final int MAX_WIDGETS = 200;
    private static final int MAX_POSITION = 1_000;
    private final ToolDefinition tool;
    private final Map<String, WidgetSpec> widgets = new HashMap<>();
    private final List<String> problems;

    PageValidator(ToolDefinition tool, List<String> problems) {
        this.tool = tool;
        this.problems = problems;
    }

    void check() {
        List<WidgetSpec> all = tool.page().widgets();
        if (all.size() > MAX_WIDGETS) {
            problems.add("The page has more than " + MAX_WIDGETS + " items");
            return;
        }
        for (WidgetSpec widget : all) {
            if (widget.id() == null || widget.type() == null || widgets.put(widget.id(), widget) != null) {
                problems.add("Every item on the page needs a type and its own id");
                return;
            }
        }
        all.forEach(this::checkWidget);
        checkOverlaps(all);
        if (!all.isEmpty()) {
            checkUsable(all);
        }
    }

    private void checkWidget(WidgetSpec widget) {
        String label = "Page item '" + (widget.title() == null || widget.title().isBlank() ? widget.id() : widget.title()) + "' ";
        if (widget.x() < 0 || widget.w() < 1 || widget.x() + widget.w() > PageSpec.COLUMNS || widget.y() < 0
                || widget.y() > MAX_POSITION || widget.h() < 1 || widget.h() > MAX_POSITION || widget.tab() < 0) {
            problems.add(label + "is outside the page");
        }
        checkParents(widget, label);
        WidgetOptions.problems(widget).forEach(p -> problems.add(label + p));
        if (widget.type() == Type.INPUT && tool.inputs().stream().noneMatch(i -> i.name().equals(widget.input()))) {
            problems.add(label + "needs an input");
        }
        if (widget.type().showsResult() && tool.steps().stream().noneMatch(s -> s.id().equals(widget.step()))) {
            problems.add(label + "needs a step to show");
        }
        if (widget.type() == Type.DOWNLOAD && tool.steps().stream().noneMatch(s -> s.id().equals(widget.step()) && s.type() == StepType.DOCUMENT)) {
            problems.add(label + "needs a document step to download");
        }
        if (widget.type().showsResult() && tool.steps().stream().anyMatch(s -> s.id().equals(widget.step()) && s.type() == StepType.DOCUMENT)) {
            problems.add(label + "cannot show a document. Use a download button");
        }
        if ("input".equals(widget.options().get("click"))
                && tool.inputs().stream().noneMatch(i -> i.type() != InputType.TABLE && i.name().equals(widget.options().get("clickInput")))) {
            problems.add(label + "needs an input to fill in when it is clicked");
        }
        if (widget.type() == Type.GRID && widget.options().get("click") != null && blank(widget.options().get("clickColumn"))) {
            problems.add(label + "needs a column to click");
        }
    }

    private void checkOverlaps(List<WidgetSpec> all) {
        for (int i = 0; i < all.size(); i++) {
            for (WidgetSpec other : all.subList(i + 1, all.size())) {
                WidgetSpec widget = all.get(i);
                if (Objects.equals(widget.parent(), other.parent()) && widget.tab() == other.tab() && widget.overlaps(other)) {
                    problems.add("Page items '" + widget.id() + "' and '" + other.id() + "' overlap");
                }
            }
        }
    }

    private static boolean blank(Object value) {
        return value == null || value.toString().isBlank();
    }

    private void checkParents(WidgetSpec widget, String label) {
        Set<String> seen = new HashSet<>(Set.of(widget.id()));
        WidgetSpec current = widget;
        while (current.parent() != null) {
            WidgetSpec parent = widgets.get(current.parent());
            if (parent == null || !parent.type().isContainer() || !seen.add(parent.id())) {
                problems.add(label + "is inside something that cannot hold it");
                return;
            }
            current = parent;
        }
    }

    private void checkUsable(List<WidgetSpec> all) {
        if (all.stream().noneMatch(w -> w.type() == Type.RUN)) {
            problems.add("Add a Run button to the page");
        }
        Set<String> shown = new HashSet<>();
        all.stream().filter(w -> w.type() == Type.INPUT).forEach(w -> {
            if (w.input() != null && !shown.add(w.input())) {
                problems.add("Input '" + w.input() + "' is on the page twice");
            }
        });
        tool.inputs().stream().filter(i -> i.required() && !shown.contains(i.name()))
                .filter(i -> i.defaultValue() == null || i.defaultValue().isBlank())
                .forEach(i -> problems.add("Required input '" + i.name() + "' is not on the page and has no default"));
    }
}
