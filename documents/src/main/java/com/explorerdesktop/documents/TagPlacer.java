// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Puts tags where they belong in the structure of a document. Word splits text into pieces as it is typed and checked, so a tag is first
 * put together again. Then a pair such as {@code for} and {@code endfor} is moved to surround whole paragraphs or whole rows of a table,
 * depending on where someone put the two.
 */
final class TagPlacer {

    /** Stands for a tag that is not a value. */
    static final String TAG = "tag";
    static final String CODE = "code";
    /** Says in words where a paragraph or tag is. */
    static final String PLACE = "place";
    static final String TABLE = "w:tbl";
    static final String ROW = "w:tr";
    static final String CELL = "w:tc";
    static final String PARAGRAPH = "w:p";
    static final String RUN = "w:r";
    static final String TEXT = "w:t";
    static final Pattern TAGS = Pattern.compile("\\{\\{.*?}}|\\{%.*?%}", Pattern.DOTALL);
    private static final Map<String, String> ENDS = Map.of("endif", "if", "endunless", "unless", "endfor", "for", "endcomment", "comment");
    private static final Set<String> MIDDLES = Set.of("else", "elsif");
    /** What a paragraph or row can have besides tags and still be only there for the tags. */
    private static final Set<String> NO_CONTENT = Set.of(TAG, ROW, CELL, PARAGRAPH, RUN, TEXT, "w:proofErr", "w:bookmarkStart", "w:bookmarkEnd",
            "w:lastRenderedPageBreak");
    private static final int SNIPPET = 40;

    /** A tag and the tags that belong to it, of which the last one ends it. */
    private record Block(Element open, List<Element> others) {
    }

    private TagPlacer() {
    }

    static void placeTags(Element root) {
        List<Element> paragraphs = Xml.all(root, PARAGRAPH);
        paragraphs.forEach(TagPlacer::joinTags);
        paragraphs.forEach(TagPlacer::separateTags);
        paragraphs.forEach(TagPlacer::replaceIfOnlyTags);
        Xml.all(root, ROW).forEach(TagPlacer::replaceIfOnlyTags);
        // Outer blocks come first, so inner ones end up inside them.
        blocks(root).forEach(TagPlacer::surround);
    }

    static String placeOf(Element paragraph) {
        if (paragraph.hasAttribute(PLACE)) {
            return paragraph.getAttribute(PLACE);
        }
        StringBuilder all = new StringBuilder();
        texts(paragraph, new ArrayList<>()).forEach(t -> all.append(t.getTextContent()));
        String text = all.toString().strip();
        return "“" + (text.length() > SNIPPET ? text.substring(0, SNIPPET) + "…" : text) + "”";
    }

    /** The pieces of text that belong to a paragraph itself, and not to a text box inside it. */
    private static List<Element> texts(Node from, List<Element> found) {
        for (Element child : Xml.children(from)) {
            if (child.getTagName().equals(TEXT)) {
                found.add(child);
            } else if (!child.getTagName().equals(PARAGRAPH)) {
                texts(child, found);
            }
        }
        return found;
    }

    private static void joinTags(Element paragraph) {
        List<Element> pieces = texts(paragraph, new ArrayList<>());
        List<StringBuilder> texts = pieces.stream().map(p -> new StringBuilder(p.getTextContent())).toList();
        String all = String.join("", texts);
        if (!all.contains("{{") && !all.contains("{%")) {
            return;
        }
        String place = placeOf(paragraph);
        String rest = TAGS.matcher(all).replaceAll("");
        if (rest.contains("{{") || rest.contains("{%")) {
            throw new IllegalArgumentException(place + ": '" + (rest.contains("{{") ? "{{" : "{%") + "' is never closed in the same paragraph or cell");
        }
        List<MatchResult> tags = TAGS.matcher(all).results().toList();
        // From the last to the first, so that the positions of those still to come stay right.
        tags.reversed().forEach(tag -> gather(texts, tag.start(), tag.end(), tidy(tag.group())));
        for (int i = 0; i < pieces.size(); i++) {
            pieces.get(i).setTextContent(texts.get(i).toString());
            pieces.get(i).setAttribute("xml:space", "preserve");
        }
        if (!paragraph.hasAttribute(PLACE)) {
            // Kept because moving the tags changes the text that describes the place.
            paragraph.setUserData(PLACE, place, null);
        }
    }

