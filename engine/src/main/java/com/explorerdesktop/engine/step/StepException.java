// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.step;

/** A step failed for a reason that running it again will not fix. The message is shown to everyone who sees the run, so it names no server, table or data source. */
public class StepException extends RuntimeException {

    /** What a step says that was stopped because its run was cancelled. */
    public static final String CANCELLED = "Cancelled";

    private static final long serialVersionUID = 1L;
    private final String detail;

    public StepException(String message) {
        this(message, null, null);
    }

    public StepException(String message, Throwable cause) {
        this(message, null, cause);
    }

    /** @param detail the technical reason, which only Tool Admins see, or null */
    public StepException(String message, String detail, Throwable cause) {
        super(message, cause);
        this.detail = detail;
    }

    public String detail() {
        return detail;
    }

    /** Logs are only for those who run the application, so they get the detail too. */
    @Override
    public String toString() {
        return super.toString() + (detail == null ? "" : ": " + detail);
    }
}
