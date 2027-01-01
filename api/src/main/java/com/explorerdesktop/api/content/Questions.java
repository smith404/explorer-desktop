// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Questions that lead to a result. It starts with the first step. After a question, the first rule that fits decides what comes next,
 * then the chosen answer, then the question itself.
 */
public record Questions(@Size(max = 200) List<@Valid Step> steps) {

    private static final Pattern ID = Pattern.compile("[A-Za-z][\\w-]{0,39}");

    /** Whether a step asks something or ends the guide. */
    public enum StepType { QUESTION, RESULT }

    /** How the answers named in a condition are compared with the ones that were chosen. */
    public enum Match { ANY, ALL, NONE }

    /**
     * An answer that can be chosen.
     *
     * @param next the step it leads to, or null to use the question's own. Not used if several answers can be chosen
     */
    public record Answer(@Size(max = 40) String id, @Size(max = 200) String label, @Size(max = 40) String next) {
    }

    /** True if the answers to an earlier question match. */
    public record Condition(@Size(max = 40) String question, @Size(max = 50) List<@Size(max = 40) String> answers, Match match) {

        public Condition {
            answers = answers == null ? List.of() : List.copyOf(answers);
            match = match == null ? Match.ANY : match;
        }
    }

    /** Leads to a step if every condition is true. */
    public record Rule(@Size(max = 20) List<@Valid Condition> when, @Size(max = 40) String next) {

        public Rule {
            when = when == null ? List.of() : List.copyOf(when);
        }
    }

    /**
     * A question or a result.
     *
     * @param text HTML shown under the title
     * @param several true if more than one answer can be chosen
     * @param next where to go when no rule fits and the answer does not say
     */
    public record Step(@Size(max = 40) String id, StepType type, @Size(max = 200) String title, @Size(max = 50_000) String text, boolean several,
            @Size(max = 50) List<@Valid Answer> answers, @Size(max = 50) List<@Valid Rule> rules, @Size(max = 40) String next) {

        public Step {
            type = type == null ? StepType.QUESTION : type;
            title = title == null ? "" : title;
            text = text == null ? "" : text;
            answers = answers == null ? List.of() : List.copyOf(answers);
            rules = rules == null ? List.of() : List.copyOf(rules);
        }

        /** Every step that can follow this one. */
        private List<String> following() {
            Stream<String> chosen = several ? Stream.empty() : answers.stream().map(Answer::next);
            return Stream.concat(Stream.concat(rules.stream().map(Rule::next), chosen), Stream.of(next == null ? "" : next))
                    .filter(id -> !blank(id)).distinct().toList();
        }
    }

    public Questions {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    /** Everything people read in it, for searching. */
    String text() {
        return steps.stream().flatMap(s -> Stream.concat(Stream.of(s.title(), s.text()), s.answers().stream().map(Answer::label)))
                .filter(Objects::nonNull).collect(Collectors.joining("\n"));
    }

    /** What stops this from being published. */
    List<String> problems() {
        List<String> problems = new ArrayList<>();
        if (steps.isEmpty() || steps.getFirst().type() != StepType.QUESTION) {
            return List.of("Start with a question");
        }
        Map<String, Step> byId = new HashMap<>();
        for (Step step : steps) {
            if (step.id() == null || !ID.matcher(step.id()).matches()) {
                problems.add("The id '" + step.id() + "' must start with a letter and use only letters, digits, - and _");
            } else if (byId.put(step.id(), step) != null) {
                problems.add("The id '" + step.id() + "' is used twice");
            }
        }
        if (problems.isEmpty()) {
            steps.forEach(step -> check(step, byId, problems));
        }
        if (problems.isEmpty()) {
            checkPaths(byId, problems);
        }
        return problems;
    }

    private String name(Step step) {
        String kind = step.type() == StepType.QUESTION ? "Question " : "Result ";
        return kind + (blank(step.title()) ? "in place " + (steps.indexOf(step) + 1) : "'" + step.title() + "'");
    }

    private void check(Step step, Map<String, Step> byId, List<String> problems) {
        String name = name(step);
        if (blank(step.title())) {
            problems.add(name + " needs a title");
        }
        if (PlainText.isNotHtml(step.text())) {
            problems.add("The text of " + name + PlainText.NOT_HTML);
        }
        if (step.type() == StepType.RESULT) {
            if (!step.answers().isEmpty() || !step.following().isEmpty()) {
                problems.add(name + " is a result, so it cannot have answers or lead on");
            }
            return;
        }
        checkAnswers(step, name, problems);
        step.rules().forEach(rule -> checkRule(rule, name, byId, problems));
        step.following().stream().filter(id -> !byId.containsKey(id)).forEach(id -> problems.add(name + " leads to '" + id + "', which does not exist"));
    }

    private static void checkAnswers(Step step, String name, List<String> problems) {
        if (step.answers().isEmpty()) {
            problems.add(name + " needs an answer");
        }
        Set<String> ids = new HashSet<>();
        for (Answer answer : step.answers()) {
            if (blank(answer.label())) {
                problems.add(name + " has an answer without text");
            }
            if (answer.id() == null || !ID.matcher(answer.id()).matches() || !ids.add(answer.id())) {
                problems.add(name + " has an answer whose id '" + answer.id() + "' is not valid or is used twice");
            }
            if (!step.several() && blank(answer.next()) && blank(step.next())) {
                problems.add(name + " does not say where the answer '" + answer.label() + "' leads");
            }
        }
        if (step.several() && blank(step.next())) {
            problems.add(name + " does not say where it leads");
        }
    }

    private static void checkRule(Rule rule, String name, Map<String, Step> byId, List<String> problems) {
        if (rule.when().isEmpty() || blank(rule.next())) {
            problems.add(name + " has a rule that is not finished");
        }
        for (Condition condition : rule.when()) {
            Step asked = byId.get(condition.question());
            Set<String> known = asked == null ? Set.of() : asked.answers().stream().map(Answer::id).collect(Collectors.toSet());
            if (condition.answers().isEmpty() || !known.containsAll(condition.answers())) {
                problems.add(name + " has a rule about a question or answer that does not exist");
            }
        }
    }

    /** Finds steps that nothing leads to, and answers that lead round in a circle. */
    private void checkPaths(Map<String, Step> byId, List<String> problems) {
        Map<String, Integer> ways = new HashMap<>();
        Deque<Step> open = new ArrayDeque<>(List.of(steps.getFirst()));
        Set<String> reached = new HashSet<>(Set.of(steps.getFirst().id()));
        while (!open.isEmpty()) {
            for (String next : open.pop().following()) {
                ways.merge(next, 1, Integer::sum);
                if (reached.add(next)) {
                    open.push(byId.get(next));
                }
            }
        }
        steps.stream().filter(s -> !reached.contains(s.id())).forEach(s -> problems.add(name(s) + " is never reached"));
        // Removing steps that nothing else leads to leaves only the ones in a circle.
        if (!ways.containsKey(steps.getFirst().id())) {
            open.push(steps.getFirst());
        }
        int removed = 0;
        while (!open.isEmpty()) {
            removed++;
            for (String next : open.pop().following()) {
                if (ways.merge(next, -1, Integer::sum) == 0) {
                    open.push(byId.get(next));
                }
            }
        }
        if (removed < reached.size()) {
            problems.add("Some answers lead back to an earlier question");
        }
    }
}
