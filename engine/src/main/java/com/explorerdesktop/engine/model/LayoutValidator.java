// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import com.explorerdesktop.engine.model.PdfLayout.Block;
import com.explorerdesktop.engine.model.PdfLayout.BlockType;
import com.explorerdesktop.engine.model.PdfLayout.Chart;
import com.explorerdesktop.engine.query.TemplateException;
import com.explorerdesktop.engine.query.TextTemplate;
import java.util.List;

/** Finds the problems that would stop a PDF from being made. */
final class LayoutValidator {

    private static final int MAX_BLOCKS = 200;
    /** As many as there are colours that people can tell apart. */
    private static final int MAX_SERIES = 8;
    private static final int MAX_FIGURES = 12;
    private final ToolDefinition tool;
    private final StepSpec step;
    private final List<String> problems;

    LayoutValidator(ToolDefinition tool, StepSpec step, List<String> problems) {
        this.tool = tool;
        this.step = step;
        this.problems = problems;
    }

    void check() {
        PdfLayout layout = step.layout();
        if (layout.blocks().isEmpty()) {
            add("The layout", "is empty. Add something to it");
        } else if (layout.blocks().size() > MAX_BLOCKS) {
            add("The layout", "can have at most " + MAX_BLOCKS + " parts");
        }
        checkText(layout.header(), "The header");
        checkText(layout.footer(), "The footer");
        for (int i = 0; i < layout.blocks().size(); i++) {
            Block block = layout.blocks().get(i);
            if (block.type() == null) {
                add("Part " + (i + 1), "needs a type");
            } else {
                checkBlock(block, "Part " + (i + 1) + " (" + block.type().label + ")");
            }
        }
    }

    private void checkBlock(Block block, String place) {
        checkText(block.text(), place);
        if (isBlank(block.text()) && (block.type() == BlockType.HEADING || block.type() == BlockType.SUBHEADING || block.type() == BlockType.TEXT)) {
            add(place, "has no text");
        }
        if (block.type().showsResult()) {
            if (isBlank(block.step())) {
                add(place, "needs a step to show");
            } else if (!step.dependsOn().contains(block.step())) {
                add(place, "shows step '" + block.step() + "' but is not linked to it");
            }
        }
        if (block.type() == BlockType.TABLE && block.columns().stream().anyMatch(c -> isBlank(c.name()))) {
            add(place, "has a column without a name");
        }
        if (block.type() == BlockType.CHART) {
            checkChart(block.chart(), place);
        }
        if (block.type() == BlockType.FIGURES) {
            if (block.figures().isEmpty() || block.figures().size() > MAX_FIGURES) {
                add(place, "needs between 1 and " + MAX_FIGURES + " figures");
            }
            block.figures().forEach(f -> {
                checkText(f.label(), place);
                checkText(f.text(), place);
            });
        }
    }

    private void checkChart(Chart chart, String place) {
        if (chart == null || isBlank(chart.x()) || chart.y().isEmpty() || chart.y().stream().anyMatch(LayoutValidator::isBlank)) {
            add(place, "needs a column along the axis and at least one column of values");
        } else if (chart.y().size() > MAX_SERIES) {
            add(place, "can show at most " + MAX_SERIES + " columns of values");
        }
    }

    private void checkText(String text, String place) {
        if (isBlank(text)) {
            return;
        }
        try {
            TextTemplate.parse(text).uses().stream().distinct()
                    .forEach(use -> DefinitionValidator.problem(tool, step, use).ifPresent(p -> add(place, p)));
        } catch (TemplateException e) {
            add(place, "has a wrong tag. " + e.getMessage());
        }
    }

    private void add(String place, String problem) {
        String text = "Step '" + step.id() + "': " + place + " " + problem;
        if (!problems.contains(text)) {
            problems.add(text);
        }
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }
}
