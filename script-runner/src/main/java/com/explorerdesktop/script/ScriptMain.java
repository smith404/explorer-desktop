// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.script;

import com.explorerdesktop.dataset.DatasetException;
import groovy.lang.Binding;
import groovy.lang.GroovyShell;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.codehaus.groovy.runtime.StackTraceUtils;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Runs one script in its own process. Arguments: work directory, output directory. */
public final class ScriptMain {

    static final String ERROR_FILE = "error.txt";

    private ScriptMain() {
    }

    public static void main(String[] args) throws IOException {
        Path work = Path.of(args[0]);
        if (!run(work, Path.of(args[1]))) {
            System.exit(1);
        }
    }

    @SuppressWarnings("java:S1181") // a script may fail with any error, including assertion and stack errors
    static boolean run(Path work, Path output) throws IOException {
        try {
            CompilerConfiguration configuration = new CompilerConfiguration();
            configuration.setScriptBaseClass(ScriptApi.class.getName());
            Map<?, ?> inputs = JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build()
                    .readValue(Files.readString(work.resolve("inputs.json")), Map.class);
            GroovyShell shell = new GroovyShell(new Binding(Map.of("inputs", inputs)), configuration);
            ScriptApi script = (ScriptApi) shell.parse(Files.readString(work.resolve("script.groovy")), "Script.groovy");
            script.prepare(work, output);
            script.run();
            Files.writeString(output.resolve("manifest.json"), script.finish().toJson());
            return true;
        } catch (Throwable e) {
            Files.writeString(work.resolve(ERROR_FILE), describe(e));
            return false;
        }
    }

    private static String describe(Throwable error) {
        Throwable root = StackTraceUtils.sanitizeRootCause(error);
        // Our own message names the column. The cause behind it only makes sense to a programmer.
        String message = error instanceof DatasetException ? error.getMessage() : root.getMessage();
        for (StackTraceElement frame : root.getStackTrace()) {
            if ("Script.groovy".equals(frame.getFileName())) {
                return message + " (line " + frame.getLineNumber() + ")";
            }
        }
        return message == null ? root.getClass().getSimpleName() : message;
    }
}
