// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import com.explorerdesktop.api.content.ImageService;
import com.explorerdesktop.api.tools.TemplateService;
import com.explorerdesktop.api.tools.TemplateService.Template;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.exc.InvalidFormatException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Reads and writes package files. They are meant to be edited by people and programs, so long texts are written as a list of lines, and
 * mistakes are explained by where they are.
 */
@Component
class PackageFile {

    static final String FORMAT = "explorer-desktop";
    static final int VERSION = 1;
    private static final int MAX_ITEMS = 500;
    private static final Set<String> FIELDS = Set.of("$schema", "format", "formatVersion", "items");
    /** Fields that can be a list of lines. */
    private static final Set<String> TEXTS = Set.of("code", "body", "text");
    /** A picture: {@code src="image:x"}. */
    private static final Pattern IMAGE = Pattern.compile("(?<=src=\")image:([\\w-]{1,64})(?=\")");
    private static final Pattern DATA = Pattern.compile("data:image/[a-z]+;base64,");
    private static final Pattern FILE = Pattern.compile("data:application/[a-z.-]+;base64,");
    private static final String TEMPLATE = "template";
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(SerializationFeature.INDENT_OUTPUT).changeDefaultPropertyInclusion(i -> i.withValueInclusion(JsonInclude.Include.NON_EMPTY)).build();
    private final Validator validator;

    /**
     * An item that was read.
     *
     * @param item null if it could not be read
     * @param label what to call it in messages
     * @param images the pictures it brings
     * @param missing pictures that its text uses but that it does not bring
     * @param files the templates it brings
     */
    record Entry(PackageItem item, String label, List<String> errors, List<byte[]> images, Set<String> missing, List<byte[]> files) {

        static Entry unreadable(String label, List<String> errors) {
            return new Entry(null, label, errors, List.of(), Set.of(), List.of());
        }
    }

    PackageFile(Validator validator) {
        this.validator = validator;
    }

    String write(List<PackageItem> items) {
        ObjectNode root = JSON.createObjectNode();
        root.put("format", FORMAT).put("formatVersion", VERSION);
        ArrayNode list = root.putArray("items");
        items.forEach(item -> list.add(splitLines(JSON.valueToTree(item))));
        return JSON.writeValueAsString(root);
    }

    /** The same text for definitions or content that mean the same. */
    static String canonical(Object value) {
        return JSON.writeValueAsString(value);
    }

    /** Pictures that an item's text uses. */
    static Set<String> imagesIn(Object value) {
        Set<String> found = new TreeSet<>();
        eachText(JSON.valueToTree(value), text -> {
            IMAGE.matcher(text).results().forEach(m -> found.add(m.group(1)));
            return text;
        });
        return found;
    }

    List<Entry> read(String text) {
        JsonNode root;
        try {
            root = JSON.readTree(text);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("This is not valid JSON. Line %d, column %d: %s".formatted(e.getLocation().getLineNr(),
                    e.getLocation().getColumnNr(), e.getOriginalMessage()), e);
        }
        if (!root.isObject() || !FORMAT.equals(root.path("format").asString("")) || root.path("formatVersion").asInt(0) != VERSION) {
            throw new IllegalArgumentException("This is not a package file. It needs \"format\": \"%s\" and \"formatVersion\": %d.".formatted(FORMAT, VERSION));
        }
        root.propertyNames().stream().filter(name -> !FIELDS.contains(name)).findFirst().ifPresent(name -> {
            throw new IllegalArgumentException("Unknown field '" + name + "' at the top of the file");
        });
        if (!root.path("items").isArray() || root.get("items").isEmpty() || root.get("items").size() > MAX_ITEMS) {
            throw new IllegalArgumentException("\"items\" must be a list of 1 to " + MAX_ITEMS + " items");
        }
        List<Entry> entries = new ArrayList<>();
        for (JsonNode node : root.get("items")) {
            entries.add(entry(node, "Item " + (entries.size() + 1)));
        }
        return entries;
    }

    private Entry entry(JsonNode node, String place) {
        List<String> errors = new ArrayList<>();
        if (!node.isObject()) {
            return Entry.unreadable(place, List.of("This must be an object"));
        }
        List<byte[]> images = new ArrayList<>();
        Map<String, String> ids = readImages(node.path("images"), images, errors);
        eachText(node, text -> IMAGE.matcher(text).replaceAll(m -> Matcher.quoteReplacement("image:" + ids.getOrDefault(m.group(1), m.group(1)))));
        List<byte[]> files = new ArrayList<>();
        readFiles(node, files, errors);
        try {
            PackageItem item = JSON.treeToValue(node, PackageItem.class);
            validator.validate(item).forEach(v -> errors.add(v.getPropertyPath() + " " + v.getMessage()));
            check(item, errors);
            Set<String> missing = new HashSet<>(item.kind() == null || item.kind().isTool() ? Set.of() : imagesIn(item.content()));
            missing.removeAll(ids.values());
            return new Entry(item, item.title().isEmpty() ? place : item.title(), errors, images, missing, files);
        } catch (JacksonException e) {
            errors.add(describe(e));
            String name = node.path("name").asString(node.path("content").path("title").asString(""));
            return Entry.unreadable(name.isBlank() ? place : name, errors);
        }
    }

