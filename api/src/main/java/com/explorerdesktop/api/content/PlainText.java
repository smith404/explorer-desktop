// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import java.util.regex.Pattern;
import org.springframework.web.util.HtmlUtils;

/** Takes the formatting out of HTML. */
final class PlainText {

    /** These can be inside a word, so they do not separate words. */
    private static final Pattern INLINE = Pattern.compile("</?(?:a|b|code|em|i|mark|s|span|strong|sub|sup|u)(?:\\s[^<>]*+)?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("</?[a-z][^<>]*+>", Pattern.CASE_INSENSITIVE);
    private static final Pattern START = Pattern.compile("\\s*+<[a-z]", Pattern.CASE_INSENSITIVE);
    /** Said about text that does not start with a tag. */
    static final String NOT_HTML = " must be HTML that starts with a tag, such as <p>";

    private PlainText() {
    }

    static String of(String text) {
        return HtmlUtils.htmlUnescape(TAG.matcher(INLINE.matcher(text).replaceAll("")).replaceAll(" "));
    }

    /** True for text that is written but is not HTML, such as Markdown, which would be shown with all its symbols. */
    static boolean isNotHtml(String text) {
        return !text.isBlank() && !START.matcher(text).lookingAt();
    }
}
