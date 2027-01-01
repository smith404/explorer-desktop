// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.explorerdesktop.dataset.PartWriter;
import com.explorerdesktop.engine.model.StepSpec;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Everything a step needs to run.
 *
 * @param inputs typed input values, and for a query the results of earlier steps that it reads
 * @param datasets local files of each earlier step's result, by step id
 * @param sink receives finished result files
 * @param cancelled true once the result is no longer wanted
 */
public record StepContext(StepSpec step, SourceConnection connection, Map<String, Object> inputs,
        Map<String, List<Path>> datasets, Path workDirectory, PartWriter.Sink sink, BooleanSupplier cancelled) {
}
