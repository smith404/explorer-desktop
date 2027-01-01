// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import java.util.List;

/** Data passed between functions. */
public final class Messages {

    private Messages() {
    }

    /** A run. A plain string would reach an activity with its JSON quotes still on. */
    public record RunRef(String runId) {
    }

    /** One step of a run. */
    public record StepRef(String runId, String stepId) {
    }

    /** A step that could not be completed. */
    public record StepFailure(String runId, String stepId, String error, String detail) {
    }

    /** How an attempt to run a step ended. {@code SENT} means that a reply will follow, and {@code WAITING} that its data source is busy. */
    public enum StepOutcome { SUCCEEDED, SENT, FAILED, WAITING }

    /** A step to run, for the process that looks after it. */
    public record StepOrder(String runId, PlannedStep step) {
    }

    /** One step in a plan. */
    public record PlannedStep(String id, boolean dax) {
    }

    /** Steps in the order they can run; steps in one wave run together. */
    public record Plan(List<List<PlannedStep>> waves) {
    }

    /** A DAX parameter as text plus the type to convert it to. */
    public record DaxParameter(String name, String type, String value) {
    }

    /** Tells the DAX function where to find a request. A message in a queue is too small for a long query. */
    public record DaxMessage(String runId, String stepId, String path) {
    }

    /** Request to the DAX function, which it reads from storage. */
    public record DaxRequest(String server, String database, String query, List<DaxParameter> parameters) {
    }

    /** Reply from the DAX function. The manifest of the result is in storage. */
    public record DaxReply(String runId, String stepId, boolean succeeded, String error, String detail, String resultPath) {
    }
}
