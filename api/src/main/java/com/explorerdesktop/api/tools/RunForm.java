// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.tools;

import com.explorerdesktop.api.tools.ToolService.ToolSummary;
import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.PageSpec;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import java.util.List;
import java.util.Map;

/**
 * What a user needs in order to use a tool: never its queries.
 *
 * @param steps step ids, in order
 * @param documents those of the steps that make a document, which is downloaded and has no rows
 * @param privateRuns false if everyone who may see results sees every run
 * @param lockedResults true if nobody can change results, so each run reads its data again
 * @param values the inputs of an earlier run, or null for a new one
 */
public record RunForm(ToolSummary tool, int version, String environment, List<InputSpec> inputs, List<String> steps,
        List<String> documents, PageSpec page, boolean privateRuns, boolean lockedResults, Map<String, Object> values) {

    public static List<String> documents(ToolDefinition definition) {
        return definition.steps().stream().filter(s -> s.type() == StepType.DOCUMENT).map(StepSpec::id).toList();
    }

    public static RunForm of(ToolSummary tool, int version, String environment, ToolDefinition definition,
            Map<String, Object> values) {
        return new RunForm(tool, version, environment, definition.inputs(), definition.steps().stream().map(StepSpec::id).toList(),
                documents(definition), definition.page(), definition.allowsPrivateRuns(), definition.locksResults(environment), values);
    }
}
