// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import com.explorerdesktop.api.content.Content;
import com.explorerdesktop.engine.model.ToolDefinition;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.Map;
import java.util.UUID;

/**
 * One tool, list or page in a package.
 *
 * @param id identifies something that exists. Without it, the kind and name do
 * @param version version it was exported from
 * @param revision revision of that version, which shows whether someone changed it since
 * @param name name of a tool or list; a page has a title in its content
 * @param images pictures as data addresses, by the name that the text uses for them
 * @param files Word and Excel templates as data addresses, by the id of the step that uses each
 */
public record PackageItem(UUID id, Kind kind, Integer version, Integer revision, @Size(max = 100) String name, @Size(max = 500) String description,
        ToolDefinition definition, @Valid Content content, Map<String, String> images, Map<String, String> files) {

    String title() {
        if (kind != null && !kind.isTool()) {
            return content == null ? "" : content.title();
        }
        return name == null ? "" : name.trim();
    }
}
