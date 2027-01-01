// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.azure.storage.blob.BlobContainerClient;
import com.azure.storage.blob.BlobServiceClientBuilder;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.api.runs.RunQueue;
import com.explorerdesktop.api.scenarios.ScenarioRunner;
import com.explorerdesktop.api.tools.Stage;
import com.explorerdesktop.api.tools.ToolService;
import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.ColumnType;
import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.dataset.PartWriter;
import com.explorerdesktop.engine.store.ResultStore;
import com.explorerdesktop.engine.store.RunStore;
import com.explorerdesktop.engine.store.TemplateStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.stream.IntStream;
import java.util.zip.ZipFile;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Exercises the API against a real SQL Server and storage emulator. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("local")
class ApiTest {

    private static final String ADMIN = "Admin";
    private static final String TOOL_ADMIN = "ToolAdmin";
    private static final String READER = "ToolReader";
    private static final String HELP_READER = "Reader";
    private static final String USER = "ToolUser";
    private static final String WRITER = "ContentAdmin";
    private static final String DEFINITION = """
            {"schemaVersion":1,"retention":{"days":30},"inputs":[{"name":"n","label":"N","type":"INTEGER","required":true}],
             "steps":[{"id":"a","name":"A","type":"SQL","connection":"%s","code":"SELECT {{ n }} x","dependsOn":[]}]}""";

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        TestServers.use("api", registry);
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcClient db;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private ScenarioRunner runner;
    @Autowired
    private ToolService tools;
    @MockitoBean
    private RunQueue queue;
    @TempDir
    Path work;
    /** A document step that reads step a of a run. */
    private static final String LINKED = "{\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":[{\"id\":\"a\",\"type\":\"SQL\",\"code\":\"SELECT 1 x\"},"
            + "{\"id\":\"doc\",\"type\":\"DOCUMENT\",\"code\":\"R\",\"dependsOn\":[\"a\"]}]},\"stepId\":\"doc\",\"runId\":\"%s\"}";
    private final JsonMapper json = JsonMapper.builder().build();
    private String connection;

    @BeforeEach
    void names() {
        connection = "c" + UUID.randomUUID().toString().substring(0, 8);
    }

    private MockHttpServletResponse call(MockHttpServletRequestBuilder request, String role, String body) throws Exception {
        if (role != null) {
            request.header("X-Dev-Role", role);
        }
        return mvc.perform(request.contentType("application/json").content(body == null ? "" : body)).andReturn().getResponse();
    }

    private JsonNode ok(MockHttpServletRequestBuilder request, String role, String body) throws Exception {
        MockHttpServletResponse response = call(request, role, body);
        assertThat(response.getStatus()).as(response.getContentAsString()).isBetween(200, 299);
        return response.getContentAsString().isEmpty() ? null : json.readTree(response.getContentAsString());
    }

    private void connect(String environment) throws Exception {
        db.sql("INSERT INTO data_source (name, environment, type, description) VALUES (?, ?, 'SQLSERVER', 'Trades')").params(connection, environment).update();
    }

    private String createTool() throws Exception {
        String id = ok(post("/api/tools"), ADMIN, "{\"name\":\"%s\",\"description\":\"\"}".formatted(UUID.randomUUID()))
                .get("id").asString();
        JsonNode saved = ok(put("/api/tools/" + id + "/versions/1"), ADMIN,
                "{\"revision\":1,\"definition\":" + DEFINITION.formatted(connection) + "}");
        assertThat(saved.get("revision").asInt()).isEqualTo(2);
        return id;
    }

    /** Someone other than the person who made the tool, because they cannot put it in production. */
    private MockHttpServletResponse promote(String id, int version, String target) throws Exception {
        return call(post("/api/tools/%s/versions/%d/promotion".formatted(id, version)), TOOL_ADMIN, "{\"target\":\"" + target + "\"}");
    }

    private String run(String id, Integer version, String role) throws Exception {
        return ok(post("/api/runs"), role, "{\"toolId\":\"%s\",\"version\":%s,\"inputs\":{\"n\":\"1\"}}".formatted(id, version))
                .get("id").asString();
    }

    /** Does what the background worker does. */
    private void succeed(String run) throws Exception {
        RunStore store = new RunStore(dataSource);
        assertThat(store.load(run).inputs()).containsEntry("n", 1L);
        store.begin(run);
        store.beginStep(run, "a");
        ResultStore results = ResultStore.connect(TestServers.storage(), null, "results");
        String path = "runs/" + run + "/a/1";
        try (PartWriter writer = new PartWriter(work, List.of(Column.of("x", ColumnType.LONG)), 10, (n, f) -> results.upload(path, n, f))) {
            for (long i = 0; i < 35; i++) {
                writer.write(new Object[] {i});
            }
            Manifest manifest = writer.finish();
            results.complete(path, manifest);
            store.completeStep(run, "a", path, manifest);
        }
        store.finish(run);
    }

    @Test
    void requiresSignInAndARole() throws Exception {
        assertThat(call(get("/api/tools"), null, null).getStatus()).isIn(401, 403);
        assertThat(call(get("/api/tools"), "Guest", null).getStatus()).isIn(401, 403);
        assertThat(call(get("/api/config"), null, null).getStatus()).isEqualTo(200);
        assertThat(ok(get("/api/me"), USER, null).get("editsTools").asBoolean()).isFalse();
        assertThat(call(get("/actuator/env"), ADMIN, null).getStatus()).isIn(401, 403, 404);
    }

    @Test
    void showsAdminsTheQueries() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        promote(id, 1, "SANDBOX");
        String run = run(id, 1, ADMIN);
        succeed(run);
        new RunStore(dataSource).recordQuery(run, "a", "SELECT 1 x");
        assertThat(ok(get("/api/runs/" + run + "/steps/a/query"), ADMIN, null).get("query").asString()).isEqualTo("SELECT 1 x");
        assertThat(call(get("/api/runs/" + run + "/steps/a/query"), USER, null).getStatus()).isEqualTo(403);
        assertThat(call(get("/api/runs/" + run + "/steps/zz/query"), ADMIN, null).getStatus()).isEqualTo(404);

        String request = """
                {"definition":{"schemaVersion":1,"retention":{"days":30},"inputs":[{"name":"n","type":"INTEGER"}],"steps":[{"id":"a","type":"SCRIPT","code":"x"},
                  {"id":"b","type":"SQL","connection":"c","code":"%s","dependsOn":["a"]}]},"stepId":"b","inputs":{"n":"%s"},"runId":%s}""";
        String text = "SELECT {{ n }} WHERE x IN ({{ a.x }})";
        JsonNode preview = ok(post("/api/runs/query-preview"), ADMIN, request.formatted(text, 7, '"' + run + '"'));
        assertThat(preview.get("query").asString()).startsWith("SELECT 7 WHERE x IN (SELECT [x] FROM OPENJSON(N'[[0],[1]");
        assertThat(ok(post("/api/runs/query-preview"), ADMIN, request.formatted(text, 7, null)).get("problem").asString()).contains("Run a test first");
        assertThat(ok(post("/api/runs/query-preview"), ADMIN, request.formatted("{% if", 7, null)).get("problem").asString()).contains("never closed");
        assertThat(ok(post("/api/runs/query-preview"), ADMIN, request.formatted(text, "abc", null)).get("problem").asString()).contains("valid number");
        assertThat(call(post("/api/runs/query-preview"), USER, request.formatted(text, 7, null)).getStatus()).isEqualTo(403);
    }

    @Test
    void reviewsAToolWhileItIsBuilt() throws Exception {
        String request = """
                {"definition":{"schemaVersion":1,"retention":{"days":30},"inputs":[{"name":"n","type":"INTEGER"}],"steps":[
                  {"id":"a","type":"SQL","connection":"c","code":"SELECT 1 AS x WHERE {% if n %} 1 = {{ n }} {% endif %}"},
                  {"id":"b","type":"SQL","connection":"c","code":"SELECT * FROM {{ a }} AS a","dependsOn":["a"]},
                  {"id":"c","type":"SCRIPT","code":"emit(x: inputs.n)"},{"id":"d","type":"SQL","connection":"c","code":"{% if"}]},
                 "cases":[{"n":"7"},{"n":""},{"n":"abc"}]}""";
        JsonNode review = ok(post("/api/runs/review"), ADMIN, request);
        assertThat(review.get("problems").valueStream().map(JsonNode::asString)).anyMatch(p -> p.contains("never closed")).anyMatch(p -> p.contains("Data source 'c'"));
        assertThat(review.get("uses").valueStream().map(u -> u.get("step").asString() + ":" + u.get("name").asString() + ":" + u.get("guarded").asBoolean()))
                .contains("a:n:true", "b:a:false", "c:n:true");
        JsonNode filled = review.get("cases").get(0);
        assertThat(filled.get("steps").valueStream().map(s -> s.get("stepId").asString())).containsExactly("a", "b", "d");
        assertThat(filled.get("steps").get(0).get("query").asString()).contains("1 = 7");
        assertThat(filled.get("inputs").get("n").isNumber()).isTrue();
        assertThat(filled.get("steps").get(0).get("problem").isNull()).isTrue();
        assertThat(filled.get("steps").get(1).get("waiting").asBoolean()).isTrue();
        JsonNode empty = review.get("cases").get(1).get("steps").get(0);
        assertThat(empty.get("problem").asString()).isEqualTo("The query ends after 'WHERE'");
        assertThat(empty.get("query").asString()).startsWith("SELECT 1");
        assertThat(review.get("cases").get(2).get("problem").asString()).contains("valid number");
        assertThat(call(post("/api/runs/review"), USER, request).getStatus()).isEqualTo(403);
    }

    @Test
    void showsWhatTheFunctionsPublished() throws Exception {
        connect("SANDBOX");
        JsonNode source = ok(get("/api/data-sources"), ADMIN, null).valueStream().filter(s -> connection.equals(s.get("name").asString()))
                .findFirst().orElseThrow();
        assertThat(source.get("sandbox").asBoolean()).isTrue();
        assertThat(source.get("live").asBoolean()).isFalse();
        assertThat(source.propertyNames()).containsExactlyInAnyOrder("name", "type", "description", "sandbox", "live", "publishedAt");
    }

    @Test
    void usersCannotBuildOrConfigure() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        for (MockHttpServletRequestBuilder request : List.of(get("/api/data-sources"), get("/api/tools/" + id),
                get("/api/tools/" + id + "/versions"), get("/api/tools/" + id + "/versions/1"))) {
            assertThat(call(request, USER, null).getStatus()).isEqualTo(403);
        }
        assertThat(call(post("/api/tools"), USER, "{\"name\":\"x\",\"description\":\"\"}").getStatus()).isEqualTo(403);
        assertThat(call(post("/api/tools/" + id + "/versions/1/promotion"), USER, "{\"target\":\"SANDBOX\"}").getStatus()).isEqualTo(403);
        assertThat(call(post("/api/runs"), USER, "{\"toolId\":\"" + id + "\",\"version\":1,\"inputs\":{\"n\":\"1\"}}").getStatus())
                .isEqualTo(403);
    }

    @Test
    void promotesThroughSandboxToLiveAndRollsBack() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(409);
        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        assertThat(call(put("/api/tools/" + id + "/versions/1"), ADMIN, "{\"revision\":2,\"definition\":" + DEFINITION.formatted(connection)
                + "}").getStatus()).isEqualTo(409);
        assertThat(promote(id, 1, "LIVE").getContentAsString()).contains("successfully in test");

