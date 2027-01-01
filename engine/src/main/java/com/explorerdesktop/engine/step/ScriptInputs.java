// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.explorerdesktop.engine.model.TableValue;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The object that a script reads as {@code inputs}. */
public final class ScriptInputs {

    private ScriptInputs() {
    }

    /** Dates become text. Numbers and yes-or-no values keep their type, so scripts can calculate with them. */
    public static Map<String, Object> of(Map<String, Object> inputs) {
        Map<String, Object> converted = new LinkedHashMap<>();
        inputs.forEach((name, value) -> converted.put(name, forScript(value)));
        return converted;
    }

    private static Object forScript(Object value) {
        return switch (value) {
            case null -> null;
            case Collection<?> list -> list.stream().map(ScriptInputs::forScript).toList();
            case TableValue table -> rows(table);
            // As text, "false" would count as true in a script.
            case Number _, Boolean _ -> value;
            default -> value.toString();
        };
    }

    private static List<Map<String, Object>> rows(TableValue table) {
        return table.rows().stream().map(ScriptInputs::of).toList();
    }
}
