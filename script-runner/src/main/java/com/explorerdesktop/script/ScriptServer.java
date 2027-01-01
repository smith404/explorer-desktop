// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.script;

import com.explorerdesktop.dataset.WorkDirectories;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Accepts a job at {@code POST /jobs/id} and returns its outcome at {@code GET /jobs/id}: 202 while running, 200
 * with a zip of the result, or 422 with the error. Each script gets a new process with a memory and time limit.
 */
public final class ScriptServer implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(ScriptServer.class.getName());
    private static final Pattern JOB = Pattern.compile("/jobs/([0-9a-f-]{36})");
    private static final Pattern ENTRY =
            Pattern.compile("script\\.groovy|inputs\\.json|data/[A-Za-z]\\w{0,39}/part-\\d{5}\\.parquet");
    private static final int MAX_ERROR = 4_000;

    private enum State { RUNNING, SUCCEEDED, FAILED }

    private record Job(Path directory, State state, String error) {
    }

    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final Semaphore slots;
    private final Duration timeout;
    private final String maxHeap;
    private final Path root;
    private final HttpServer server;

    public ScriptServer(int port, Path root, int concurrency, Duration timeout, String maxHeap) throws IOException {
        this.root = root;
        this.slots = new Semaphore(concurrency);
        this.timeout = timeout;
        this.maxHeap = maxHeap;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/jobs/", this::handle);
        server.createContext("/health", exchange -> reply(exchange, 200, "ok"));
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> env = System.getenv();
        ScriptServer server = new ScriptServer(8080, WorkDirectories.create("scripts"),
                Integer.parseInt(env.getOrDefault("SCRIPT_CONCURRENCY", "2")),
                Duration.ofMinutes(Long.parseLong(env.getOrDefault("SCRIPT_TIMEOUT_MINUTES", "20"))),
                env.getOrDefault("SCRIPT_MAX_HEAP", "768m"));
        server.start();
    }

    public void start() {
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            Matcher path = JOB.matcher(exchange.getRequestURI().getPath());
            if (!path.matches()) {
                reply(exchange, 404, "Unknown path");
            } else if ("POST".equals(exchange.getRequestMethod())) {
                submit(exchange, path.group(1));
            } else {
                outcome(exchange, path.group(1));
            }
        }
    }

    private void submit(HttpExchange exchange, String id) throws IOException {
        Path directory = root.resolve(id);
        if (jobs.putIfAbsent(id, new Job(directory, State.RUNNING, null)) != null) {
            reply(exchange, 409, "This job already exists");
            return;
        }
        try {
            unpack(exchange.getRequestBody(), directory);
        } catch (IOException | IllegalArgumentException e) {
            jobs.remove(id);
            WorkDirectories.delete(directory);
            reply(exchange, 400, "The job could not be read");
            return;
        }
        Thread.ofVirtual().start(() -> run(id, directory));
        reply(exchange, 202, "accepted");
    }

    private static void unpack(InputStream body, Path directory) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(body)) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (!ENTRY.matcher(entry.getName()).matches()) {
                    throw new IllegalArgumentException("Unexpected entry");
                }
                Path file = directory.resolve(entry.getName());
                Files.createDirectories(file.getParent());
                Files.copy(zip, file);
            }
        }
        Files.createDirectories(directory.resolve("out"));
    }

    private void run(String id, Path directory) {
        Job result;
        try {
            slots.acquire();
            try {
                result = execute(directory);
            } finally {
                slots.release();
            }
        } catch (IOException e) {
            LOG.log(Level.SEVERE, "Could not run a script", e);
            result = new Job(directory, State.FAILED, "The script process could not be started");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result = new Job(directory, State.FAILED, "Interrupted");
        }
        jobs.put(id, result);
    }

    private Job execute(Path directory) throws IOException, InterruptedException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        ProcessBuilder builder = new ProcessBuilder(List.of(java.toString(), "-Xmx" + maxHeap, "-XX:+ExitOnOutOfMemoryError",
                "--enable-native-access=ALL-UNNAMED", "-cp", System.getProperty("java.class.path"),
                ScriptMain.class.getName(), directory.toString(), directory.resolve("out").toString()))
                .directory(directory.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        Process process = builder.start();
        if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly().waitFor();
            return new Job(directory, State.FAILED, "Stopped after the time limit of " + timeout.toSeconds() + " seconds");
        }
        if (process.exitValue() == 0 && Files.exists(directory.resolve("out/manifest.json"))) {
            return new Job(directory, State.SUCCEEDED, null);
        }
        Path error = directory.resolve(ScriptMain.ERROR_FILE);
        String message = Files.exists(error) ? Files.readString(error) : "The script ended early; it may have run out of memory";
        return new Job(directory, State.FAILED, message.substring(0, Math.min(message.length(), MAX_ERROR)));
    }

    private void outcome(HttpExchange exchange, String id) throws IOException {
        Job job = jobs.get(id);
        if (job == null) {
            reply(exchange, 404, "Unknown job");
            return;
        }
        switch (job.state()) {
            case RUNNING -> reply(exchange, 202, "running");
            case FAILED -> {
                reply(exchange, 422, job.error());
                forget(id, job);
            }
            case SUCCEEDED -> {
                sendResult(exchange, job.directory().resolve("out"));
                forget(id, job);
            }
        }
    }

    private static void sendResult(HttpExchange exchange, Path output) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/zip");
        exchange.sendResponseHeaders(200, 0);
        try (ZipOutputStream zip = new ZipOutputStream(exchange.getResponseBody()); Stream<Path> files = Files.list(output)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                zip.putNextEntry(new ZipEntry(file.getFileName().toString()));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        }
    }

    private void forget(String id, Job job) {
        jobs.remove(id);
        WorkDirectories.delete(job.directory());
    }

    private static void reply(HttpExchange exchange, int status, String text) throws IOException {
        byte[] body = String.valueOf(text).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
