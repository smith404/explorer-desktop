// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.engine.query;

/** A problem in a template, with the line it is on. */
public final class TemplateException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;
    private final int line;
    private final String problem;

    TemplateException(int line, String problem) {
        this(line, problem, null);
    }

    TemplateException(int line, String problem, Throwable cause) {
        super("Template line " + line + ": " + problem, cause);
        this.line = line;
        this.problem = problem;
    }

    public int line() {
        return line;
    }

    /** What is wrong, without saying where. */
    public String problem() {
        return problem;
    }
}
