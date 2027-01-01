// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.dataset;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;

/** Describes a stored result: its columns and the ordered Parquet files that hold its rows. */
public record Manifest(List<Column> columns, List<Part> parts) {

    public static final String FILE_NAME = "manifest.json";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public Manifest {
        columns = List.copyOf(columns);
        parts = List.copyOf(parts);
    }

    @JsonIgnore
    public long rows() {
        return parts.stream().mapToLong(Part::rows).sum();
    }

    @JsonIgnore
    public long bytes() {
        return parts.stream().mapToLong(Part::bytes).sum();
    }

    public String toJson() {
        return JSON.writeValueAsString(this);
    }

    public static Manifest fromJson(String json) {
        return JSON.readValue(json, Manifest.class);
    }
}