        String sandboxRun = run(id, 1, ADMIN);
        succeed(sandboxRun);
        assertThat(call(get("/api/runs/" + sandboxRun), USER, null).getStatus()).isEqualTo(404);
        assertThat(promote(id, 1, "LIVE").getContentAsString()).contains("not set up for production");
        connect("LIVE");
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);

        String liveRun = run(id, null, USER);
        succeed(liveRun);
        assertThat(ok(get("/api/runs/" + liveRun), USER, null).at("/run/environment").asString()).isEqualTo("LIVE");
        assertThat(ok(get("/api/tools/" + id + "/form"), USER, null).toString()).contains("\"n\"").doesNotContain("SELECT");

        assertThat(ok(post("/api/tools/" + id + "/versions"), ADMIN, "{\"from\":1}").get("version").asInt()).isEqualTo(2);
        assertThat(call(post("/api/tools/" + id + "/versions"), ADMIN, "{\"from\":1}").getStatus()).isEqualTo(409);
        assertThat(promote(id, 2, "SANDBOX").getStatus()).isEqualTo(204);
        succeed(run(id, 2, ADMIN));
        assertThat(promote(id, 2, "LIVE").getStatus()).isEqualTo(204);
        assertThat(stages(id)).containsExactly("LIVE", "RETIRED");
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);
        assertThat(stages(id)).containsExactly("RETIRED", "LIVE");
        assertThat(db.sql("SELECT COUNT(*) FROM audit_event WHERE action LIKE 'PROMOTED%' AND subject = (SELECT name FROM item WHERE id = ?)")
                .param(id).query(Integer.class).single()).isEqualTo(5);
    }

    @Test
    void aVersionReplacedInTestCannotSkipTheSecondPerson() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        succeed(run(id, 1, ADMIN));
        String release = "/api/tools/" + id + "/versions/1/promotion";
        assertThat(call(post(release), ADMIN, "{\"target\":\"LIVE\"}").getContentAsString()).contains("someone else must put it in production");
        ok(post("/api/tools/" + id + "/versions"), ADMIN, "{\"from\":1}");
        assertThat(promote(id, 2, "SANDBOX").getStatus()).isEqualTo(204);
        assertThat(stages(id)).containsExactly("SANDBOX", "CANCELLED");
        assertThat(call(post(release), ADMIN, "{\"target\":\"LIVE\"}").getStatus()).isEqualTo(409);
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(409);
    }

    @Test
    void peopleAreKnownByAnIdAndNotByTheirName() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        UUID tool = UUID.fromString(id);
        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        succeed(run(id, 1, ADMIN));
        Person renamed = new Person("local-" + ADMIN, "new name");
        assertThatThrownBy(() -> tools.promote(tool, 1, Stage.LIVE, renamed)).hasMessageContaining("someone else must put it in production");
        tools.promote(tool, 1, Stage.LIVE, new Person("someone else", "local-" + ADMIN));
        assertThat(ok(get("/api/activity?from=2020-01-01&to=2099-01-01&find=someone else"), ADMIN, null).toString())
                .contains("\"actorId\":\"someone else\"", "\"actor\":\"local-" + ADMIN + "\"", "PROMOTED_LIVE");
    }

    @Test
    void cancelsAVersionBeforeProduction() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        String versions = "/api/tools/" + id + "/versions";
        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        succeed(run(id, 1, ADMIN));
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);
        assertThat(call(post(versions + "/1/cancellation"), ADMIN, null).getContentAsString()).contains("This one is in production");

        ok(post(versions), ADMIN, "{\"from\":1}");
        assertThat(call(post(versions + "/2/cancellation"), USER, null).getStatus()).isEqualTo(403);
        assertThat(call(post(versions + "/2/cancellation"), ADMIN, null).getStatus()).isEqualTo(204);
        assertThat(ok(post(versions), ADMIN, "{\"from\":2}").get("version").asInt()).isEqualTo(3);
        assertThat(promote(id, 3, "SANDBOX").getStatus()).isEqualTo(204);
        String testRun = run(id, 3, ADMIN);
        succeed(testRun);
        assertThat(call(post(versions + "/3/cancellation"), ADMIN, null).getStatus()).isEqualTo(204);
        assertThat(stages(id)).containsExactly("CANCELLED", "CANCELLED", "LIVE");

        assertThat(promote(id, 3, "LIVE").getContentAsString()).contains("cancelled cannot be put in production");
        assertThat(call(post("/api/runs"), ADMIN, "{\"toolId\":\"" + id + "\",\"version\":3,\"inputs\":{\"n\":\"1\"}}").getStatus()).isEqualTo(409);
        assertThat(ok(get("/api/runs/" + testRun), ADMIN, null).at("/run/status").asString()).isEqualTo("SUCCEEDED");
        JsonNode exported = ok(get("/api/packages?id=" + id), ADMIN, null);
        assertThat(exported.at("/items/0/version").asInt()).isEqualTo(1);
        ((ObjectNode) exported.at("/items/0/definition/inputs/0")).put("label", "Changed");
        assertThat(ok(post("/api/packages"), ADMIN, exported.toString()).at("/0/version").asInt()).isEqualTo(4);
        assertThat(stages(id)).containsExactly("DRAFT", "CANCELLED", "CANCELLED", "LIVE");
    }

    private List<String> stages(String id) throws Exception {
        return ok(get("/api/tools/" + id + "/versions"), ADMIN, null).valueStream().map(v -> v.get("stage").asString()).toList();
    }

    /** The body of a save. */
    private String draft(int revision, String label) {
        return "{\"revision\":" + revision + ",\"definition\":" + DEFINITION.formatted(connection).replace("\"label\":\"N\"", "\"label\":\"" + label + "\"") + "}";
    }

    @Test
    void detectsSimultaneousEditsAndUnknownFields() throws Exception {
        String id = createTool();
        String version = "/api/tools/" + id + "/versions/1";
        MockHttpServletResponse late = call(put(version), ADMIN, draft(1, "Mine"));
        assertThat(late.getStatus()).isEqualTo(409);
        assertThat(late.getContentAsString()).contains("Someone else");
        // The answer to the first try got lost, so the same is sent again.
        assertThat(ok(put(version), ADMIN, draft(1, "N")).get("revision").asInt()).isEqualTo(2);
        assertThat(call(put(version), ADMIN, "{\"revision\":2,\"definition\":{\"nope\":1}}").getStatus()).isEqualTo(400);
    }

    /** Sends requests at the same moment, and returns their statuses in the same order. */
    private List<Integer> together(List<Callable<Integer>> requests) throws Exception {
        CountDownLatch ready = new CountDownLatch(requests.size());
        try (ExecutorService people = Executors.newFixedThreadPool(requests.size())) {
            List<Future<Integer>> answers = requests.stream().map(request -> people.submit(() -> {
                ready.countDown();
                ready.await();
                return request.call();
            })).toList();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> answer : answers) {
                statuses.add(answer.get(60, TimeUnit.SECONDS));
            }
            return statuses;
        }
    }

    private List<Integer> together(int people, IntFunction<Callable<Integer>> request) throws Exception {
        return together(IntStream.range(0, people).mapToObj(request).toList());
    }

    @Test
    void ofPeopleWhoSaveAtTheSameTimeOneWins() throws Exception {
        String id = createTool();
        String version = "/api/tools/" + id + "/versions/1";
        List<Integer> saves = together(6, i -> () -> call(put(version), TOOL_ADMIN, draft(2, "Person " + i)).getStatus());
        assertThat(saves).containsOnly(200, 409).containsOnlyOnce(200);
        JsonNode stored = ok(get(version), ADMIN, null);
        assertThat(stored.get("revision").asInt()).isEqualTo(3);
        assertThat(stored.at("/definition/inputs/0/label").asString()).isEqualTo("Person " + saves.indexOf(200));

        String page = ok(post("/api/content"), WRITER, "{\"kind\":\"ARTICLE\",\"title\":\"" + UUID.randomUUID() + "\"}").get("id").asString();
        JsonNode draft = ok(get("/api/content/" + page + "/draft"), WRITER, null);
        List<Integer> edits = together(6, i -> () -> {
            ObjectNode body = json.createObjectNode().put("version", draft.get("version").asInt()).put("revision", draft.get("revision").asInt());
            body.set("content", draft.get("content").deepCopy());
            ((ObjectNode) body.get("content")).put("body", "<p>Person " + i + "</p>");
            return call(put("/api/content/" + page + "/draft"), WRITER, body.toString()).getStatus();
        });
        assertThat(edits).containsOnly(200, 409).containsOnlyOnce(200);
        JsonNode winner = ok(get("/api/content/" + page + "/draft"), WRITER, null);
        assertThat(winner.at("/content/body").asString()).contains("Person " + edits.indexOf(200));
        // Whoever won may not have got the answer. Sending the same again changes nothing.
        ObjectNode again = json.createObjectNode().put("version", draft.get("version").asInt()).put("revision", draft.get("revision").asInt());
        again.set("content", winner.get("content"));
        assertThat(ok(put("/api/content/" + page + "/draft"), WRITER, again.toString()).get("revision").asInt()).isEqualTo(winner.get("revision").asInt());
    }

    @Test
    void aListIsLoadedOnceHoweverManyPeopleOpenATool() throws Exception {
        connect("SANDBOX");
        String name = "once " + UUID.randomUUID();
        String id = create("LIST", name, "{\"schemaVersion\":1,\"steps\":[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"" + connection
                + "\",\"code\":\"SELECT 1 x\"}],\"list\":{\"valueColumn\":\"x\",\"refreshHours\":1}}");
        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        load(id, 1);
        db.sql("UPDATE run SET requested_at = DATEADD(DAY, -3, requested_at), started_at = DATEADD(DAY, -3, started_at), finished_at = DATEADD(DAY, -3, finished_at) WHERE item_id = ?")
                .param(id).update();
        assertThat(together(8, i -> () -> call(get("/api/lists/choices").param("name", name).param("environment", "SANDBOX"), ADMIN, null).getStatus())).containsOnly(200);
        assertThat(db.sql("SELECT COUNT(*) FROM run WHERE item_id = ?").param(id).query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void versionsMoveOnlyOnceHoweverManyPeopleAsk() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        assertThat(together(4, i -> () -> promote(id, 1, "SANDBOX").getStatus())).containsOnly(204, 409).containsOnlyOnce(204);
        succeed(run(id, 1, ADMIN));
        assertThat(together(4, i -> () -> promote(id, 1, "LIVE").getStatus())).containsOnly(204, 409).containsOnlyOnce(204);
        assertThat(together(4, i -> () -> call(post("/api/tools/" + id + "/versions"), ADMIN, "{\"from\":1}").getStatus())).containsOnly(201, 409).containsOnlyOnce(201);
        assertThat(stages(id)).containsExactly("DRAFT", "LIVE");

        // One person saves while another moves the version on. What is in test is what was saved, or the save is refused.
        List<Integer> both = together(List.of(() -> call(put("/api/tools/" + id + "/versions/2"), ADMIN, draft(1, "Late")).getStatus(), () -> promote(id, 2, "SANDBOX").getStatus()));
        assertThat(both.get(1)).isEqualTo(204);
        assertThat(ok(get("/api/tools/" + id + "/versions/2"), ADMIN, null).at("/definition/inputs/0/label").asString()).isEqualTo(both.getFirst() == 200 ? "Late" : "N");
    }

    @Test
    void pagesSortsAndSearchesResults() throws Exception {
        connect("SANDBOX");
        String run = run(createTool(), 1, ADMIN);
        succeed(run);
        String rows = "/api/runs/" + run + "/steps/a/rows";
        JsonNode page = ok(get(rows + "?offset=18&limit=4"), ADMIN, null);
        assertThat(page.get("total").asInt()).isEqualTo(35);
        assertThat(page.get("rows").toString()).isEqualTo("[[18],[19],[20],[21]]");
        assertThat(ok(get(rows + "?offset=34&limit=4"), ADMIN, null).get("rows").toString()).isEqualTo("[[34]]");
        assertThat(ok(get(rows + "?offset=99&limit=4"), ADMIN, null).get("rows").toString()).isEqualTo("[]");
        assertThat(ok(get(rows + "?limit=2&sort=x&descending=true"), ADMIN, null).get("rows").toString()).isEqualTo("[[34],[33]]");
        assertThat(ok(get(rows + "?search=33"), ADMIN, null).get("total").asInt()).isEqualTo(1);
        String filter = "{\"column\":\"x\",\"values\":[\"3\",\"5\",null]}";
        JsonNode filtered = ok(get(rows).param("filter", filter).param("filter", "{\"column\":\"y\",\"values\":[\"1\"]}"), ADMIN, null);
        assertThat(filtered.get("rows").toString() + filtered.get("total") + filtered.get("ignored")).isEqualTo("[[3],[5]]2[\"y\"]");
        assertThat(ok(get(rows.replace("/rows", "/summary")).param("measure", "SUM:x").param("filter", filter), ADMIN, null).get("rows").toString()).isEqualTo("[[\"8\"]]");
        assertThat(call(get(rows).param("filter", "x=3"), ADMIN, null).getStatus()).isEqualTo(400);
        assertThat(call(get(rows).param("filter", java.util.Collections.nCopies(11, filter).toArray(String[]::new)), ADMIN, null).getStatus()).isEqualTo(400);
        assertThat(call(get(rows + "?sort=zzz"), ADMIN, null).getStatus()).isEqualTo(400);
        assertThat(call(get(rows + "?limit=9999"), ADMIN, null).getStatus()).isEqualTo(400);
        assertThat(call(get(rows), USER, null).getStatus()).isEqualTo(404);
    }

    @Test
    void validatesInputsAndHandlesQueueFailure() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        String body = "{\"toolId\":\"" + id + "\",\"version\":1,\"inputs\":{\"n\":\"%s\"}}";
        assertThat(call(post("/api/runs"), ADMIN, body.formatted("abc")).getStatus()).isEqualTo(400);
        verify(queue, org.mockito.Mockito.never()).send(any());
        doThrow(new IllegalStateException("down")).when(queue).send(any());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> call(post("/api/runs"), ADMIN, body.formatted("1")))
                .rootCause().hasMessage("down");
        assertThat(db.sql("SELECT status FROM run WHERE item_id = ?").param(id).query(String.class).single()).isEqualTo("FAILED");
    }

    @Test
    void cancelsRuns() throws Exception {
        connect("SANDBOX");
        String run = run(createTool(), 1, ADMIN);
        ok(post("/api/runs/" + run + "/cancellation"), ADMIN, null);
        RunStore store = new RunStore(dataSource);
        org.mockito.Mockito.verify(queue).cancel(UUID.fromString(run));
        assertThat(store.hasStopped(run)).isTrue();
        store.finish(run);
        JsonNode detail = ok(get("/api/runs/" + run), ADMIN, null);
        assertThat(detail.at("/run/status").asString()).isEqualTo("CANCELLED");
        assertThat(detail.at("/steps/0/status").asString()).isEqualTo("SKIPPED");
        assertThat(call(post("/api/runs/" + run + "/cancellation"), ADMIN, null).getStatus()).isEqualTo(409);
    }

    private String create(String kind, String name, String definition) throws Exception {
        String id = ok(post("/api/tools"), ADMIN, "{\"kind\":\"%s\",\"name\":\"%s\",\"description\":\"\"}".formatted(kind, name)).get("id").asString();
        JsonNode saved = ok(put("/api/tools/" + id + "/versions/1"), ADMIN, "{\"revision\":1,\"definition\":" + definition + "}");
        assertThat(saved.get("problems").toString()).isEqualTo("[]");
        return id;
    }

    private JsonNode choices(String list, String environment, String role) throws Exception {
        return ok(get("/api/lists/choices").param("name", list).param("environment", environment), role, null);
    }

    /** Finishes the latest run of an item with one part holding the given numbers. */
    private void load(String item, long... values) throws Exception {
        String run = db.sql("SELECT TOP 1 id FROM run WHERE item_id = ? AND status = 'QUEUED' ORDER BY requested_at DESC").param(item)
                .query(String.class).single();
        RunStore store = new RunStore(dataSource);
        store.begin(run);
        store.beginStep(run, "a");
        ResultStore results = ResultStore.connect(TestServers.storage(), null, "results");
        String path = "runs/" + run + "/a/1";
        try (PartWriter writer = new PartWriter(work, List.of(Column.of("x", ColumnType.LONG), Column.of("g", ColumnType.STRING)), 100,
                (n, f) -> results.upload(path, n, f))) {
            for (long value : values) {
                writer.write(new Object[] {value, value % 2 == 0 ? "even" : "odd"});
            }
            Manifest manifest = writer.finish();
            results.complete(path, manifest);
            store.completeStep(run, "a", path, manifest);
        }
        store.finish(run);
    }

    @Test
    void sharedListsLoadInTheBackgroundAndLimitChoices() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String numbers = "numbers " + UUID.randomUUID();
        String groups = "groups " + UUID.randomUUID();
        String step = "[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"" + connection + "\",\"code\":\"SELECT 1 x\"}]";
        String numbersId = create("LIST", numbers, "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":" + step
                + ",\"list\":{\"valueColumn\":\"x\",\"groupColumn\":\"g\",\"refreshHours\":24}}");
        String groupsId = create("LIST", groups, "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"list\":{\"items\":[{\"value\":\"even\"},{\"value\":\"odd\"}]}}");
        assertThat(promote(numbersId, 1, "SANDBOX").getStatus()).isEqualTo(204);
        assertThat(promote(groupsId, 1, "SANDBOX").getStatus()).isEqualTo(204);
        assertThat(promote(groupsId, 1, "LIVE").getStatus()).isEqualTo(204);
        assertThat(choices(numbers, "SANDBOX", ADMIN).get("loading").asBoolean()).isTrue();
        assertThat(db.sql("SELECT COUNT(*) FROM run WHERE item_id = ?").param(numbersId).query(Integer.class).single()).isEqualTo(1);
        assertThat(promote(numbersId, 1, "LIVE").getStatus()).isEqualTo(409);

        String tool = create("TOOL", "chooser " + UUID.randomUUID(), """
                {"schemaVersion":1,"retention":{"days":30},"inputs":[{"name":"g","type":"TEXT","multiple":true,"list":"%s"},
                 {"name":"n","type":"INTEGER","multiple":true,"required":true,"list":"%s","parent":"g"},
                 {"name":"t","type":"TABLE","parent":"n","columns":[{"name":"by","label":"By","type":"DECIMAL","min":0,"max":9}]}],
                 "steps":%s}""".formatted(groups, numbers, step));
        String run = "{\"toolId\":\"" + tool + "\",\"version\":1,\"inputs\":{\"g\":[%s],\"n\":[%s]}}";
        assertThat(call(post("/api/runs"), ADMIN, run.formatted("", "1")).getContentAsString()).contains("still loading");
        load(numbersId, 1, 2, 3);
        assertThat(choices(numbers, "SANDBOX", ADMIN).toString()).contains("{\"value\":\"3\",\"label\":null,\"group\":\"odd\"}").contains("\"loading\":false");
        assertThat(call(post("/api/runs"), ADMIN, run.formatted("", "4")).getContentAsString()).contains("not one of the choices");
        assertThat(call(post("/api/runs"), ADMIN, run.formatted("\"even\"", "1")).getContentAsString()).contains("not one of the choices");
        String id = ok(post("/api/runs"), ADMIN, run.formatted("\"odd\"", "1,3")).get("id").asString();
        assertThat(ok(get("/api/runs/" + id + "/form"), ADMIN, null).at("/values/n").toString()).isEqualTo("[1,3]");
        load(tool, 1, 2, 3, 4);
        assertThat(ok(get("/api/runs/" + id + "/steps/a/summary?by=g&measure=SUM:x"), ADMIN, null).get("rows").toString())
                .isEqualTo("[[\"even\",\"6\"],[\"odd\",\"4\"]]");
        assertThat(call(get("/api/runs/" + id + "/steps/a/summary?by=g"), ADMIN, null).getStatus()).isEqualTo(400);
        assertThat(ok(get("/api/runs?toolId=" + tool), ADMIN, null).size()).isEqualTo(1);

        assertThat(call(get("/api/lists/choices").param("name", numbers).param("environment", "SANDBOX"), USER, null).getStatus()).isEqualTo(404);
        assertThat(promote(tool, 1, "SANDBOX").getStatus()).isEqualTo(204);
        assertThat(promote(tool, 1, "LIVE").getContentAsString()).contains("is not in production yet");
        assertThat(promote(numbersId, 1, "LIVE").getStatus()).isEqualTo(204);
        assertThat(promote(tool, 1, "LIVE").getStatus()).isEqualTo(204);
        load(numbersId, 7);
        assertThat(choices(numbers, "LIVE", USER).at("/items/0/value").asString()).isEqualTo("7");
        // An old list is loaded again for someone who may run tools. A reader gets it as it is, and starts nothing.
        db.sql("UPDATE run SET requested_at = DATEADD(DAY, -3, requested_at), started_at = DATEADD(DAY, -3, started_at), finished_at = DATEADD(DAY, -3, finished_at) WHERE item_id = ?")
                .param(numbersId).update();
        assertThat(choices(numbers, "LIVE", READER).toString()).contains("\"value\":\"7\"", "\"loading\":false");
        assertThat(choices(numbers, "LIVE", USER).get("loading").asBoolean()).isTrue();
        assertThat(ok(get("/api/tools?kind=LIST"), USER, null).toString()).contains(numbers).doesNotContain("chooser");
    }

    @Test
    void listsWithAWrongColumnCannotGoLive() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = create("LIST", "bad " + UUID.randomUUID(), "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\""
                + connection + "\",\"code\":\"SELECT 1 x\"}],\"list\":{\"valueColumn\":\"nope\"}}");
        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        load(id, 1);
        assertThat(promote(id, 1, "LIVE").getContentAsString()).contains("no column named 'nope'");
        assertThat(call(put("/api/tools/" + id + "/versions/1"), ADMIN, "{\"revision\":2,\"definition\":" + DEFINITION.formatted(connection) + "}")
                .getStatus()).isEqualTo(400);
    }

    private List<String> find(String query, String role) throws Exception {
        JsonNode hits = ok(get("/api/search").param("q", query), role, null);
        return hits.valueStream().map(h -> h.get("kind").asString() + " " + h.get("name").asString()).toList();
    }

    private String write(String kind, String title, String content) throws Exception {
        String id = ok(post("/api/content"), ADMIN, "{\"kind\":\"%s\",\"title\":\"%s\"}".formatted(kind, title)).get("id").asString();
        ok(put("/api/content/" + id + "/draft"), ADMIN, "{\"version\":1,\"revision\":1,\"content\":" + content + "}");
        return id;
    }

    private int publish(String id, int version, int revision) throws Exception {
        return call(post("/api/content/" + id + "/publication"), ADMIN, "{\"version\":%d,\"revision\":%d}".formatted(version, revision)).getStatus();
    }

    @Test
    void publishesContentAndFindsIt() throws Exception {
        String word = "w" + UUID.randomUUID().toString().substring(0, 8);
        String guide = write("GUIDE", "Notching " + word,
                "{\"title\":\"Notching %s\",\"keywords\":\"downgrade\",\"body\":\"<h2>Start</h2>\\n<p>Pick a <strong>country</strong> at 100%% first</p>\"}".formatted(word));
        assertThat(find(word, USER)).isEmpty();
        assertThat(call(get("/api/content/" + guide), USER, null).getStatus()).isEqualTo(404);
        assertThat(publish(guide, 1, 1)).isEqualTo(409);
        assertThat(publish(guide, 1, 2)).isEqualTo(204);
        assertThat(ok(get("/api/content/" + guide), USER, null).at("/content/body").asString()).contains("country");

        for (String query : List.of("how to " + word, word + " DOWNGRADE", word + " 100%", "notch " + word)) {
            assertThat(find(query, USER)).as(query).containsExactly("GUIDE Notching " + word);
        }
        assertThat(find(word + " 5%", USER)).isEmpty();
        assertThat(find(word + "_", USER)).isEmpty();
        assertThat(ok(get("/api/search").param("q", word + " country"), USER, null).at("/0/description").asString())
                .isEqualTo("Start Pick a country at 100% first");

        JsonNode edited = ok(put("/api/content/" + guide + "/draft"), ADMIN,
                "{\"version\":1,\"revision\":2,\"content\":{\"title\":\"Changed\",\"body\":\"<p>x</p>\"}}");
        assertThat(edited.get("version").asInt()).isEqualTo(2);
        assertThat(find(word, USER)).containsExactly("GUIDE Notching " + word);
        assertThat(call(delete("/api/content/" + guide + "/publication"), ADMIN, null).getStatus()).isEqualTo(204);
        assertThat(find(word, ADMIN)).isEmpty();
        assertThat(call(get("/api/tools/" + guide + "/form"), USER, null).getStatus()).isEqualTo(404);
    }

    @Test
    void remembersHowFarEachPersonIsThroughATour() throws Exception {
        String word = "t" + UUID.randomUUID().toString().substring(0, 8);
        String content = """
                {"title":"%s","tour":{"automatic":true,"adminsOnly":%s,"stops":[{"page":"/","target":"home-search","title":"Search","text":"<p>Type here</p>"},
                  {"page":"%s","target":"","title":"","text":"%s"}]}}""";
        String tour = ok(post("/api/content"), ADMIN, "{\"kind\":\"TOUR\",\"title\":\"%s\"}".formatted(word)).get("id").asString();
        assertThat(publish(tour, 1, 1)).isEqualTo(400);
        String draft = "{\"version\":1,\"revision\":%d,\"content\":%s}";
        assertThat(call(put("/api/content/" + tour + "/draft"), ADMIN, draft.formatted(1, content.formatted(word, false, "//example.com", "<p>x</p>"))).getStatus()).isEqualTo(400);
        ok(put("/api/content/" + tour + "/draft"), ADMIN, draft.formatted(1, content.formatted(word, false, "/lists", "<p>x</p>")));
        assertThat(call(post("/api/content/" + tour + "/publication"), ADMIN, "{\"version\":1,\"revision\":2}").getContentAsString()).contains("only admins can open");
        ok(put("/api/content/" + tour + "/draft"), ADMIN, draft.formatted(2, content.formatted(word, false, "/tools", " ")));
        assertThat(call(post("/api/content/" + tour + "/publication"), ADMIN, "{\"version\":1,\"revision\":3}").getContentAsString()).contains("text of stop 2");
        ok(put("/api/content/" + tour + "/draft"), ADMIN, draft.formatted(3, content.formatted(word, true, "/tools/a/manage", "<p>x</p>")));
        assertThat(publish(tour, 1, 4)).isEqualTo(204);

        assertThat(find(word, ADMIN)).containsExactly("TOUR " + word);
        assertThat(find(word, USER)).isEmpty();
        assertThat(tour(tour, USER)).isNull();
        assertThat(call(get("/api/content/" + tour), USER, null).getStatus()).isEqualTo(404);
        assertThat(call(put("/api/tours/" + tour + "/progress"), USER, "{\"stop\":1,\"finished\":false}").getStatus()).isEqualTo(404);

        ok(put("/api/content/" + tour + "/draft"), ADMIN, draft.formatted(4, content.formatted(word, false, "/tools", "<p>x</p>")));
        assertThat(publish(tour, 2, 1)).isEqualTo(204);
        assertThat(find(word, USER)).containsExactly("TOUR " + word);
        assertThat(tour(tour, USER).get("page").asString()).isEqualTo("/");
        assertThat(tour(tour, USER).get("automatic").asBoolean()).isTrue();
        assertThat(tour(tour, USER).get("stop").isNull()).isTrue();
        for (String progress : List.of("{\"stop\":1,\"finished\":false}", "{\"stop\":1,\"finished\":true}", "{\"stop\":0,\"finished\":false}")) {
            assertThat(call(put("/api/tours/" + tour + "/progress"), USER, progress).getStatus()).isEqualTo(204);
        }
        assertThat(tour(tour, USER).get("stop").asInt()).isZero();
        assertThat(tour(tour, USER).get("finished").asBoolean()).isTrue();
        assertThat(tour(tour, ADMIN).get("finished").asBoolean()).isFalse();
        assertThat(call(put("/api/tours/" + tour + "/progress"), USER, "{\"stop\":-1,\"finished\":false}").getStatus()).isEqualTo(400);
    }

    private JsonNode tour(String id, String role) throws Exception {
        return ok(get("/api/tours"), role, null).valueStream().filter(t -> t.get("id").asString().equals(id)).findFirst().orElse(null);
    }

    @Test
    void linksMustBeWebAddresses() throws Exception {
        String word = "l" + UUID.randomUUID().toString().substring(0, 8);
        String link = write("LINK", word, "{\"title\":\"%s\",\"url\":\"javascript:alert(1)\"}".formatted(word));
        assertThat(publish(link, 1, 2)).isEqualTo(400);
        ok(put("/api/content/" + link + "/draft"), ADMIN,
                "{\"version\":1,\"revision\":2,\"content\":{\"title\":\"%s\",\"url\":\"https://example.com/a?b=c\"}}".formatted(word));
        assertThat(publish(link, 1, 3)).isEqualTo(204);
        assertThat(ok(get("/api/search").param("q", word), USER, null).at("/0/link").asString()).isEqualTo("https://example.com/a?b=c");
        assertThat(ok(get("/api/content"), ADMIN, null).toString()).contains(word);
    }

    @Test
    void searchShowsOnlyWhatARoleCanOpen() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        String name = ok(get("/api/tools/" + id), ADMIN, null).get("name").asString();
        assertThat(find(name, USER)).isEmpty();
        assertThat(ok(get("/api/search").param("q", name), ADMIN, null).at("/0/link").asString()).isEqualTo("/tools/" + id + "/design/latest");
        assertThat(find("connections", ADMIN)).contains("PAGE Data sources");
        assertThat(find("connections", USER)).doesNotContain("PAGE Data sources");
        promote(id, 1, "SANDBOX");
        succeed(run(id, 1, ADMIN));
        connect("LIVE");
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);
        assertThat(publish(write("GUIDE", "About " + name, "{\"title\":\"About %s\",\"body\":\"<p>x</p>\"}".formatted(name)), 1, 2)).isEqualTo(204);
        assertThat(find(name.toUpperCase(java.util.Locale.ROOT), USER)).containsExactly("TOOL " + name, "GUIDE About " + name);
        assertThat(find("run history", USER)).contains("PAGE Runs");
        assertThat(find(" ? ", USER)).isEmpty();
        for (MockHttpServletRequestBuilder request : List.of(get("/api/content"), get("/api/content/" + id + "/draft"),
                delete("/api/content/" + id + "/publication"))) {
            assertThat(call(request, USER, null).getStatus()).isEqualTo(403);
        }
        assertThat(call(post("/api/content"), USER, "{\"kind\":\"GUIDE\",\"title\":\"x\"}").getStatus()).isEqualTo(403);
        assertThat(call(get("/api/search").param("q", "x".repeat(201)), USER, null).getStatus()).isEqualTo(400);
    }

    @Test
    void finishedRunsWaitUntilTheirOwnerHasSeenThem() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        promote(id, 1, "SANDBOX");
        succeed(run(id, 1, ADMIN));
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);
        assertThat(call(get("/api/runs/latest?toolId=" + id), USER, null).getContentAsString()).isEqualTo("null");
        String run = run(id, null, USER);
        assertThat(ok(get("/api/runs/latest?toolId=" + id), USER, null).get("id").asString()).isEqualTo(run);
        assertThat(call(get("/api/runs/latest?toolId=" + id), ADMIN, null).getContentAsString()).isEqualTo("null");
        assertThat(ok(get("/api/runs/waiting"), USER, null).toString()).contains(run);
        ok(post("/api/runs/" + run + "/seen"), USER, null);
        succeed(run);
        ok(post("/api/runs/" + run + "/seen"), ADMIN, null);
        assertThat(ok(get("/api/runs/" + run), USER, null).get("unseen").asBoolean()).isTrue();
        assertThat(ok(get("/api/runs/" + run), ADMIN, null).get("unseen").asBoolean()).isFalse();
        assertThat(ok(get("/api/runs/waiting"), USER, null).toString()).contains(run);
        assertThat(ok(get("/api/runs/waiting"), ADMIN, null).toString()).doesNotContain(run);
        ok(post("/api/runs/" + run + "/seen"), USER, null);
        assertThat(ok(get("/api/runs/waiting"), USER, null).toString()).doesNotContain(run);
        String another = run(id, null, USER);
        succeed(another);
        ok(post("/api/runs/" + run(id, null, USER) + "/cancellation"), USER, null);
        assertThat(ok(get("/api/runs/latest?toolId=" + id), USER, null).get("id").asString()).isEqualTo(another);
        ok(post("/api/runs/seen"), USER, null);
        assertThat(ok(get("/api/runs/waiting"), USER, null).toString()).doesNotContain(another);
    }

    private static String file(String... items) {
        return "{\"format\":\"explorer-desktop\",\"formatVersion\":1,\"items\":[" + String.join(",", items) + "]}";
    }

    private JsonNode check(String file) throws Exception {
        return ok(post("/api/packages/check"), ADMIN, file).get(0);
    }

    @Test
    void aToolCanBeChangedInAFile() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        String exported = call(get("/api/packages").param("id", id), ADMIN, null).getContentAsString();
        assertThat(check(exported).get("action").asString()).isEqualTo("UNCHANGED");
        String edited = exported.replace("SELECT {{ n }} x", "SELECT {{ n }} AS y");

        JsonNode plan = check(edited);
        assertThat(plan.get("action").asString()).isEqualTo("REPLACE_DRAFT");
        assertThat(plan.get("overwrites").asBoolean()).isFalse();
        assertThat(ok(get("/api/tools/" + id + "/versions/1"), ADMIN, null).at("/definition/steps/0/code").asString()).isEqualTo("SELECT {{ n }} x");
        JsonNode done = ok(post("/api/packages"), ADMIN, edited).get(0);
        assertThat(done.get("id").asString()).isEqualTo(id);
        assertThat(ok(get("/api/tools/" + id + "/versions/1"), ADMIN, null).at("/definition/steps/0/code").asString()).isEqualTo("SELECT {{ n }} AS y");

        // The draft has moved on since the export, so an older file could undo someone's work.
        String older = exported.replace("SELECT {{ n }} x", "SELECT 3 z");
        assertThat(check(older).get("overwrites").asBoolean()).isTrue();
        assertThat(call(post("/api/packages"), ADMIN, older).getStatus()).isEqualTo(409);
        ok(post("/api/packages").param("overwrite", "true"), ADMIN, older);

        assertThat(promote(id, 1, "SANDBOX").getStatus()).isEqualTo(204);
        assertThat(check(edited).get("action").asString()).isEqualTo("NEW_DRAFT");
        assertThat(ok(post("/api/packages"), ADMIN, edited).get(0).get("version").asInt()).isEqualTo(2);
        assertThat(stages(id)).containsExactly("DRAFT", "SANDBOX");
        assertThat(call(get("/api/packages").param("id", id).param("version", "1"), ADMIN, null).getContentAsString()).contains("SELECT 3 z");
    }

    @Test
    void importsMakeOnlyDraftsAndAllOrNothing() throws Exception {
        String name = "Import " + UUID.randomUUID();
        String id = UUID.randomUUID().toString();
        String list = "{\"kind\":\"LIST\",\"name\":\"%s\",\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"list\":{\"items\":[{\"value\":\"A\"}]}}}".formatted(name);
        String tool = """
                {"id":"%s","kind":"TOOL","name":"%s","description":"Made elsewhere","definition":{"schemaVersion":1,"retention":{"days":30},
                 "inputs":[{"name":"c","type":"TEXT","list":"%s"}],"steps":[{"id":"a","type":"SQL","connection":"nowhere","code":["SELECT 1 AS x","WHERE 1=1"]}]}}"""
                .formatted(id, name, name);
        assertThat(call(post("/api/packages"), ADMIN, file(list, "{\"kind\":\"TOOL\",\"name\":\"Broken\"}")).getContentAsString()).contains("Broken: A TOOL needs a definition");
        assertThat(ok(post("/api/packages/check"), ADMIN, file(list, list)).get(1).at("/errors/0").asString()).isEqualTo("It is in the file twice");
        assertThat(check(file(list)).get("action").asString()).isEqualTo("CREATE");
        assertThat(check(file("{\"name\":\"No kind\"}")).at("/errors/0").asString()).startsWith("kind is missing");

        JsonNode done = ok(post("/api/packages"), ADMIN, file(list, tool));
        assertThat(done.get(1).get("id").asString()).isEqualTo(id);
        assertThat(done.get(1).get("problems").toString()).contains("nowhere");
        assertThat(stages(id)).containsExactly("DRAFT");
        JsonNode both = json.readTree(call(get("/api/packages").param("id", id).param("lists", "true"), ADMIN, null).getContentAsString());
        assertThat(both.get("items").valueStream().map(i -> i.get("kind").asString())).containsExactly("TOOL", "LIST");
        assertThat(both.at("/items/0/definition/steps/0/code").isArray()).isTrue();
        assertThat(check(file(tool.replace("Made elsewhere", "Other").replace("\"name\":\"" + name, "\"name\":\"New " + name))).get("notes").toString())
                .contains("It keeps its name here", "description here stays");
        assertThat(check(file("{\"id\":\"%s\",\"kind\":\"GUIDE\",\"content\":{\"title\":\"x\"}}".formatted(id))).at("/errors/0").asString()).contains("another kind");
    }

    @Test
    void picturesTravelWithTheirPage() throws Exception {
        byte[] picture = java.util.Base64.getDecoder().decode("R0lGODlhAQABAAAAACwAAAAAAQABAAA=");
        MockHttpServletResponse added = mvc.perform(post("/api/images").header("X-Dev-Role", ADMIN).contentType("image/gif").content(picture)).andReturn().getResponse();
        String image = json.readTree(added.getContentAsString()).get("id").asString();
        MockHttpServletResponse shown = call(get("/api/images/" + image), USER, null);
        assertThat(shown.getContentAsByteArray()).isEqualTo(picture);
        assertThat(shown.getContentType()).isEqualTo("image/gif");
        assertThat(mvc.perform(post("/api/images").header("X-Dev-Role", ADMIN).contentType("image/svg+xml").content("<svg/>")).andReturn().getResponse().getStatus()).isEqualTo(400);
        assertThat(mvc.perform(post("/api/images").header("X-Dev-Role", USER).contentType("image/gif").content(picture)).andReturn().getResponse().getStatus()).isEqualTo(403);
        assertThat(call(get("/api/images/none"), USER, null).getStatus()).isEqualTo(404);

        String title = "Picture " + UUID.randomUUID();
        String page = write("GUIDE", title, "{\"title\":\"%s\",\"body\":\"<p>See</p><img src=\\\"image:%s\\\" alt=\\\"Map\\\">\"}".formatted(title, image));
        String exported = call(get("/api/packages").param("id", page), ADMIN, null).getContentAsString();
        assertThat(json.readTree(exported).at("/items/0/images/" + image).asString()).startsWith("data:image/gif;base64,");
        db.sql("DELETE FROM content_image WHERE id = ?").param(image).update();
        ok(post("/api/packages"), ADMIN, exported.replace("<p>See</p>", "<p>Look</p>"));
        assertThat(call(get("/api/images/" + image), USER, null).getStatus()).isEqualTo(200);
        assertThat(ok(get("/api/content/" + page + "/draft"), ADMIN, null).at("/content/body").asString()).startsWith("<p>Look</p>").contains("image:" + image);
    }

    @Test
    void questionGuidesArePublishedOnceTheyAreComplete() throws Exception {
        String title = "Which " + UUID.randomUUID();
        String content = """
                {"title":"%s","questions":{"steps":[{"id":"q","type":"QUESTION","title":"What is it?","answers":[{"id":"a","label":"Zeppelin","next":%s}]},
                 {"id":"r","type":"RESULT","title":"Done"}]}}""";
        String id = write("QUESTIONS", title, content.formatted(title, "null"));
        assertThat(ok(get("/api/content/" + id + "/draft"), ADMIN, null).at("/problems/0").asString()).contains("does not say where the answer 'Zeppelin' leads");
        assertThat(publish(id, 1, 2)).isEqualTo(400);
        ok(put("/api/content/" + id + "/draft"), ADMIN, "{\"version\":1,\"revision\":2,\"content\":" + content.formatted(title, "\"r\"") + "}");
        assertThat(publish(id, 1, 3)).isEqualTo(204);
        assertThat(find("zeppelin " + title.substring(6), USER)).containsExactly("QUESTIONS " + title);
        assertThat(ok(get("/api/content/library"), USER, null).toString()).contains(title);

        ok(put("/api/content/" + id + "/draft"), ADMIN, "{\"version\":1,\"revision\":3,\"content\":{\"title\":\"%s two\"}}".formatted(title));
        assertThat(ok(get("/api/content/" + id + "/versions"), ADMIN, null).valueStream().map(v -> v.get("stage").asString())).containsExactly("DRAFT", "LIVE");
        assertThat(ok(get("/api/content/" + id + "/versions/1"), ADMIN, null).get("title").asString()).isEqualTo(title);
        assertThat(call(delete("/api/content/" + id), ADMIN, null).getStatus()).isEqualTo(409);
        call(delete("/api/content/" + id + "/publication"), ADMIN, null);
        assertThat(call(delete("/api/content/" + id), USER, null).getStatus()).isEqualTo(403);
        assertThat(call(delete("/api/content/" + id), ADMIN, null).getStatus()).isEqualTo(204);
        assertThat(call(get("/api/content/" + id + "/versions"), ADMIN, null).getStatus()).isEqualTo(404);
    }

    @Test
    void servesEveryPageOfTheWebApplication() throws Exception {
        String routes = java.nio.file.Files.readString(Path.of("../web/src/app/routes.ts"));
        List<String> paths = java.util.regex.Pattern.compile("path: '([^'*]+)'").matcher(routes).results().map(m -> "/" + m.group(1).replaceAll(":\\w+", "x")).toList();
        assertThat(paths).hasSizeGreaterThan(10);
        for (String path : paths) {
            assertThat(call(get(path), USER, null).getForwardedUrl()).as(path).isEqualTo("/index.html");
        }
    }

    @Test
    void onlyAdminsCanMoveToolsInAndOut() throws Exception {
        connect("SANDBOX");
        for (MockHttpServletRequestBuilder request : List.of(get("/api/packages").param("id", UUID.randomUUID().toString()), get("/api/packages/schema"),
                get("/api/packages/instructions"), post("/api/packages"), post("/api/packages/check"))) {
            assertThat(call(request, USER, "{}").getStatus()).isEqualTo(403);
        }
        assertThat(call(get("/api/packages").param("id", UUID.randomUUID().toString()), ADMIN, null).getStatus()).isEqualTo(404);
        assertThat(ok(get("/api/packages/schema"), ADMIN, null).has("$defs")).isTrue();
        assertThat(call(get("/api/packages/instructions"), ADMIN, null).getContentAsString()).contains("- `" + connection + "` (SQLSERVER, sandbox): Trades").doesNotContain("{{SCHEMA}}", "{{LISTS}}");
    }

    @Test
    void resultsCanBeTakenAwayAndCompared() throws Exception {
        connect("SANDBOX");
        String id = createTool();
        promote(id, 1, "SANDBOX");
        String first = run(id, 1, ADMIN);
        String second = run(id, 1, ADMIN);
        succeed(first);
        succeed(second);
        String step = "/api/runs/" + second + "/steps/a/";

        MockHttpServletResponse csv = call(get(step + "export").param("format", "CSV").param("sort", "x").param("descending", "true")
                .param("filter", "{\"column\":\"x\",\"values\":[\"3\",\"30\"]}"), ADMIN, null);
        assertThat(csv.getContentAsString()).isEqualTo("\ufeff\"x\"\r\n30\r\n3\r\n");
        assertThat(csv.getHeader("Content-Disposition")).isEqualTo("attachment");
        byte[] excel = call(get(step + "export").param("format", "XLSX"), ADMIN, null).getContentAsByteArray();
        Path file = Files.write(work.resolve("result.xlsx"), excel);
        try (var zip = new ZipFile(file.toFile())) {
            String sheet = new String(zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).readAllBytes(), StandardCharsets.UTF_8);
            assertThat(sheet).contains("<v>34</v>");
            assertThat(zip.getEntry("xl/worksheets/sheet2.xml")).isNotNull();
        }
        assertThat(db.sql("SELECT COUNT(*) FROM audit_event WHERE action = 'RESULT_EXPORTED' AND subject = ?").param(second).query(Integer.class).single()).isEqualTo(2);
        assertThat(call(get(step + "export").param("format", "CSV"), USER, null).getStatus()).isEqualTo(404);
        assertThat(call(get(step + "export").param("format", "PDF"), ADMIN, null).getStatus()).isEqualTo(400);

        assertThat(ok(get(step + "changes").param("since", first).param("measure", "x"), ADMIN, null).get("total").asInt()).isZero();
        JsonNode all = ok(get(step + "changes").param("since", first).param("measure", "x").param("unchanged", "true"), ADMIN, null);
        assertThat(all.get("rows").toString()).isEqualTo("[[\"595\",\"595\",\"0\"]]");
        assertThat(all.get("columns").valueStream().map(c -> c.get("name").asString())).containsExactly("x before", "x after", "x change");
        assertThat(call(get(step + "changes").param("since", first).param("measure", "y"), ADMIN, null).getContentAsString()).contains("no column 'y'");
        String elsewhere = createTool();
        promote(elsewhere, 1, "SANDBOX");
        assertThat(call(get(step + "changes").param("since", run(elsewhere, 1, ADMIN)).param("measure", "x"), ADMIN, null).getStatus()).isEqualTo(400);

        String asked = ok(post("/api/runs"), ADMIN, "{\"toolId\":\"%s\",\"version\":1,\"inputs\":{\"n\":\"1\"},\"reuse\":true}".formatted(id)).get("id").asString();
        assertThat(db.sql("SELECT DATEDIFF(HOUR, reuse_since, SYSUTCDATETIME()) FROM run WHERE id = ?").param(asked).query(Integer.class).single()).isEqualTo(24);
    }

    @Test
    void onlyToolAdminsSeeWhyAStepFailed() throws Exception {
        String run = run(liveTool(), null, USER);
        RunStore store = new RunStore(dataSource);
        store.begin(run);
        store.beginStep(run, "a");
        store.failStep(run, "a", "The query failed", "Invalid object name 'secret_table'");
        store.finish(run);
        assertThat(ok(get("/api/runs/" + run), TOOL_ADMIN, null).at("/steps/0/errorDetail").asString()).contains("secret_table");
        for (String role : List.of(USER, READER)) {
            assertThat(ok(get("/api/runs/" + run), role, null).toString()).contains("The query failed").doesNotContain("secret_table");
        }
    }

    @Test
    void aRunStaysWhenItsResultsAreDeleted() throws Exception {
        String tool = liveTool();
        String run = run(tool, null, USER);
        succeed(run);
        RunStore store = new RunStore(dataSource);
        store.keepFor(run, 30);
        assertThat(ok(get("/api/runs/" + run), USER, null).at("/run/keepUntil").asString()).isNotEmpty();
        store.recordDeleted(run);
        JsonNode detail = ok(get("/api/runs/" + run), USER, null);
        assertThat(detail.at("/run/resultsDeletedAt").asString()).isNotEmpty();
        assertThat(detail.at("/run/status").asString()).isEqualTo("SUCCEEDED");
        MockHttpServletResponse rows = call(get("/api/runs/" + run + "/steps/a/rows"), USER, null);
        assertThat(rows.getStatus()).isEqualTo(404);
        assertThat(rows.getContentAsString()).contains("keeps them for a limited time");
    }

    @Test
    void protectedRunsReadTheirDataAgain() throws Exception {
        String tool = liveTool();
        db.sql("UPDATE item_version SET definition = JSON_MODIFY(definition, '$.retention.locked', CAST(1 AS BIT)) WHERE item_id = ?").param(tool).update();
        assertThat(ok(get("/api/tools/" + tool + "/form"), USER, null).get("lockedResults").asBoolean()).isTrue();
        String run = ok(post("/api/runs"), USER, "{\"toolId\":\"%s\",\"inputs\":{\"n\":\"1\"},\"reuse\":true}".formatted(tool)).get("id").asString();
        assertThat(db.sql("SELECT COUNT(*) FROM run WHERE id = ? AND reuse_since IS NULL").param(run).query(Integer.class).single()).isEqualTo(1);
        succeed(run);
        assertThat(ok(get("/api/runs/" + run), USER, null).get("lockMissing").asBoolean()).isTrue();
    }

    @Test
    void refusesRequestsThatAreTooLarge() throws Exception {
        byte[] large = new byte[7 * 1024 * 1024];
        assertThat(upload(large, USER).getStatus()).isEqualTo(403);
        MockHttpServletResponse refused = upload(large, TOOL_ADMIN);
        assertThat(refused.getStatus()).isEqualTo(413);
        assertThat(refused.getContentAsString()).contains("At most 6 MB");
        assertThat(call(post("/api/tools"), TOOL_ADMIN, " ".repeat(large.length)).getStatus()).isEqualTo(413);
        assertThat(call(post("/api/packages/check"), USER, "{}").getStatus()).isEqualTo(403);
        assertThat(call(post("/api/packages/check"), TOOL_ADMIN, " ".repeat(large.length)).getStatus()).isEqualTo(400);
    }

    private MockHttpServletResponse upload(byte[] data, String role) throws Exception {
        return mvc.perform(post("/api/templates").header("X-Dev-Role", role).contentType("application/octet-stream").content(data)).andReturn().getResponse();
    }

    @Test
    void documentsAreMadeFromStoredTemplates() throws Exception {
        connect("SANDBOX");
        BlobContainerClient templates = new BlobServiceClientBuilder().connectionString(TestServers.storage()).buildClient().createBlobContainerIfNotExists(TemplateStore.CONTAINER);
        String id = createTool();
        String query = "{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"%s\",\"code\":\"SELECT {{ n }} x\"}".formatted(connection);
        String definition = "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"inputs\":[{\"name\":\"n\",\"type\":\"INTEGER\",\"required\":true}],\"steps\":[" + query + ",{\"id\":\"doc\",\"type\":\"DOCUMENT\",\"code\":\"Report {{ n }}\",\"dependsOn\":[%s]%s}]}";
        promote(id, 1, "SANDBOX");
        String tested = run(id, 1, ADMIN);
        succeed(tested);

        String forStep = "{\"definition\":%s,\"stepId\":\"doc\",\"runId\":\"%s\"}";
        String linked = definition.formatted("\"a\"", "");
        byte[] starter = call(post("/api/templates/starter?format=EXCEL"), TOOL_ADMIN, forStep.formatted(linked, tested)).getContentAsByteArray();
        assertThat(upload(starter, USER).getStatus()).isEqualTo(403);
        assertThat(upload("no".getBytes(StandardCharsets.UTF_8), TOOL_ADMIN).getContentAsString()).contains("Use a .docx or .xlsx file");
        JsonNode added = json.readTree(upload(starter, TOOL_ADMIN).getContentAsString());
        assertThat(added.get("names").toString()).isEqualTo("[\"n\",\"a\"]");
        String template = added.get("id").asString();
        assertThat(call(get("/api/templates/" + template + "/file"), TOOL_ADMIN, null).getContentAsByteArray()).isEqualTo(starter);
        assertThat(templates.getBlobClient(template).exists()).isTrue();

        String fields = "/api/templates/" + template + "/fields";
        assertThat(ok(post(fields), ADMIN, forStep.formatted(linked, tested)).toString()).contains("{\"text\":\"a.x\",\"place\":\"a!A2\",\"problem\":null}");
        assertThat(ok(post(fields), ADMIN, forStep.formatted(definition.formatted("", ""), tested)).toString()).contains("reads step 'a' but is not linked to it");

        String file = ",\"template\":{\"id\":\"%s\",\"name\":\"r.xlsx\"}";
        int draft = ok(post("/api/tools/" + id + "/versions"), ADMIN, "{\"from\":1}").get("version").asInt();
        String version = "/api/tools/" + id + "/versions/" + draft;
        assertThat(ok(put(version), ADMIN, "{\"revision\":1,\"definition\":" + definition.formatted("\"a\"", file.formatted("f".repeat(64))) + "}").get("problems").toString()).contains("is not stored here");
        assertThat(ok(put(version), ADMIN, "{\"revision\":2,\"definition\":" + definition.formatted("", file.formatted(template)) + "}").get("problems").toString()).contains("(a!A2 of the template)");
        assertThat(ok(put(version), ADMIN, "{\"revision\":3,\"definition\":" + definition.formatted("\"a\"", file.formatted(template)) + "}").get("problems").toString()).isEqualTo("[]");

        String run = run(id, draft, ADMIN);
        succeed(run);
        Manifest document = new Manifest(List.of(), List.of(new Part("Report é 1.xlsx", 0, starter.length)));
        ResultStore results = ResultStore.connect(TestServers.storage(), null, "results");
        results.upload("runs/" + run + "/doc/1", "Report é 1.xlsx", Files.write(work.resolve("doc.xlsx"), starter));
        results.complete("runs/" + run + "/doc/1", document);
        db.sql("UPDATE run_step SET status = 'SUCCEEDED', result_path = ? WHERE run_id = ? AND step_id = 'doc'").params("runs/" + run + "/doc/1", run).update();
        assertThat(ok(get("/api/runs/" + run + "/form"), ADMIN, null).get("documents").toString()).isEqualTo("[\"doc\"]");
        MockHttpServletResponse download = call(get("/api/runs/" + run + "/steps/doc/document"), ADMIN, null);
        assertThat(download.getContentAsByteArray()).isEqualTo(starter);
        assertThat(download.getHeader("Content-Disposition")).startsWith("attachment").contains("Report%20%C3%A9%201.xlsx");
        assertThat(call(get("/api/runs/" + run + "/steps/doc/document"), USER, null).getStatus()).isEqualTo(404);
        assertThat(call(get("/api/runs/" + run + "/steps/a/document"), ADMIN, null).getContentAsString()).contains("does not make a document");
        assertThat(call(get("/api/runs/" + run + "/steps/doc/rows"), ADMIN, null).getContentAsString()).contains("Download it to see it");
        assertThat(db.sql("SELECT detail FROM audit_event WHERE action = 'RESULT_EXPORTED' AND subject = ?").param(run).query(String.class).single()).isEqualTo("doc as EXCEL");

        String exported = call(get("/api/packages?id=" + id), ADMIN, null).getContentAsString();
        templates.getBlobClient(template).delete();
        String copy = exported.replace(id, UUID.randomUUID().toString()).replaceFirst("\"name\" : \"[^\"]*\"", "\"name\" : \"" + UUID.randomUUID() + "\"");
        JsonNode imported = ok(post("/api/packages"), ADMIN, copy).get(0);
        assertThat(imported.get("action").asString()).isEqualTo("CREATE");
        assertThat(imported.get("problems").toString()).isEqualTo("[]");
        assertThat(templates.getBlobClient(template).exists()).isTrue();
    }

    @Test
    void contentAdminsWriteContentAndNothingElse() throws Exception {
        connect("SANDBOX");
        JsonNode me = ok(get("/api/me"), WRITER, null);
        assertThat(List.of(me.get("editsTools").asBoolean(), me.get("editsContent").asBoolean(), me.get("runs").asBoolean())).containsExactly(false, true, false);
        String title = "Written " + UUID.randomUUID();
        String page = ok(post("/api/content"), WRITER, "{\"kind\":\"ARTICLE\",\"title\":\"%s\"}".formatted(title)).get("id").asString();
        ok(put("/api/content/" + page + "/draft"), WRITER, "{\"version\":1,\"revision\":1,\"content\":{\"title\":\"%s\",\"body\":\"<p>Text</p>\"}}".formatted(title));
        assertThat(call(post("/api/content/" + page + "/publication"), WRITER, "{\"version\":1,\"revision\":2}").getStatus()).isEqualTo(204);
        assertThat(find(title, USER)).containsExactly("ARTICLE " + title);
        assertThat(find("cms", WRITER)).contains("PAGE Write content");
        assertThat(find("connections", WRITER)).doesNotContain("PAGE Data sources");

        String tool = createTool();
        promote(tool, 1, "SANDBOX");
        String run = run(tool, 1, ADMIN);
        String name = ok(get("/api/tools/" + tool), ADMIN, null).get("name").asString();
        assertThat(find(name, WRITER)).isEmpty();
        assertThat(call(get("/api/runs/" + run), WRITER, null).getStatus()).isEqualTo(403);
        for (MockHttpServletRequestBuilder request : List.of(get("/api/data-sources"), get("/api/tools/" + tool + "/versions"), get("/api/tools/" + tool + "/versions/1"),
                get("/api/runs/" + run + "/steps/a/query"), get("/api/packages").param("id", tool))) {
            assertThat(call(request, WRITER, null).getStatus()).isEqualTo(403);
        }
        assertThat(call(post("/api/tools"), WRITER, "{\"name\":\"x\",\"description\":\"\"}").getStatus()).isEqualTo(403);
        assertThat(call(post("/api/tools/" + tool + "/versions/1/promotion"), WRITER, "{\"target\":\"LIVE\"}").getStatus()).isEqualTo(403);
        assertThat(call(post("/api/runs"), WRITER, "{\"toolId\":\"%s\",\"version\":1,\"inputs\":{\"n\":\"1\"}}".formatted(tool)).getStatus()).isEqualTo(403);

        // A tool's id must not open it through the pages for content.
        assertThat(call(get("/api/content/" + tool + "/draft"), WRITER, null).getStatus()).isEqualTo(404);
        assertThat(call(put("/api/content/" + tool + "/draft"), WRITER, "{\"version\":1,\"revision\":2,\"content\":{\"title\":\"x\"}}").getStatus()).isEqualTo(404);
        assertThat(call(delete("/api/content/" + tool), WRITER, null).getStatus()).isEqualTo(404);
    }

    @Test
    void contentAdminsMoveOnlyContent() throws Exception {
        connect("SANDBOX");
        String title = "Moved " + UUID.randomUUID();
        String article = "{\"kind\":\"ARTICLE\",\"content\":{\"title\":\"%s\",\"body\":\"<p>Text</p>\"}}".formatted(title);
        String list = "{\"kind\":\"LIST\",\"name\":\"%s\",\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"list\":{\"items\":[{\"value\":\"A\"}]}}}".formatted(title);
        JsonNode checked = ok(post("/api/packages/check"), WRITER, file(article, list));
        assertThat(checked.at("/0/action").asString()).isEqualTo("CREATE");
        assertThat(checked.at("/1/errors/0").asString()).isEqualTo("Only a Tool Admin can move tools and shared lists");
        assertThat(call(post("/api/packages"), WRITER, file(article, list)).getStatus()).isEqualTo(400);
        assertThat(ok(get("/api/content"), WRITER, null).toString()).doesNotContain(title);
        String id = ok(post("/api/packages"), WRITER, file(article)).at("/0/id").asString();
        assertThat(ok(get("/api/packages").param("id", id), WRITER, null).at("/items/0/content/title").asString()).isEqualTo(title);
        assertThat(call(get("/api/packages/instructions"), WRITER, null).getContentAsString()).contains("but not tools or shared lists").doesNotContain("- `" + connection + "`", "{{LISTS}}");
    }

    @Test
    void toolAdminsBuildToolsAndWriteNothing() throws Exception {
        connect("SANDBOX");
        JsonNode me = ok(get("/api/me"), TOOL_ADMIN, null);
        assertThat(List.of(me.get("editsTools").asBoolean(), me.get("editsContent").asBoolean(), me.get("runs").asBoolean())).containsExactly(true, false, true);
        String title = "Built " + UUID.randomUUID();
        String page = ok(post("/api/content"), ADMIN, "{\"kind\":\"ARTICLE\",\"title\":\"%s\"}".formatted(title)).get("id").asString();
        for (MockHttpServletRequestBuilder request : List.of(get("/api/content"), get("/api/content/" + page + "/draft"), get("/api/packages").param("id", page))) {
            assertThat(call(request, TOOL_ADMIN, null).getStatus()).isEqualTo(403);
        }
        assertThat(call(post("/api/content"), TOOL_ADMIN, "{\"kind\":\"GUIDE\",\"title\":\"x\"}").getStatus()).isEqualTo(403);
        assertThat(call(delete("/api/content/" + page), TOOL_ADMIN, null).getStatus()).isEqualTo(403);
        assertThat(find("cms", TOOL_ADMIN)).doesNotContain("PAGE Write content");
        assertThat(find("connections", TOOL_ADMIN)).contains("PAGE Data sources");
        assertThat(find("copilot", TOOL_ADMIN)).contains("PAGE Import and export");

        String article = "{\"kind\":\"ARTICLE\",\"content\":{\"title\":\"%s two\",\"body\":\"<p>Text</p>\"}}".formatted(title);
        String list = "{\"kind\":\"LIST\",\"name\":\"%s\",\"definition\":{\"schemaVersion\":1,\"retention\":{\"days\":30},\"list\":{\"items\":[{\"value\":\"A\"}]}}}".formatted(title);
        assertThat(ok(post("/api/packages/check"), TOOL_ADMIN, file(article, list)).at("/0/errors/0").asString()).isEqualTo("Only a Content Admin can move content");
        assertThat(call(post("/api/packages"), TOOL_ADMIN, file(article, list)).getStatus()).isEqualTo(400);
        assertThat(ok(post("/api/packages"), TOOL_ADMIN, file(list)).at("/0/action").asString()).isEqualTo("CREATE");
        assertThat(call(get("/api/packages/instructions"), TOOL_ADMIN, null).getContentAsString()).contains("- `" + connection + "`", "but not guides").doesNotContain("{{LIMITS}}");
    }

    @Test
    void readersSeeResultsButStartNothing() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        promote(id, 1, "SANDBOX");
        succeed(run(id, 1, ADMIN));
        promote(id, 1, "LIVE");
        String run = run(id, null, USER);
        succeed(run);
        String start = "{\"toolId\":\"%s\",\"inputs\":{\"n\":\"1\"}}".formatted(id);
        assertThat(call(get("/api/runs/" + run), null, null).getStatus()).isIn(401, 403);
        for (String role : List.of(READER, READER + "," + WRITER)) {
            assertThat(ok(get("/api/runs/" + run), role, null).get("canCancel").asBoolean()).isFalse();
            assertThat(ok(get("/api/runs/" + run + "/steps/a/rows"), role, null).get("total").asInt()).isEqualTo(35);
            assertThat(ok(get("/api/runs?toolId=" + id), role, null).size()).isEqualTo(1);
            assertThat(call(post("/api/runs"), role, start).getStatus()).isEqualTo(403);
            assertThat(call(post("/api/runs/" + run + "/cancellation"), role, null).getStatus()).isEqualTo(403);
        }
        assertThat(call(post("/api/tools"), READER, "{\"name\":\"x\",\"description\":\"\"}").getStatus()).isEqualTo(403);
        assertThat(call(post("/api/content"), READER, "{\"kind\":\"GUIDE\",\"title\":\"x\"}").getStatus()).isEqualTo(403);
        assertThat(call(get("/api/packages/schema"), READER, null).getStatus()).isEqualTo(403);

        // Help and content have nothing to do with tools.
        for (String role : List.of(HELP_READER, WRITER)) {
            assertThat(ok(get("/api/me"), role, null).get("seesResults").asBoolean()).isFalse();
            for (String path : List.of("/api/tools", "/api/tools/" + id + "/form", "/api/runs", "/api/runs/waiting", "/api/runs/latest?toolId=" + id,
                    "/api/runs/" + run, "/api/runs/" + run + "/form", "/api/runs/" + run + "/notes", "/api/runs/" + run + "/steps/a/rows", "/api/runs/" + run + "/steps/a/summary",
                    "/api/runs/" + run + "/steps/a/export?format=CSV", "/api/runs/" + run + "/steps/a/document", "/api/runs/" + run + "/steps/a/changes?since=" + run, "/api/lists/choices?name=x")) {
                assertThat(call(get(path), role, null).getStatus()).as(role + " " + path).isEqualTo(403);
            }
            assertThat(call(get("/api/content/library"), role, null).getStatus()).isEqualTo(200);
            assertThat(find("history results status jobs", role)).doesNotContain("PAGE Runs");
        }

        // Roles add up, and one that does not exist gives nothing.
        assertThat(call(post("/api/runs"), WRITER + "," + USER, start).getStatus()).isEqualTo(202);
        JsonNode both = ok(get("/api/me"), TOOL_ADMIN + "," + WRITER, null);
        assertThat(both.get("editsTools").asBoolean() && both.get("editsContent").asBoolean()).isTrue();
        assertThat(call(get("/api/me"), "Owner", null).getStatus()).isIn(401, 403);
    }

    /** A tool in production that nobody has run there yet. */
    private String liveTool() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        promote(id, 1, "SANDBOX");
        succeed(run(id, 1, ADMIN));
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);
        return id;
    }

    private MockHttpServletResponse hide(String run, String role, boolean wanted) throws Exception {
        return call(put("/api/runs/" + run + "/visibility"), role, "{\"privateRun\":" + wanted + "}");
    }

    private List<String> found(String tool, boolean mine, String role) throws Exception {
        return ok(get("/api/runs?toolId=" + tool + "&mine=" + mine), role, null).valueStream().filter(r -> "LIVE".equals(r.get("environment").asString())).map(r -> r.get("id").asString()).toList();
    }

    @Test
    void privateRunsAreForTheirOwner() throws Exception {
        String id = liveTool();
        String other = USER + "," + WRITER;
        String run = run(id, null, USER);
        succeed(run);
        String theirs = run(id, null, other);
        assertThat(found(id, true, USER)).containsExactly(run);
        assertThat(found(id, false, USER)).containsExactlyInAnyOrder(run, theirs);
        JsonNode shared = ok(get("/api/runs/" + run), other, null);
        assertThat(shared.get("mine").asBoolean() || shared.get("canBePrivate").asBoolean() || shared.get("run").has("ownerId")).isFalse();
        assertThat(ok(get("/api/runs/" + run), USER, null).get("canBePrivate").asBoolean()).isTrue();

        assertThat(hide(run, other, true).getStatus()).isEqualTo(403);
        assertThat(hide(run, READER, true).getStatus()).isEqualTo(403);
        assertThat(hide(run, USER, true).getStatus()).isEqualTo(204);
        for (String role : List.of(other, READER, TOOL_ADMIN)) {
            assertThat(found(id, false, role)).doesNotContain(run);
            for (String part : List.of("", "/form", "/notes", "/steps/a/rows", "/steps/a/summary", "/steps/a/export?format=CSV", "/steps/a/changes?since=" + run)) {
                assertThat(call(get("/api/runs/" + run + part), role, null).getStatus()).as(role + part).isEqualTo(404);
            }
            assertThat(call(get("/api/runs/" + theirs + "/steps/a/changes?since=" + run), role, null).getStatus()).isEqualTo(404);
        }
        assertThat(hide(run, other, false).getContentAsString()).contains("does not exist, or it is private");
        assertThat(call(post("/api/runs/" + run + "/cancellation"), TOOL_ADMIN, null).getStatus()).isEqualTo(404);
        assertThat(call(get("/api/runs/" + run + "/steps/a/query"), TOOL_ADMIN, null).getStatus()).isEqualTo(404);
        for (String path : List.of("/api/templates/starter?format=EXCEL", "/api/templates/" + "f".repeat(64) + "/fields")) {
            assertThat(call(post(path), TOOL_ADMIN, LINKED.formatted(run)).getContentAsString()).as(path).contains("does not exist, or it is private");
        }
        for (String path : List.of("/api/runs/review", "/api/runs/query-preview")) {
            assertThat(call(post(path), TOOL_ADMIN, "{\"definition\":{\"schemaVersion\":1},\"cases\":[],\"stepId\":\"a\",\"inputs\":{},\"runId\":\"%s\"}".formatted(run)).getStatus()).isIn(400, 404);
        }

        // Its owner still has it, and an admin can open it, which is recorded once for a visit.
        assertThat(found(id, false, USER)).contains(run);
        assertThat(ok(get("/api/runs/" + run + "/steps/a/rows"), USER, null).get("total").asInt()).isEqualTo(35);
        assertThat(found(id, false, ADMIN)).doesNotContain(run);
        assertThat(ok(get("/api/runs/" + run), ADMIN, null).at("/run/privateRun").asBoolean()).isTrue();
        ok(get("/api/runs/" + run + "/steps/a/rows"), ADMIN, null);
        assertThat(db.sql("SELECT CONCAT(actor, ': ', detail) FROM audit_event WHERE action = 'RUN_OPENED_WHILE_PRIVATE' AND subject = ?").param(run).query(String.class).list())
                .containsExactly("local-Admin: Run of local-ToolUser");

        assertThat(note(run, ADMIN, "SIGNED_OFF", "").getContentAsString()).contains("private run cannot be signed off");
        assertThat(hide(run, USER, false).getStatus()).isEqualTo(204);
        assertThat(note(run, ADMIN, "SIGNED_OFF", "").getStatus()).isBetween(200, 204);
        assertThat(hide(run, USER, true).getContentAsString()).contains("has been signed off");
        assertThat(ok(get("/api/runs/" + run), USER, null).get("canBePrivate").asBoolean()).isFalse();
    }

    @Test
    void aToolCanKeepEveryRunVisible() throws Exception {
        String start = "{\"toolId\":\"%s\",\"inputs\":{\"n\":\"1\"},\"privateRun\":true}";
        String id = liveTool();
        assertThat(ok(get("/api/tools/" + id + "/form"), USER, null).get("privateRuns").asBoolean()).isTrue();
        String hidden = ok(post("/api/runs"), USER, start.formatted(id)).get("id").asString();
        assertThat(call(get("/api/runs/" + hidden), TOOL_ADMIN, null).getStatus()).isEqualTo(404);

        db.sql("UPDATE item_version SET definition = JSON_MODIFY(definition, '$.privateRuns', CAST(0 AS BIT)) WHERE item_id = ?").param(id).update();
        assertThat(ok(get("/api/tools/" + id + "/form"), USER, null).get("privateRuns").asBoolean()).isFalse();
        assertThat(call(post("/api/runs"), USER, start.formatted(id)).getContentAsString()).contains("cannot be private");
        String run = run(id, null, USER);
        assertThat(hide(run, USER, true).getStatus()).isEqualTo(409);
        assertThat(ok(get("/api/runs/" + run), USER, null).get("canBePrivate").asBoolean()).isFalse();
    }

    private MockHttpServletResponse note(String run, String role, String kind, String body) throws Exception {
        return call(post("/api/runs/" + run + "/notes"), role, "{\"kind\":\"%s\",\"body\":\"%s\"}".formatted(kind, body));
    }

    @Test
    void whoeverChangedAToolCannotPutItInProduction() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String id = createTool();
        promote(id, 1, "SANDBOX");
        succeed(run(id, 1, ADMIN));
        MockHttpServletResponse own = call(post("/api/tools/" + id + "/versions/1/promotion"), ADMIN, "{\"target\":\"LIVE\"}");
        assertThat(own.getStatus()).isEqualTo(409);
        assertThat(own.getContentAsString()).contains("someone else must put it in production");
        assertThat(promote(id, 1, "LIVE").getStatus()).isEqualTo(204);
    }

    @Test
    void someoneElseSignsOffResults() throws Exception {
        String id = liveTool();
        String run = run(id, null, USER);
        assertThat(note(run, ADMIN, "SIGNED_OFF", "").getStatus()).isEqualTo(409);
        succeed(run);
        assertThat(ok(get("/api/runs/" + run), USER, null).get("canDecide").asBoolean()).isFalse();
        assertThat(note(run, USER, "SIGNED_OFF", "").getStatus()).isEqualTo(403);
        assertThat(note(run, READER, "NOTE", "x").getStatus()).isEqualTo(403);
        assertThat(note(run, USER, "NOTE", " ").getStatus()).isEqualTo(400);
        assertThat(note(run, USER, "NOTE", "Two downgrades in Spain").getStatus()).isBetween(200, 204);

        db.sql("UPDATE run SET outcome = 'BREACHED', limit_results = '[{\"name\":\"Cap\",\"step\":\"a\",\"outcome\":\"BREACHED\",\"limit\":5,\"rule\":\"AT_MOST\",\"breaches\":1,\"warnings\":0,\"worst\":[{\"group\":\"IT\",\"value\":\"7\"}],\"problem\":null}]' WHERE id = ?")
                .param(run).update();
        JsonNode seen = ok(get("/api/runs/" + run), ADMIN, null);
        assertThat(seen.get("canDecide").asBoolean()).isTrue();
        assertThat(seen.at("/run/outcome").asString()).isEqualTo("BREACHED");
        assertThat(seen.at("/limits/0/worst/0/group").asString()).isEqualTo("IT");
        assertThat(note(run, ADMIN, "SIGNED_OFF", "").getContentAsString()).contains("Say why");
        assertThat(note(run, ADMIN, "SENT_BACK", "Please check Italy").getStatus()).isBetween(200, 204);
        assertThat(ok(get("/api/runs?toolId=" + id), READER, null).get(0).get("decision").asString()).isEqualTo("SENT_BACK");
        assertThat(note(run, ADMIN, "SIGNED_OFF", "Agreed with underwriting").getStatus()).isBetween(200, 204);
        assertThat(ok(get("/api/runs/" + run), USER, null).at("/run/decision").asString()).isEqualTo("SIGNED_OFF");
        JsonNode notes = ok(get("/api/runs/" + run + "/notes"), READER, null);
        assertThat(notes.valueStream().map(n -> n.get("kind").asString())).containsExactly("NOTE", "SENT_BACK", "SIGNED_OFF");
    }

    @Test
    void scenariosBelongToTheirOwnerUnlessShared() throws Exception {
        String id = liveTool();
        String path = "/api/tools/" + id + "/scenarios";
        String mine = ok(post(path), USER, "{\"name\":\"Severe\",\"inputs\":{\"n\":\"1\"},\"shared\":false}").get("id").asString();
        assertThat(call(post(path), USER, "{\"name\":\"Severe\",\"inputs\":{},\"shared\":false}").getStatus()).isEqualTo(409);
        assertThat(call(post(path), USER, "{\"name\":\" \",\"inputs\":{},\"shared\":false}").getStatus()).isEqualTo(400);
        assertThat(call(get(path), READER, null).getStatus()).isEqualTo(403);
        String other = USER + "," + WRITER;
        assertThat(ok(get(path), other, null)).isEmpty();
        assertThat(call(delete("/api/scenarios/" + mine), other, null).getStatus()).isEqualTo(404);
        assertThat(call(put("/api/scenarios/" + mine), USER, "{\"name\":\"Very severe\",\"inputs\":{\"n\":\"1\"},\"shared\":true}").getStatus()).isEqualTo(204);
        JsonNode shared = ok(get(path), other, null).get(0);
        assertThat(shared.get("name").asString()).isEqualTo("Very severe");
        assertThat(shared.get("canChange").asBoolean()).isFalse();
        assertThat(call(delete("/api/scenarios/" + mine), other, null).getStatus()).isEqualTo(403);

        String run = ok(post("/api/runs"), USER, "{\"toolId\":\"%s\",\"inputs\":{\"n\":\"1\"},\"scenario\":\"Very severe\"}".formatted(id)).get("id").asString();
        assertThat(ok(get("/api/runs/" + run), USER, null).at("/run/scenario").asString()).isEqualTo("Very severe");
        assertThat(call(delete("/api/scenarios/" + mine), USER, null).getStatus()).isEqualTo(204);
        assertThat(ok(get(path), USER, null)).isEmpty();
    }

    @Test
    void scenariosRunByThemselvesOnceWhenTheyAreDue() throws Exception {
        String id = liveTool();
        String path = "/api/tools/" + id + "/scenarios";
        String body = "{\"name\":\"%s\",\"inputs\":{%s},\"shared\":false,\"schedule\":{\"days\":[\"MONDAY\",\"THURSDAY\"],\"time\":\"06:00\",\"zone\":\"Europe/London\",\"until\":\"%s\",\"privateRuns\":true}}";
        String until = LocalDate.now().plusMonths(2).toString();
        assertThat(call(post(path), USER, body.formatted("Endless", "", LocalDate.now().plusYears(3))).getStatus()).isEqualTo(400);
        String good = ok(post(path), USER, body.formatted("Weekly", "\"n\":\"1\"", until)).get("id").asString();
        String bad = ok(post(path), USER, body.formatted("Incomplete", "", until)).get("id").asString();
        assertThat(ok(get(path), ADMIN, null).size()).isEqualTo(2);
        db.sql("UPDATE scenario SET next_run_at = '2026-01-01' WHERE id IN (?, ?)").params(good, bad).update();
        runner.startDue();
        runner.startDue();
        JsonNode runs = ok(get("/api/runs?toolId=" + id), USER, null);
        assertThat(runs.valueStream().filter(r -> r.hasNonNull("scenario")).map(r -> r.get("scenario").asString() + r.get("requestedBy").asString())).containsExactly("Weeklylocal-ToolUser");
        assertThat(ok(get("/api/runs?toolId=" + id), ADMIN, null).toString()).doesNotContain("Weekly");
        for (JsonNode scenario : ok(get(path), USER, null)) {
            assertThat(scenario.get("nextRunAt").asString()).isGreaterThan(LocalDate.now().toString());
            assertThat(scenario.get("lastProblem").asString("")).startsWith("Weekly".equals(scenario.get("name").asString()) ? "" : "It could not be started: ");
        }
    }

    private JsonNode scenario(String tool) throws Exception {
        return ok(get("/api/tools/" + tool + "/scenarios"), USER, null).get(0);
    }

    private long scenarioRuns(String tool) throws Exception {
        return ok(get("/api/runs?toolId=" + tool), USER, null).valueStream().filter(r -> r.hasNonNull("scenario") && !"FAILED".equals(r.get("status").asString())).count();
    }

    private void startDue(String scenario) {
        db.sql("UPDATE scenario SET next_run_at = '2026-01-01' WHERE id = ?").param(scenario).update();
        runner.startDue();
    }

    private static final String SCHEDULED = "{\"name\":\"Daily\",\"inputs\":{%s},\"shared\":false,\"schedule\":{\"days\":[\"MONDAY\"],\"time\":\"06:00\",\"zone\":\"Europe/London\",\"until\":\"%s\"}}";

    @Test
    void scheduledRunsSurviveAShortFault() throws Exception {
        String id = liveTool();
        String scenario = ok(post("/api/tools/" + id + "/scenarios"), USER, SCHEDULED.formatted("\"n\":\"1\"", LocalDate.now().plusMonths(2))).get("id").asString();
        doThrow(new IllegalStateException("storage is away")).when(queue).send(any());
        startDue(scenario);
        assertThat(scenarioRuns(id)).isZero();
        assertThat(scenario(id).get("nextRunAt").asString()).isLessThan(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(5).toString());
        assertThat(scenario(id).get("lastProblem").isNull()).isTrue();

        doNothing().when(queue).send(any());
        startDue(scenario);
        assertThat(scenarioRuns(id)).isEqualTo(1);
        assertThat(db.sql("SELECT COUNT(*) FROM scenario WHERE id = ? AND waiting_since IS NULL AND next_run_at > SYSUTCDATETIME()").param(scenario).query(Integer.class).single()).isEqualTo(1);
        runner.startDue();
        assertThat(scenarioRuns(id)).isEqualTo(1);
    }

    @Test
    void scheduledRunsWaitForTheNewestValuesOfAList() throws Exception {
        connect("SANDBOX");
        connect("LIVE");
        String dates = "dates " + UUID.randomUUID();
        String step = "[{\"id\":\"a\",\"type\":\"SQL\",\"connection\":\"" + connection + "\",\"code\":\"SELECT 1 x\"}]";
        String list = create("LIST", dates, "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"steps\":" + step + ",\"list\":{\"valueColumn\":\"x\",\"refreshHours\":24}}");
        promote(list, 1, "SANDBOX");
        load(list, 1);
        promote(list, 1, "LIVE");
        load(list, 1, 2);
        String tool = create("TOOL", "latest " + UUID.randomUUID(),
                "{\"schemaVersion\":1,\"retention\":{\"days\":30},\"inputs\":[{\"name\":\"n\",\"type\":\"INTEGER\",\"required\":true,\"list\":\"%s\",\"initial\":\"LATEST\"}],\"steps\":%s}".formatted(dates, step));
        promote(tool, 1, "SANDBOX");
        ok(post("/api/runs"), ADMIN, "{\"toolId\":\"" + tool + "\",\"version\":1,\"inputs\":{\"n\":\"1\"}}");
        load(tool, 1);
        assertThat(promote(tool, 1, "LIVE").getStatus()).isEqualTo(204);
        String scenario = ok(post("/api/tools/" + tool + "/scenarios"), USER, SCHEDULED.formatted("", LocalDate.now().plusMonths(2))).get("id").asString();
        db.sql("UPDATE run SET requested_at = DATEADD(DAY, -2, requested_at), finished_at = DATEADD(DAY, -2, finished_at) WHERE item_id = ?").param(list).update();

        startDue(scenario);
        assertThat(scenarioRuns(tool)).isZero();
        db.sql("UPDATE run SET status = 'FAILED', finished_at = SYSUTCDATETIME() WHERE item_id = ? AND status = 'QUEUED'").param(list).update();
        startDue(scenario);
        assertThat(scenarioRuns(tool)).isZero();
        db.sql("UPDATE scenario SET waiting_since = DATEADD(HOUR, -7, SYSUTCDATETIME()) WHERE id = ?").param(scenario).update();
        startDue(scenario);
        assertThat(scenarioRuns(tool)).isZero();
        assertThat(scenario(tool).get("lastProblem").asString()).contains("could not be loaded", dates);
        assertThat(scenario(tool).get("nextRunAt").asString()).isGreaterThan(LocalDateTime.now(ZoneOffset.UTC).plusMinutes(31).toString());

        db.sql("UPDATE run SET finished_at = DATEADD(HOUR, -1, finished_at) WHERE item_id = ? AND status = 'FAILED'").param(list).update();
        startDue(scenario);
        load(list, 1, 2, 3);
        startDue(scenario);
        assertThat(scenarioRuns(tool)).isEqualTo(1);
        assertThat(db.sql("SELECT inputs FROM run WHERE item_id = ? AND scenario = 'Daily'").param(tool).query(String.class).single()).contains("3");
        assertThat(scenario(tool).get("lastProblem").isNull()).isTrue();
    }

    @Test
    void adminsSeeWhatPeopleDidAndToolAdminsHowToolsAreUsed() throws Exception {
        String id = liveTool();
        String name = ok(get("/api/tools/" + id), ADMIN, null).get("name").asString();
        String run = run(id, null, USER);
        String period = "/api/activity?from=%s&to=%s&find=".formatted(LocalDate.now().minusDays(1), LocalDate.now().plusDays(1));
        JsonNode events = ok(get(period + name), ADMIN, null);
        assertThat(events.valueStream().map(e -> e.get("action").asString())).contains("PROMOTED_LIVE", "RUN_STARTED");
        assertThat(events.valueStream().filter(e -> run.equalsIgnoreCase(e.path("runId").asString("")))).isNotEmpty();
        assertThat(ok(get(period + "no such words"), ADMIN, null)).isEmpty();
        assertThat(call(get(period), TOOL_ADMIN, null).getStatus()).isEqualTo(403);
        JsonNode usage = ok(get("/api/activity/tools?days=7"), TOOL_ADMIN, null).valueStream().filter(u -> id.equalsIgnoreCase(u.get("id").asString())).findFirst().orElseThrow();
        assertThat(usage.get("runs").asInt()).isEqualTo(1);
        assertThat(usage.get("people").asInt()).isEqualTo(1);
        assertThat(call(get("/api/activity/tools"), USER, null).getStatus()).isEqualTo(403);
        assertThat(ok(get("/api/me"), ADMIN, null).get("admin").asBoolean()).isTrue();
        assertThat(ok(get("/api/me"), TOOL_ADMIN, null).get("admin").asBoolean()).isFalse();
    }
}
