// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.ArrayList;
import java.util.List;

/**
 * A guided tour of the application or of a tool. It starts on the page of its first stop.
 *
 * @param automatic true to start it the first time someone opens that page
 * @param adminsOnly true to hide it from tool users
 */
public record Tour(boolean automatic, boolean adminsOnly, @Size(max = 50) List<@Valid Stop> stops) {

    private static final java.util.regex.Pattern ADMIN_PAGE =
            java.util.regex.Pattern.compile("/(lists|content|data-sources|transfer)|/lists/.+|/content/[^/]+/edit|/tools/[^/]+/(manage|design/.+)");

    /**
     * One message of a tour.
     *
     * @param page path of the page it is shown on
     * @param target tour id of the part of the page it points at, or empty for none
     * @param text what to say, as HTML
     */
    public record Stop(@NotNull @Pattern(regexp = "/(?!/)[\\w/-]{0,300}") String page, @NotNull @Pattern(regexp = "[\\w-]{0,100}") String target,
            @NotNull @Size(max = 100) String title, @NotNull @Size(max = 5000) String text) {
    }

    public Tour {
        stops = stops == null ? List.of() : List.copyOf(stops);
    }

    /** What stops this from being published. */
    List<String> problems() {
        if (stops.isEmpty()) {
            return List.of("Add a stop before publishing");
        }
        List<String> problems = new ArrayList<>();
        for (int i = 0; i < stops.size(); i++) {
            if (stops.get(i).text().isBlank()) {
                problems.add("Write the text of stop " + (i + 1));
            }
            if (PlainText.isNotHtml(stops.get(i).text())) {
                problems.add("The text of stop " + (i + 1) + PlainText.NOT_HTML);
            }
            if (!adminsOnly && ADMIN_PAGE.matcher(stops.get(i).page()).matches()) {
                problems.add("Stop " + (i + 1) + " is on a page that only admins can open. Remove it, or show the tour only to admins.");
            }
        }
        return problems;
    }
}
