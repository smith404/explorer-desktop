// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.explorerdesktop.dataset.Manifest;

/** Runs one kind of step and writes its result. */
@FunctionalInterface
public interface StepExecutor {

    Manifest execute(StepContext context);
}
