// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Stops a query at its data source soon after its run is cancelled, also while the query has not returned anything yet. */
final class QueryStopper implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(QueryStopper.class);
    private static final Duration PAUSE = Duration.ofSeconds(3);
    private final Thread watcher;
    private volatile boolean stopped;

    QueryStopper(Statement statement, BooleanSupplier cancelled) {
        this.watcher = Thread.ofVirtual().start(() -> watch(statement, cancelled));
    }

    /** True if the query ended because nobody wants its result any more. */
    boolean stopped() {
        return stopped;
    }

    private void watch(Statement statement, BooleanSupplier cancelled) {
        try {
            while (!isCancelled(cancelled)) {
                Thread.sleep(PAUSE);
            }
            stopped = true;
            statement.cancel();
        } catch (InterruptedException e) {
            // The query has ended by itself.
            Thread.currentThread().interrupt();
        } catch (SQLException e) {
            LOG.warn("A cancelled query could not be stopped", e);
        }
    }

    /** A short fault of the application database must not stop a query that someone is waiting for. */
    private static boolean isCancelled(BooleanSupplier cancelled) {
        try {
            return cancelled.getAsBoolean();
        } catch (RuntimeException e) {
            LOG.warn("Could not check whether a query is still wanted", e);
            return false;
        }
    }

    @Override
    public void close() {
        watcher.interrupt();
    }
}
