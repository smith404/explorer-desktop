// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.api.content;

import static org.assertj.core.api.Assertions.assertThat;

import com.explorerdesktop.api.content.Questions.Answer;
import com.explorerdesktop.api.content.Questions.Condition;
import com.explorerdesktop.api.content.Questions.Match;
import com.explorerdesktop.api.content.Questions.Rule;
import com.explorerdesktop.api.content.Questions.Step;
import com.explorerdesktop.api.content.Questions.StepType;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks what question and answer guides need before they can be published. */
class QuestionsTest {

    private static Step question(String id, String next, List<Answer> answers, Rule... rules) {
        return new Step(id, StepType.QUESTION, "About " + id, null, false, answers, List.of(rules), next);
    }

    private static Step result(String id) {
        return new Step(id, StepType.RESULT, "Do " + id, "<p>Read <b>th</b>is</p>", false, null, null, null);
    }

    private static List<Answer> yesNo(String yes, String no) {
        return List.of(new Answer("yes", "Yes", yes), new Answer("no", "No", no));
    }

    private static Rule rule(String question, String answer, String next) {
        return new Rule(List.of(new Condition(question, List.of(answer), Match.ALL)), next);
    }

    private static String problems(Step... steps) {
        return String.join("\n", new Questions(List.of(steps)).problems());
    }

    @Test
    void acceptsAGuideWithRulesAndSharedResults() {
        Questions guide = new Questions(List.of(question("a", null, yesNo("b", "r1")), question("b", "r1", yesNo(null, "r2"), rule("a", "yes", "r2")), result("r1"), result("r2")));
        assertThat(guide.problems()).isEmpty();
        assertThat(PlainText.of(guide.text())).contains("About a", "Yes", "Do r1", "Read this");
    }

    @Test
    void namesWhatIsMissing() {
        assertThat(problems()).isEqualTo("Start with a question");
        assertThat(problems(result("r"))).isEqualTo("Start with a question");
        assertThat(problems(question("a", null, yesNo("r", null)), result("r"))).isEqualTo("Question 'About a' does not say where the answer 'No' leads");
        assertThat(problems(question("a", "gone", yesNo(null, null)))).contains("leads to 'gone', which does not exist");
        assertThat(problems(question("a", "r", List.of()), result("r"))).contains("needs an answer");
        assertThat(problems(question("a", "r", yesNo(null, null), rule("x", "yes", "r")), result("r"))).contains("a question or answer that does not exist");
        assertThat(problems(question("a", "r", yesNo(null, null), rule("a", "yes", null)), result("r"))).contains("a rule that is not finished");
        assertThat(problems(question("a", "a2", yesNo(null, null)), question("a2", "a2", yesNo(null, null)), question("a2", null, null))).contains("'a2' is used twice");
        assertThat(problems(question("1", "r", yesNo(null, null)), result("r"))).contains("must start with a letter");
        assertThat(problems(new Step("a", null, null, null, true, List.of(new Answer("x", "", "r"), new Answer("x", "B", null)), null, null), result("r")))
                .contains("Question in place 1 needs a title", "an answer without text", "'x' is not valid or is used twice", "does not say where it leads");
        assertThat(problems(question("a", "r", yesNo(null, null)), new Step("r", StepType.RESULT, "R", null, false, null, null, "a"))).contains("cannot have answers or lead on");
    }

    @Test
    void findsCirclesAndStepsThatAreNeverReached() {
        assertThat(problems(question("a", "r", yesNo(null, null)), result("r"), result("spare"))).isEqualTo("Result 'Do spare' is never reached");
        assertThat(problems(question("a", null, yesNo("b", "r")), question("b", null, yesNo("a", "r")), result("r"))).isEqualTo("Some answers lead back to an earlier question");
        assertThat(problems(question("a", "b", yesNo(null, null)), question("b", null, yesNo("c", "r")), question("c", "b", yesNo(null, null)), result("r")))
                .isEqualTo("Some answers lead back to an earlier question");
    }

    @Test
    void takesFormattingOutForSearching() {
        assertThat(PlainText.of("<p>Pick a <strong>coun</strong>try</p><p>5 < 6 &amp; <a href=\"/tools/x\">link</a></p>")).isEqualTo(" Pick a country  5 < 6 & link ");
    }

    @Test
    void refusesTextThatIsNotHtml() {
        Step plain = new Step("r", StepType.RESULT, "R", "Read **this**", false, null, null, null);
        assertThat(problems(question("a", "r", yesNo(null, null)), plain)).isEqualTo("The text of Result 'R' must be HTML that starts with a tag, such as <p>");
        Tour tour = new Tour(false, false, List.of(new Tour.Stop("/", "", "", "Look **here**"), new Tour.Stop("/", "", "", "\n<P>Here</P>")));
        assertThat(tour.problems()).containsExactly("The text of stop 1 must be HTML that starts with a tag, such as <p>");
        assertThat(new Content("T", null, null, "# Start", null, null, null).problems(ContentKind.GUIDE)).containsExactly("The text must be HTML that starts with a tag, such as <p>");
        assertThat(new Content("T", null, null, "<h2>Start</h2>", null, null, null).problems(ContentKind.ARTICLE)).isEmpty();
    }
}
