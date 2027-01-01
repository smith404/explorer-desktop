// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.search;

/** The application's own pages, which can be found by searching. */
enum SystemPage {
    TOOLS("Tools", "Everything there is to run", "/tools", "catalogue apps analysis", Audience.RESULT_READERS),
    RUNS("Runs", "Runs in progress, finished runs and their results", "/runs", "history results status jobs", Audience.RESULT_READERS),
    LISTS("Shared lists", "Choices that tools offer, such as countries or dates", "/lists", "dropdown values", Audience.TOOL_ADMINS),
    HELP("Help and guides", "Guides, articles and tours to read", "/help", "support documentation how-to", Audience.EVERYONE),
    CONTENT("Write content", "Create and edit guides, articles, question and answer guides, links and tours", "/content", "content pages how-to cms new help", Audience.CONTENT_ADMINS),
    TRANSFER("Import and export", "Move tools and content in and out as files, or let an AI coding agent write them", "/transfer", "json upload download copilot claude", Audience.ADMINS),
    DATA_SOURCES("Data sources", "Databases, analysis servers and storage that tools can read", "/data-sources", "sql dax connections", Audience.TOOL_ADMINS),
    ACTIVITY("Activity", "Who did what, and how much each tool is used", "/activity", "audit log history usage statistics", Audience.TOOL_ADMINS);

    private enum Audience { EVERYONE, RESULT_READERS, ADMINS, CONTENT_ADMINS, TOOL_ADMINS }

    final String title;
    final String description;
    final String path;
    final String keywords;
    private final Audience audience;

    SystemPage(String title, String description, String path, String keywords, Audience audience) {
        this.title = title;
        this.description = description;
        this.path = path;
        this.keywords = keywords;
        this.audience = audience;
    }

    /** True if someone with these rights can open the page. */
    boolean opensFor(boolean seesResults, boolean editsTools, boolean editsContent) {
        return switch (audience) {
            case EVERYONE -> true;
            case RESULT_READERS -> seesResults;
            case ADMINS -> editsTools || editsContent;
            case CONTENT_ADMINS -> editsContent;
            case TOOL_ADMINS -> editsTools;
        };
    }
}
