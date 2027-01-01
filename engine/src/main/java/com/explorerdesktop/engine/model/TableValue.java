// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.model;

import com.explorerdesktop.engine.model.InputSpec.TableColumn;
import java.util.List;
import java.util.Map;

/** The rows a user filled in. Each row has a {@code key} followed by the columns in order. */
public record TableValue(List<TableColumn> columns, List<Map<String, Object>> rows) {

    public static final String KEY = "key";
}
