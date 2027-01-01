// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.azure.core.credential.TokenCredential;
import com.azure.core.credential.TokenRequestContext;
import com.explorerdesktop.dataset.Column;
import com.explorerdesktop.dataset.DatasetException;
import com.explorerdesktop.dataset.DatasetReader;
import com.explorerdesktop.dataset.Manifest;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends a Groovy script and its data to the isolated script service, then collects the result. The
 * service is polled, so no request stays open while a script runs.
 */
public final class ScriptStepExecutor implements StepExecutor {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern PART_NAME = Pattern.compile("part-\\d{5}\\.parquet");
    private static final TokenRequestContext SESSION_SCOPE =
            new TokenRequestContext().addScopes("https://dynamicsessions.io/.default");
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(20)).build();
    private final URI service;
    private final TokenCredential credential;
    private final Duration timeout;

    /** @param credential signs requests to an Azure session pool; null for a plain local container */
    public ScriptStepExecutor(URI service, TokenCredential credential, Duration timeout) {
        this.service = service;
        this.credential = credential;
        this.timeout = timeout;
    }

    @Override
    public Manifest execute(StepContext context) {
        String job = UUID.randomUUID().toString();
        try {
            Path request = context.workDirectory().resolve("script-request.zip");
            pack(request, context);
            HttpResponse<InputStream> started = send(request(job).POST(HttpRequest.BodyPublishers.ofFile(request)));
            try (InputStream body = started.body()) {
                if (started.statusCode() != 202) {
                    throw new IllegalStateException("Script service refused the job: " + text(body));
                }
            }
            Files.delete(request);
            return await(job, context);
        } catch (IOException e) {
            throw new IllegalStateException("Script service problem: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for a script", e);
        }
    }

    private Manifest await(String job, StepContext context) throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            HttpResponse<InputStream> response = send(request(job).GET());
            try (InputStream body = response.body()) {
                switch (response.statusCode()) {
                    case 200 -> {
                        return unpack(body, context);
                    }
                    case 202 -> Thread.sleep(Duration.ofSeconds(1));
                    case 422 -> throw new StepException("The script failed", text(body), null);
                    default -> throw new IllegalStateException("Script service returned " + response.statusCode());
                }
            }
        }
        throw new StepException("The script took longer than " + timeout.toMinutes() + " minutes");
    }

    private HttpRequest.Builder request(String job) {
        URI uri = URI.create(service + "/jobs/" + job + "?api-version=2025-07-01&identifier=" + job);
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(5));
        if (credential != null) {
            builder.header("Authorization", "Bearer " + credential.getTokenSync(SESSION_SCOPE).getToken());
        }
        return builder;
    }

    private HttpResponse<InputStream> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    private static void pack(Path target, StepContext context) throws IOException {
        try (OutputStream file = Files.newOutputStream(target); ZipOutputStream zip = new ZipOutputStream(file)) {
            zip.setLevel(Deflater.BEST_SPEED);
            entry(zip, "script.groovy", context.step().code());
            entry(zip, "inputs.json", JSON.writeValueAsString(ScriptInputs.of(context.inputs())));
            for (Map.Entry<String, List<Path>> dataset : context.datasets().entrySet()) {
                for (Path part : dataset.getValue()) {
                    zip.putNextEntry(new ZipEntry("data/" + dataset.getKey() + "/" + part.getFileName()));
                    Files.copy(part, zip);
                    zip.closeEntry();
                }
            }
        }
    }

    private static void entry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** Describes the result from the files that arrived. What the script's own process says about them could be wrong. */
    private static Manifest unpack(InputStream body, StepContext context) throws IOException {
        boolean complete = false;
        Map<String, Manifest> parts = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(body)) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName();
                if (Manifest.FILE_NAME.equals(name)) {
                    complete = true;
                } else if (PART_NAME.matcher(name).matches() && !parts.containsKey(name)) {
                    parts.put(name, receive(zip, name, context));
                } else {
                    throw new StepException("The script service returned an unexpected file");
                }
            }
        }
        if (!complete) {
            throw new IllegalStateException("The script service returned an incomplete result");
        }
        if (parts.isEmpty()) {
            throw new StepException("The script ended without a result");
        }
        List<List<Column>> columns = parts.values().stream().map(Manifest::columns).distinct().toList();
        if (columns.size() > 1) {
            throw new StepException("The parts of the script's result have different columns");
        }
        return new Manifest(columns.getFirst(), parts.values().stream().flatMap(part -> part.parts().stream()).toList());
    }

    private static Manifest receive(InputStream zip, String name, StepContext context) throws IOException {
        Path folder = Files.createDirectories(context.workDirectory().resolve("result"));
        Path file = folder.resolve(name);
        Files.copy(zip, file);
        try {
            Manifest part = new DatasetReader(context.workDirectory()).describe(file);
            context.sink().accept(name, file);
            return part;
        } catch (DatasetException e) {
            throw new StepException("The script gave a result that cannot be read", e.getMessage(), e);
        } finally {
            Files.delete(file);
        }
    }

    private static String text(InputStream stream) throws IOException {
        return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
}
