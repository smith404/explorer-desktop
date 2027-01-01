// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.documents;

import com.explorerdesktop.dataset.Manifest;
import com.explorerdesktop.dataset.Part;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.query.TextTemplate;
import com.explorerdesktop.engine.step.StepContext;
import com.explorerdesktop.engine.step.StepException;
import com.explorerdesktop.engine.step.StepExecutor;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;

/** Makes a document from a template or layout, the user's choices and the results of earlier steps. The document is stored as the only part of the step's result. */
public final class DocumentStepExecutor implements StepExecutor {

    /** Characters that Windows does not allow in file names, and those that cannot be seen. */
    private static final Pattern NOT_IN_NAMES = Pattern.compile("[\\\\/:*?\"<>|\\p{C}]+");
    private static final int MAX_NAME = 120;
    /** A large workbook takes several hundred megabytes while it is made, so they are made one at a time. */
    private static final ReentrantLock FILLING = new ReentrantLock();
    private final Function<String, Optional<byte[]>> templates;

    /** @param templates finds a stored template */
    public DocumentStepExecutor(Function<String, Optional<byte[]>> templates) {
        this.templates = templates;
    }

    @Override
    public Manifest execute(StepContext context) {
        StepSpec step = context.step();
        try {
            String title = fileName(step, context.inputs());
            Filler filler = step.layout() == null ? office(step, context) : pdf(step, context, title);
            String name = title + filler.format().ending;
            Path file = context.workDirectory().resolve("document");
            FILLING.lock();
            try (OutputStream out = Files.newOutputStream(file)) {
                filler.work().fill(out);
            } finally {
                FILLING.unlock();
            }
            context.sink().accept(name, file);
            return new Manifest(List.of(), List.of(new Part(name, 0, Files.size(file))));
        } catch (IllegalArgumentException e) {
            throw new StepException(e.getMessage(), e);
        } catch (IOException e) {
            throw new UncheckedIOException("The document could not be written", e);
        }
    }

    /** Writes a finished document. */
    @FunctionalInterface
    private interface Work {
        void fill(OutputStream out) throws IOException;
    }

    private record Filler(DocumentFormat format, Work work) {
    }

    private Filler office(StepSpec step, StepContext context) {
        String id = step.template() == null ? "" : step.template().id();
        byte[] data = templates.apply(id).orElseThrow(() -> new StepException("The template of '" + step.id() + "' is not stored here. Add the file again"));
        OfficeTemplate template = OfficeTemplate.read(data);
        return new Filler(template.format(), out -> template.fill(context.inputs(), out));
    }

    private static Filler pdf(StepSpec step, StepContext context, String title) {
        return new Filler(DocumentFormat.PDF, out -> PdfDocument.write(step.layout(), context.inputs(), title, out));
    }

    private static String fileName(StepSpec step, Map<String, Object> values) {
        String name = NOT_IN_NAMES.matcher(TextTemplate.parse(step.code()).render(values)).replaceAll(" ").replaceAll("\\s+", " ").strip();
        name = name.length() > MAX_NAME ? name.substring(0, MAX_NAME).strip() : name;
        return name.isEmpty() ? step.id() : name;
    }
}
