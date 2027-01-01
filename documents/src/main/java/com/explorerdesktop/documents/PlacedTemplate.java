// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.documents.OfficeTemplate.Field;
import com.explorerdesktop.engine.query.TemplateException;
import com.explorerdesktop.engine.query.TemplateTarget;
import com.explorerdesktop.engine.query.TextTemplate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;

/** One part of a document as template text. Every tag starts a new line, so the line in a message says which tag it is about. */
final class PlacedTemplate {

    private final StringBuilder text = new StringBuilder();
    private final List<String> places = new ArrayList<>();
    private TextTemplate template;

    StringBuilder out() {
        return text;
    }

    void tag(String code, String place) {
        text.append('\n').append(code);
        places.add(place);
    }

    /** @param literal prepares the text around the values, and must not leave a new line in it */
    void mixed(String mixed, UnaryOperator<String> literal, String place) {
        Matcher tags = TagPlacer.TAGS.matcher(mixed);
        int from = 0;
        while (tags.find()) {
            text.append(literal.apply(mixed.substring(from, tags.start())));
            tag(tags.group(), place);
            from = tags.end();
        }
        text.append(literal.apply(mixed.substring(from)));
    }

    PlacedTemplate parse() {
        template = placed(() -> TextTemplate.parse(text.toString()));
        return this;
    }

    List<Field> fields() {
        return template.uses().stream().map(use -> new Field(use, place(use.line()))).toList();
    }

    void render(Map<String, Object> values, TemplateTarget target) {
        placed(() -> {
            template.render(values, target);
            return null;
        });
    }

    private <T> T placed(Supplier<T> action) {
        try {
            return action.get();
        } catch (TemplateException e) {
            throw new IllegalArgumentException(place(e.line()) + ": " + e.problem(), e);
        }
    }

    private String place(int line) {
        return line < 2 || line - 2 >= places.size() ? "The template" : places.get(line - 2);
    }
}
