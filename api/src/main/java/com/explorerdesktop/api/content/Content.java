// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The versioned document behind a guide, article, link, tour, or question and answer guide.
 *
 * @param keywords other words that people might search for
 * @param body text of a guide or article, as HTML
 * @param url address of the other site, for links
 * @param tour the stops, for tours
 * @param questions the questions and results, for question and answer guides
 */
public record Content(@NotBlank @Size(max = 100) String title, @Size(max = 500) String description, @Size(max = 500) String keywords,
        @Size(max = 500_000) String body, @Size(max = 2000) String url, @Valid Tour tour, @Valid Questions questions) {

    private static final Set<String> SCHEMES = Set.of("http", "https");

    public Content {
        title = title == null ? "" : title.trim();
        description = description == null ? "" : description.trim();
        keywords = keywords == null ? "" : keywords.trim();
        body = body == null ? "" : body;
        url = url == null ? "" : url.trim();
    }

    static Content titled(String title) {
        return new Content(title, null, null, null, null, null, null);
    }

    /** What stops this from being published. */
    public List<String> problems(ContentKind kind) {
        return switch (kind) {
            case LINK -> isWebAddress(url) ? List.of() : List.of("Enter a full web address, starting with https://");
            case TOUR -> tour == null ? List.of("Add a stop before publishing") : tour.problems();
            case QUESTIONS -> questions == null ? List.of("Start with a question") : questions.problems();
            case GUIDE, ARTICLE -> bodyProblems();
        };
    }

    private List<String> bodyProblems() {
        if (body.isBlank()) {
            return List.of("Write something before publishing");
        }
        return PlainText.isNotHtml(body) ? List.of("The text" + PlainText.NOT_HTML) : List.of();
    }

    /** Parts that this kind of page does not use, which are probably a mistake. */
    public List<String> unused(ContentKind kind) {
        boolean page = kind == ContentKind.GUIDE || kind == ContentKind.ARTICLE;
        return java.util.stream.Stream.of(!body.isBlank() && !page ? "body" : "", !url.isBlank() && kind != ContentKind.LINK ? "url" : "",
                tour != null && kind != ContentKind.TOUR ? "tour" : "", questions != null && kind != ContentKind.QUESTIONS ? "questions" : "")
                .filter(name -> !name.isEmpty()).toList();
    }

    /** The words of a page without their formatting. */
    String searchText() {
        return PlainText.of(questions == null ? body : questions.text());
    }

    /** Other kinds of address, such as javascript:, could run code when clicked. */
    private static boolean isWebAddress(String url) {
        try {
            URI address = new URI(url);
            return address.getScheme() != null && SCHEMES.contains(address.getScheme().toLowerCase(Locale.ROOT)) && address.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
