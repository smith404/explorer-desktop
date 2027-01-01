// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import com.explorerdesktop.api.content.ContentKind;
import com.explorerdesktop.api.tools.ItemKind;

/** Everything a package can hold. */
public enum Kind {
    TOOL, LIST, GUIDE, ARTICLE, QUESTIONS, LINK, TOUR;

    /** True for tools and lists, which have a definition. The others have content. */
    boolean isTool() {
        return this == TOOL || this == LIST;
    }

    ItemKind asTool() {
        return ItemKind.valueOf(name());
    }

    ContentKind asContent() {
        return ContentKind.valueOf(name());
    }
}
