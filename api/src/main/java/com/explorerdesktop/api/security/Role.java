// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.security;

import java.util.Arrays;
import java.util.Set;

/** The app roles in Entra ID. A person can hold several, and may do what any of them allows. The names are those in the sign-in token. */
enum Role {
    /** Does everything. */
    ADMIN("Admin", Right.SEE_RESULTS, Right.RUN, Right.EDIT_TOOLS, Right.EDIT_CONTENT, Right.ADMINISTER),
    /** Builds, tests and promotes tools and shared lists. */
    TOOL_ADMIN("ToolAdmin", Right.SEE_RESULTS, Right.RUN, Right.EDIT_TOOLS),
    /** Runs live tools. */
    TOOL_USER("ToolUser", Right.SEE_RESULTS, Right.RUN),
    /** Opens the results of live tools, but starts nothing. */
    TOOL_READER("ToolReader", Right.SEE_RESULTS),
    /** Writes and publishes help, guides, tours and links. Has nothing to do with tools. */
    CONTENT_ADMIN("ContentAdmin", Right.EDIT_CONTENT),
    /** Reads help, guides and articles. */
    READER("Reader");

    /** Something that a role allows. */
    enum Right { SEE_RESULTS, RUN, EDIT_TOOLS, EDIT_CONTENT, ADMINISTER }

    final String id;
    private final Set<Right> rights;

    Role(String id, Right... rights) {
        this.id = id;
        this.rights = Set.of(rights);
    }

    boolean allows(Right right) {
        return rights.contains(right);
    }

    static String[] ids() {
        return Arrays.stream(values()).map(r -> r.id).toArray(String[]::new);
    }
}
