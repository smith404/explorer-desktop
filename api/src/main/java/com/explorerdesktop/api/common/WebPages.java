// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Serves the web application for its own page addresses, so links and refreshes work. */
@Controller
public class WebPages {

    @GetMapping({"/tools", "/tools/*", "/runs", "/runs/*", "/runs/*/compare", "/data-sources", "/content", "/content/*", "/content/*/edit", "/lists", "/lists/*", "/help", "/transfer", "/activity",
            "/tools/*/manage", "/tools/*/design/*"})
    public String page() {
        return "forward:/index.html";
    }
}
