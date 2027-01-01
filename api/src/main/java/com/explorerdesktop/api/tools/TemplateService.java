// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.tools;

import com.explorerdesktop.api.common.Audit;
import com.explorerdesktop.api.common.Person;
import com.explorerdesktop.documents.DocumentFormat;
import com.explorerdesktop.documents.OfficeTemplate;
import com.explorerdesktop.engine.model.DefinitionValidator;
import com.explorerdesktop.engine.model.StepSpec;
import com.explorerdesktop.engine.model.StepType;
import com.explorerdesktop.engine.model.ToolDefinition;
import com.explorerdesktop.engine.store.ResultStore;
import com.explorerdesktop.engine.store.TemplateStore;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Keeps the Word and Excel files that documents are made from. The documents themselves are made by the functions. */
@Service
public class TemplateService {

    private static final int REMEMBERED = 200;
    private static final int MAX_MESSAGES = 10;
    private final TemplateStore store;
    private final Audit audit;
    /** A template never changes, so what was read from it stays true. */
    private final Map<String, Template> known = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Template> eldest) {
            return size() > REMEMBERED;
        }
    });

    /** What is known about a stored file. */
    public record Template(String id, DocumentFormat format, List<OfficeTemplate.Field> fields) {
    }

    public TemplateService(ResultStore results, Audit audit) {
        this.store = results.templates();
        this.audit = audit;
    }

    /** @throws IllegalArgumentException if the file is not safe, or a tag in it is wrong */
    public static Template read(byte[] data) {
        OfficeTemplate template = OfficeTemplate.read(data);
        return new Template(TemplateStore.idOf(data), template.format(), template.fields());
    }

    public Template add(byte[] data, Person actor) {
        Template template = read(data);
        store.add(data);
        known.put(template.id(), template);
        audit.record(actor, "TEMPLATE_ADDED", template.id(), template.format().label);
        return template;
    }

    public Optional<byte[]> data(String id) {
        return store.find(id);
    }

    public Optional<Template> find(String id) {
        Template remembered = id == null ? null : known.get(id);
        if (remembered != null) {
            return Optional.of(remembered);
        }
        Optional<Template> found = store.find(id).map(TemplateService::read);
        found.ifPresent(template -> known.put(id, template));
        return found;
    }

    public Template get(String id) {
        return find(id).orElseThrow(() -> new NoSuchElementException("Template not found"));
    }

    /**
     * What stops the documents of a tool from being made.
     *
     * @param brought templates that are about to be stored, by id
     */
    List<String> problems(ToolDefinition tool, Map<String, Template> brought) {
        List<String> problems = new ArrayList<>();
        for (StepSpec step : tool.steps()) {
            if (step.type() == StepType.DOCUMENT && step.template() != null && step.template().id() != null && !step.template().id().isBlank()) {
                String label = "Step '" + step.id() + "' ";
                Optional<Template> template = Optional.ofNullable(brought.get(step.template().id())).or(() -> find(step.template().id()));
                if (template.isEmpty()) {
                    problems.add(label + "needs its template '" + step.template().name() + "', which is not stored here. Add the file again");
                } else {
                    template.get().fields().stream()
                            .flatMap(f -> DefinitionValidator.problem(tool, step, f.use()).map(p -> label + p + " (" + f.place() + " of the template)").stream())
                            .distinct().limit(MAX_MESSAGES).forEach(problems::add);
                }
            }
        }
        return problems;
    }
}
