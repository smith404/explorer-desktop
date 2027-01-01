// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import com.explorerdesktop.engine.step.SourceConnection.Type;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The data sources that tools can read, from the {@code DATA_SOURCES} setting of the function app. */
public final class DataSources {

    private static final String INVALID = "The data sources are not set up correctly";
    private static final int USUAL_QUERIES = 4;
    private static final int MOST_QUERIES = 100;
    private static final Set<String> ENVIRONMENTS = Set.of("SANDBOX", "LIVE");
    private static final Pattern NAME = Pattern.compile("[A-Za-z]\\w{0,39}");
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private final Supplier<String> setting;

    /**
     * One data source.
     *
     * @param environments SANDBOX, LIVE or both, for the runs that may use this entry
     * @param description helps admins choose; shown in the application
     * @param server server name, or the account address for storage
     * @param database database, model or storage container
     * @param username login name; left out to use the managed identity
     * @param secret name of the application setting that holds the password
     * @param maxQueries how many steps may read from it at the same time; left out for 4
     */
    public record Entry(String name, List<String> environments, Type type, String description, String server, String database,
            String username, String secret, Integer maxQueries) {

        private SourceConnection connection() {
            return new SourceConnection(name, type, server, database, username, secret, name + " " + String.join(" ", new TreeSet<>(environments)),
                    maxQueries == null ? USUAL_QUERIES : maxQueries);
        }
    }

    public DataSources(Supplier<String> setting) {
        this.setting = setting;
    }

    /**
     * Every configured data source.
     *
     * @throws StepException if the setting is not valid
     */
    public List<Entry> all() {
        String text = setting.get();
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<Entry> entries;
        try {
            entries = JSON.readValue(text, new TypeReference<List<Entry>>() { });
        } catch (JacksonException e) {
            throw new StepException(INVALID, "The DATA_SOURCES setting could not be read: " + e.getOriginalMessage(), e);
        }
        Set<String> seen = new HashSet<>();
        Map<String, Type> types = new HashMap<>();
        for (Entry entry : entries) {
            check(entry);
            for (String environment : entry.environments()) {
                require(seen.add(entry.name() + "/" + environment), entry, "is listed twice for " + environment);
            }
            require(types.computeIfAbsent(entry.name(), n -> entry.type()) == entry.type(), entry, "has a different type for sandbox and live");
        }
        return entries;
    }

    private static void check(Entry entry) {
        require(entry.name() != null && NAME.matcher(entry.name()).matches(), entry,
                "needs a name of letters, numbers and underscores, starting with a letter");
        require(entry.type() != null, entry, "needs a type");
        require(entry.environments() != null && !entry.environments().isEmpty() && ENVIRONMENTS.containsAll(entry.environments()), entry,
                "needs environments of SANDBOX, LIVE or both");
        require(entry.server() != null && !entry.server().isBlank(), entry, "needs a server");
        require(entry.database() != null && !entry.database().isBlank(), entry, "needs a database, model or container");
        require(entry.maxQueries() == null || (entry.maxQueries() >= 1 && entry.maxQueries() <= MOST_QUERIES), entry,
                "needs maxQueries from 1 to " + MOST_QUERIES);
    }

    private static void require(boolean valid, Entry entry, String problem) {
        if (!valid) {
            throw new StepException(INVALID, "DATA_SOURCES: '%s' %s".formatted(entry.name(), problem), null);
        }
    }

    /** Finds a data source for a run's environment. Never falls back to another environment. */
    public SourceConnection find(String name, String environment) {
        return all().stream().filter(e -> e.name().equals(name) && e.environments().contains(environment)).findFirst()
                .map(Entry::connection)
                .orElseThrow(() -> new StepException("The data source is not set up for " + ("LIVE".equals(environment) ? "production" : "test"), "Data source '" + name + "' is missing", null));
    }
}
