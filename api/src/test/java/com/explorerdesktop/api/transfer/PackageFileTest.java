// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.explorerdesktop.api.content.Content;
import com.explorerdesktop.api.content.Questions;
import com.explorerdesktop.api.content.Tour;
import com.explorerdesktop.api.transfer.PackageFile.Entry;
import com.explorerdesktop.documents.DocumentFormat;
import com.explorerdesktop.documents.StarterTemplate;
import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.InputSpec;
import com.explorerdesktop.engine.model.LimitSpec;
import com.explorerdesktop.engine.model.ListSpec;
import com.explorerdesktop.engine.model.PageSpec;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.model.WidgetSpec;
import com.explorerdesktop.engine.store.TemplateStore;
import jakarta.validation.Validation;
import java.io.IOException;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Checks reading, writing and explaining package files. */
class PackageFileTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PIXEL = "data:image/gif;base64,R0lGODlhAQABAAAAACwAAAAAAQABAAA=";
    private final PackageFile file = new PackageFile(Validation.buildDefaultValidatorFactory().getValidator());

    private static String resource(String name) throws IOException {
        return new ClassPathResource("transfer/" + name).getContentAsString(StandardCharsets.UTF_8);
    }

    private static String example() throws IOException {
        String text = resource("instructions.md");
        int start = text.indexOf("```json") + 7;
        return text.substring(start, text.indexOf("```", start));
    }

    private Entry read(String item) {
        return file.read("{\"format\":\"explorer-desktop\",\"formatVersion\":1,\"items\":[" + item + "]}").getFirst();
    }

    private static List<String> problems(Entry entry) {
        PackageItem item = entry.item();
        return item.kind().isTool() ? DefinitionValidator.problems(item.definition()) : item.content().problems(item.kind().asContent());
    }

    @Test
    void theExampleInTheInstructionsIsCorrect() throws IOException {
        assertThat(file.read(example())).hasSize(4).allSatisfy(entry -> {
            assertThat(entry.errors()).isEmpty();
            assertThat(problems(entry)).isEmpty();
        });
    }

    @Test
    void whatIsWrittenCanBeReadAgain() throws IOException {
        List<PackageItem> items = file.read(example()).stream().map(Entry::item).toList();
        String written = file.write(items);
        assertThat(written).contains("\"WHERE cob_date = {{ cob_date }}\"").doesNotContain("\\n", ": null");
        assertThat(file.read(written)).extracting(Entry::item).isEqualTo(items);
    }

    @Test
    void theSchemaHasTheFieldsThatAreRead() throws IOException {
        JsonNode schema = JSON.readTree(resource("schema.json")).get("$defs");
        Map<String, Class<?>> records = Map.ofEntries(Map.entry("Item", PackageItem.class), Map.entry("Definition", ToolDefinition.class), Map.entry("Input", InputSpec.class),
                Map.entry("Step", StepSpec.class), Map.entry("List", ListSpec.class), Map.entry("Page", PageSpec.class), Map.entry("Widget", WidgetSpec.class), Map.entry("Limit", LimitSpec.class),
                Map.entry("Content", Content.class), Map.entry("Tour", Tour.class), Map.entry("Questions", Questions.class), Map.entry("QuestionStep", Questions.Step.class),
                Map.entry("Answer", Questions.Answer.class), Map.entry("Rule", Questions.Rule.class), Map.entry("Condition", Questions.Condition.class));
        records.forEach((name, type) -> assertThat(new TreeSet<>(schema.get(name).get("properties").propertyNames())).as(name)
                .isEqualTo(Arrays.stream(type.getRecordComponents()).map(RecordComponent::getName).collect(Collectors.toCollection(TreeSet::new))));
    }

    /** An agent can leave out or mix up anything. The answer must be an explanation and never a failure. */
    @Test
    void explainsAnythingThatIsMissingOrWrong() throws IOException {
        JsonNode original = JSON.readTree(example());
        int fields = countFields(original);
        for (int i = 0; i < fields; i++) {
            for (JsonNode replacement : new JsonNode[] {null, JSON.nullNode(), JSON.readTree("\"\""), JSON.readTree("[]"), JSON.readTree("[null]"), JSON.readTree("{}"), JSON.readTree("-1")}) {
                JsonNode copy = original.deepCopy();
                change(copy, new int[] {i}, replacement);
                assertThat(attempt(copy.toString())).as("field %d replaced by %s", i, replacement).isNotNull();
            }
        }
        assertThat(fields).isGreaterThan(140);
    }

    private String attempt(String text) {
        try {
            return file.read(text).stream().filter(e -> e.item() != null && e.errors().isEmpty()).map(e -> problems(e).toString()).collect(Collectors.joining());
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }

    private static int countFields(JsonNode node) {
        int count = node.isObject() ? node.size() : 0;
        for (JsonNode child : node) {
            count += countFields(child);
        }
        return count;
    }

    private static void change(JsonNode node, int[] left, JsonNode replacement) {
        if (node instanceof ObjectNode object) {
            for (String name : List.copyOf(object.propertyNames())) {
                if (left[0]-- == 0) {
                    if (replacement == null) {
                        object.remove(name);
                    } else {
                        object.set(name, replacement);
                    }
                    return;
                }
                change(object.get(name), left, replacement);
            }
        } else if (node instanceof ArrayNode) {
            node.forEach(child -> change(child, left, replacement));
        }
    }

    @Test
    void saysWhereAMistakeIs() {
        assertThat(read("{\"kind\":\"TOOL\",\"name\":\"T\",\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":[{\"id\":\"a\",\"type\":\"SQL\",\"querry\":\"x\"}]}}").errors())
                .singleElement().asString().startsWith("definition.steps[0].querry is not a known field. The fields here are code, connection");
        assertThat(read("{\"kind\":\"TOOL\",\"name\":\"T\",\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":[{\"id\":\"a\",\"type\":\"SQ\"}]}}").errors())
                .singleElement().asString().startsWith("definition.steps[0].type cannot be 'SQ'. Use one of [SQL");
        assertThat(read("{\"kind\":\"GUIDE\",\"name\":\"T\",\"content\":{\"title\":\"T\"}}").errors()).singleElement().asString().contains("has no name");
        assertThat(read("{\"kind\":\"GUIDE\",\"content\":{\"title\":\"T\",\"url\":\"https://example.com\"}}").errors()).containsExactly("A GUIDE does not use content.url");
        assertThat(read("{\"kind\":\"GUIDE\",\"content\":{\"title\":\"\"}}").errors()).containsExactly("content.title must not be blank");
        assertThat(read("{\"kind\":\"LIST\",\"name\":\"L\",\"definition\":{\"schemaVersion\":1}}").errors()).containsExactly("definition.list is missing");
        assertThat(read("{\"name\":\"L\"}").errors()).singleElement().asString().startsWith("kind is missing");
        assertThat(read("5").errors()).containsExactly("This must be an object");
        assertThatThrownBy(() -> file.read("{\n \"format\": oops }")).hasMessageStartingWith("This is not valid JSON. Line 2, column");
        assertThatThrownBy(() -> file.read("{\"items\":[]}")).hasMessageContaining("not a package file");
        assertThatThrownBy(() -> file.read("{\"format\":\"explorer-desktop\",\"formatVersion\":1,\"tools\":[]}")).hasMessageContaining("Unknown field 'tools'");
        assertThatThrownBy(() -> file.read("{\"format\":\"explorer-desktop\",\"formatVersion\":1,\"items\":[]}")).hasMessageContaining("1 to 500");
    }

    @Test
    void aTemplateReplacesTheOneThatAStepHad() {
        byte[] word = StarterTemplate.make(DocumentFormat.WORD, "T", List.of(), Map.of());
        String item = "{\"kind\":\"TOOL\",\"name\":\"T\",\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":[{\"id\":\"doc\",\"type\":\"DOCUMENT\",\"code\":\"R\"%s}]},\"files\":{\"%s\":\"%s\"}}";
        String data = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(word);
        assertThat(read(item.formatted("", "doc", data)).item().definition().step("doc").template()).isEqualTo(new StepSpec.DocumentTemplate(TemplateStore.idOf(word), "doc.docx"));
        Entry entry = read(item.formatted(",\"template\":{\"id\":\"old\",\"name\":\"Mine.docx\"}", "doc", data));
        assertThat(entry.item().definition().step("doc").template()).isEqualTo(new StepSpec.DocumentTemplate(TemplateStore.idOf(word), "Mine.docx"));
        assertThat(entry.files()).hasSize(1);
        assertThat(read(item.formatted("", "other", data)).errors()).containsExactly("files.other: There is no step with this id");
        assertThat(read(item.formatted("", "doc", "AAAA")).errors()).singleElement().asString().contains("It must start with data:");
        assertThat(read(item.formatted("", "doc", "data:application/pdf;base64,AAAA")).errors()).containsExactly("files.doc: Use a .docx or .xlsx file without a password");
        assertThat(read("{\"kind\":\"GUIDE\",\"content\":{\"title\":\"T\"},\"files\":{}}").errors()).containsExactly("Only a TOOL can have files");
    }

    @Test
    void picturesGetTheNameTheyAreStoredUnder() {
        String item = "{\"kind\":\"GUIDE\",\"content\":{\"title\":\"T\",\"body\":[\"<p>image:map</p>\",\"<img src=\\\"image:map\\\"><img src=\\\"image:gone\\\">\"]},\"images\":{\"map\":\"%s\"}}";
        Entry entry = read(item.formatted(PIXEL));
        assertThat(entry.errors()).isEmpty();
        assertThat(entry.images()).hasSize(1);
        assertThat(entry.missing()).isEqualTo(Set.of("gone"));
        assertThat(entry.item().content().body()).startsWith("<p>image:map</p>\n<img src=\"image:").doesNotContain("\"image:map\"");
        assertThat(read(item.formatted("data:image/png;base64,AAAA")).errors()).containsExactly("images.map: Use a PNG, JPEG, GIF or WebP picture");
        assertThat(read(item.formatted("https://example.com/a.png")).errors()).singleElement().asString().contains("It must start with data:");
    }
}