    /** Moves a tag that is spread over several pieces of text into the first of them. */
    private static void gather(List<StringBuilder> texts, int from, int to, String tag) {
        int position = 0;
        boolean placed = false;
        for (StringBuilder text : texts) {
            int start = position;
            position += text.length();
            int cutFrom = Math.max(from, start) - start;
            int cutTo = Math.min(to, position) - start;
            if (cutFrom < cutTo) {
                text.replace(cutFrom, cutTo, placed ? "" : tag);
                placed = true;
            }
        }
    }

    /** Word turns quotes into curly ones and may put in spaces that do not break. */
    private static String tidy(String tag) {
        return tag.replaceAll("[‘’‚′]", "'").replaceAll("[“”„″]", "\"").replaceAll("[–—]", "-").replaceAll("[\\s\\u00a0]+", " ");
    }

    private static String knownPlace(Element paragraph) {
        Object kept = paragraph.getUserData(PLACE);
        return kept == null ? placeOf(paragraph) : kept.toString();
    }

    /** Takes tags that are not values out of the runs they were typed in, which splits those runs. */
    private static void separateTags(Element paragraph) {
        Deque<Element> open = new ArrayDeque<>(texts(paragraph, new ArrayList<>()));
        while (!open.isEmpty()) {
            Element text = open.pop();
            Matcher tag = TAGS.matcher(text.getTextContent());
            boolean found = tag.find();
            while (found && !tag.group().startsWith("{%")) {
                found = tag.find();
            }
            if (found) {
                open.push(split(text, tag, knownPlace(paragraph)));
            }
        }
    }

    /** Returns the text after the tag. */
    private static Element split(Element text, Matcher tag, String place) {
        Element run = (Element) text.getParentNode();
        Node after = run.getNextSibling();
        Element marker = run.getOwnerDocument().createElement(TAG);
        marker.setAttribute(CODE, tag.group());
        marker.setAttribute(PLACE, place);
        Element rest = (Element) run.cloneNode(false);
        Xml.children(run).stream().filter(c -> c.getTagName().equals("w:rPr")).forEach(c -> rest.appendChild(c.cloneNode(true)));
        Element remaining = (Element) text.cloneNode(false);
        remaining.setTextContent(text.getTextContent().substring(tag.end()));
        text.setTextContent(text.getTextContent().substring(0, tag.start()));
        rest.appendChild(remaining);
        while (text.getNextSibling() != null) {
            rest.appendChild(text.getNextSibling());
        }
        run.getParentNode().insertBefore(marker, after);
        run.getParentNode().insertBefore(rest, after);
        if (!hasContent(run)) {
            run.getParentNode().removeChild(run);
        }
        return remaining;
    }

    /** A paragraph or row that is only there for its tags does not appear in the document. */
    private static void replaceIfOnlyTags(Element element) {
        List<Element> tags = Xml.all(element, TAG);
        if (!tags.isEmpty() && !hasContent(element)) {
            tags.forEach(tag -> element.getParentNode().insertBefore(tag, element));
            element.getParentNode().removeChild(element);
        }
    }

    private static boolean hasContent(Element element) {
        for (Element child : Xml.children(element)) {
            String name = child.getTagName();
            if (name.equals("w:pPr") && !Xml.all(child, "w:sectPr").isEmpty()) {
                return true;
            }
            boolean settings = name.endsWith("Pr") || name.equals("w:tblPrEx");
            boolean words = name.equals(TEXT) && !child.getTextContent().isBlank();
            if (!settings && (words || !NO_CONTENT.contains(name) || hasContent(child))) {
                return true;
            }
        }
        return false;
    }