    private static void check(PackageItem item, List<String> errors) {
        if (item.kind() == null) {
            errors.add("kind is missing. Use one of " + Arrays.toString(Kind.values()));
        } else if (item.kind().isTool()) {
            if (item.title().isEmpty()) {
                errors.add("name is missing");
            }
            if (item.definition() == null || item.content() != null) {
                errors.add("A " + item.kind() + " needs a definition, and has no content");
            } else if ((item.definition().list() != null) != (item.kind() == Kind.LIST)) {
                errors.add(item.kind() == Kind.LIST ? "definition.list is missing" : "Only a LIST can have definition.list");
            }
        } else if (item.files() != null) {
            errors.add("Only a TOOL can have files");
        } else if (item.content() == null || item.definition() != null || item.name() != null || item.description() != null) {
            errors.add("A " + item.kind() + " needs content, which holds its title and description, and has no name, description or definition of its own");
        } else {
            item.content().unused(item.kind().asContent()).forEach(name -> errors.add("A " + item.kind() + " does not use content." + name));
        }
    }

    /** Returns the stored id of each picture by the name the file gives it. */
    private static Map<String, String> readImages(JsonNode node, List<byte[]> images, List<String> errors) {
        Map<String, String> ids = new HashMap<>();
        node.properties().forEach(entry -> {
            String data = entry.getValue().asString("");
            Matcher start = DATA.matcher(data);
            try {
                if (!start.lookingAt()) {
                    throw new IllegalArgumentException("It must start with data:image/png;base64, or the same for another type");
                }
                byte[] bytes = Base64.getDecoder().decode(data.substring(start.end()));
                String problem = ImageService.problem(bytes);
                if (problem != null) {
                    throw new IllegalArgumentException(problem);
                }
                images.add(bytes);
                ids.put(entry.getKey(), ImageService.idOf(bytes));
            } catch (IllegalArgumentException e) {
                errors.add("images." + entry.getKey() + ": " + e.getMessage());
            }
        });
        return ids;
    }

    /** Points each step that makes a document at the file it comes with, whatever the file was when it was exported. */
    private static void readFiles(JsonNode node, List<byte[]> files, List<String> errors) {
        Map<String, ObjectNode> steps = new HashMap<>();
        children(node.path("definition").path("steps")).forEach(step -> steps.put(step.path("id").asString(""), step));
        node.path("files").properties().forEach(entry -> {
            ObjectNode step = steps.get(entry.getKey());
            try {
                if (step == null) {
                    throw new IllegalArgumentException("There is no step with this id");
                }
                String data = entry.getValue().asString("");
                Matcher start = FILE.matcher(data);
                if (!start.lookingAt()) {
                    throw new IllegalArgumentException("It must start with data:application/octet-stream;base64,");
                }
                byte[] bytes = Base64.getDecoder().decode(data.substring(start.end()));
                Template template = TemplateService.read(bytes);
                files.add(bytes);
                ObjectNode used = step.get(TEMPLATE) instanceof ObjectNode known ? known : step.putObject(TEMPLATE);
                used.put("id", template.id());
                if (!used.path("name").asString("").endsWith(template.format().ending)) {
                    used.put("name", entry.getKey() + template.format().ending);
                }
            } catch (IllegalArgumentException e) {
                errors.add("files." + entry.getKey() + ": " + e.getMessage());
            }
        });
    }

    static String describe(JacksonException error) {
        StringBuilder path = new StringBuilder();
        for (JacksonException.Reference step : error.getPath()) {
            if (step.getPropertyName() == null) {
                path.append('[').append(step.getIndex()).append(']');
            } else {
                path.append(path.isEmpty() ? "" : ".").append(step.getPropertyName());
            }
        }
        return switch (error) {
            case UnrecognizedPropertyException unknown -> "%s is not a known field. The fields here are %s".formatted(path,
                    unknown.getKnownPropertyIds().stream().map(String::valueOf).sorted().collect(Collectors.joining(", ")));
            case InvalidFormatException wrong when wrong.getTargetType().isEnum() -> "%s cannot be '%s'. Use one of %s".formatted(path, wrong.getValue(),
                    Arrays.toString(wrong.getTargetType().getEnumConstants()));
            default -> path + " has the wrong kind of value";
        };
    }

    private static ObjectNode splitLines(ObjectNode node) {
        Map<String, ArrayNode> changed = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> field : node.properties()) {
            JsonNode value = field.getValue();
            if (TEXTS.contains(field.getKey()) && value.isString() && value.asString().contains("\n")) {
                ArrayNode lines = node.arrayNode();
                Arrays.stream(value.asString().split("\n", -1)).forEach(lines::add);
                changed.put(field.getKey(), lines);
            } else {
                children(value).forEach(PackageFile::splitLines);
            }
        }
        changed.forEach(node::set);
        return node;
    }

    private static List<ObjectNode> children(JsonNode value) {
        if (value instanceof ObjectNode object) {
            return List.of(object);
        }
        List<ObjectNode> objects = new ArrayList<>();
        if (value.isArray()) {
            value.forEach(v -> objects.addAll(children(v)));
        }
        return objects;
    }

    /** Replaces every long text, after joining its lines if it was written as a list. */
    private static void eachText(JsonNode value, java.util.function.UnaryOperator<String> change) {
        for (ObjectNode node : children(value)) {
            Map<String, String> texts = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                JsonNode text = field.getValue();
                boolean lines = text.isArray() && text.valueStream().allMatch(JsonNode::isString);
                if (TEXTS.contains(field.getKey()) && (lines || text.isString())) {
                    texts.put(field.getKey(), lines ? text.valueStream().map(JsonNode::asString).collect(Collectors.joining("\n")) : text.asString());
                } else {
                    eachText(text, change);
                }
            }
            texts.forEach((name, text) -> node.put(name, change.apply(text)));
        }
    }
}
