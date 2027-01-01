// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

import java.util.List;
import java.util.Map;

/** Text with the same tags as a {@link QueryTemplate}, for documents and file names. Values become text, or cells. */
public final class TextTemplate {

    private static final int MAX_TURNS = 200_000;
    private final List<TemplateNode> nodes;

    private TextTemplate(List<TemplateNode> nodes) {
        this.nodes = nodes;
    }

    /** @throws TemplateException if a tag is wrong */
    public static TextTemplate parse(String text) {
        return new TextTemplate(new TemplateParser(text, true).parse());
    }

    /** Everything the template reads, whichever branches would be used. */
    public List<TemplateUse> uses() {
        return TemplateUses.of(nodes);
    }

    public void render(Map<String, Object> values, TemplateTarget target) {
        new TemplateRenderer(values, target, MAX_TURNS).render(nodes);
    }

    /** The template as plain text. */
    public String render(Map<String, Object> values) {
        StringBuilder out = new StringBuilder();
        render(values, new TemplateTarget() {
            @Override
            public void text(String text) {
                out.append(text);
            }

            @Override
            public void value(Object value) {
                out.append(PlainValues.text(value));
            }
        });
        return out.toString();
    }
}