    private static List<Block> blocks(Element root) {
        List<Block> blocks = new ArrayList<>();
        Deque<Block> open = new ArrayDeque<>();
        for (Element tag : Xml.all(root, TAG)) {
            String word = word(tag);
            if (ENDS.containsValue(word)) {
                open.push(new Block(tag, new ArrayList<>()));
                blocks.add(open.peek());
            } else if (MIDDLES.contains(word) || ENDS.containsKey(word)) {
                String expected = open.isEmpty() ? "" : word(open.peek().open());
                boolean fits = MIDDLES.contains(word) ? expected.equals("if") || expected.equals("unless") : expected.equals(ENDS.get(word));
                if (!fits) {
                    throw problem(tag, "'" + word + "' has no tag before it that it belongs to" + (expected.isEmpty() ? "" : ". The last one that is open is '" + expected + "'"));
                }
                open.peek().others().add(tag);
                if (ENDS.containsKey(word)) {
                    open.pop();
                }
            }
        }
        if (!open.isEmpty()) {
            throw problem(open.peek().open(), "'" + word(open.peek().open()) + "' is never closed");
        }
        return blocks;
    }

    private static String word(Element tag) {
        String inside = tag.getAttribute(CODE).substring(2).replaceFirst("^-", "").strip();
        return inside.split("[\\s%-]", 2)[0];
    }

    private static void surround(Block block) {
        Element open = block.open();
        Element close = block.others().getLast();
        Node shared = open.getParentNode();
        while (!isInside(close, shared)) {
            shared = shared.getParentNode();
        }
        if (shared.getNodeName().equals(ROW)) {
            // Two cells of one row: the whole row.
            shared.getParentNode().insertBefore(open, shared);
            shared.getParentNode().insertBefore(close, shared.getNextSibling());
        } else {
            moveOut(open, childOf(shared, open), true);
            moveOut(close, childOf(shared, close), false);
        }
        for (Element other : block.others()) {
            if (other.getParentNode() != open.getParentNode()) {
                throw problem(other, "'" + word(other) + "' must be in a paragraph or row of its own, or in the same paragraph as the tags it belongs to");
            }
        }
    }

    private static void moveOut(Element tag, Node holder, boolean before) {
        if (holder == tag) {
            return;
        }
        boolean paragraph = holder.getNodeName().equals(PARAGRAPH);
        if (!paragraph && !holder.getNodeName().equals(ROW)) {
            throw problem(tag, "'" + word(tag) + "' and the tag it belongs to are in different parts of the document. Put both in the same paragraph, the same table or the same level of text");
        }
        if (paragraph && hasTextBeside(tag, (Element) holder, before)) {
            throw problem(tag, "Put '" + word(tag) + "' in a paragraph of its own, because it applies to more than one paragraph");
        }
        holder.getParentNode().insertBefore(tag, before ? holder : holder.getNextSibling());
    }

    private static boolean hasTextBeside(Element tag, Element paragraph, boolean before) {
        int side = before ? Node.DOCUMENT_POSITION_PRECEDING : Node.DOCUMENT_POSITION_FOLLOWING;
        return texts(paragraph, new ArrayList<>()).stream()
                .anyMatch(t -> !t.getTextContent().isBlank() && (tag.compareDocumentPosition(t) & side) != 0);
    }

    private static boolean isInside(Node node, Node container) {
        for (Node current = node.getParentNode(); current != null; current = current.getParentNode()) {
            if (current == container) {
                return true;
            }
        }
        return false;
    }

    private static Node childOf(Node container, Node node) {
        Node current = node;
        while (current.getParentNode() != container) {
            current = current.getParentNode();
        }
        return current;
    }

    private static IllegalArgumentException problem(Element tag, String text) {
        return new IllegalArgumentException(tag.getAttribute(PLACE) + ": " + text);
    }
}
