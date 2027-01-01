// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.explorerdesktop.functions.Messages.Plan;
import com.explorerdesktop.functions.Messages.PlannedStep;
import com.explorerdesktop.functions.Messages.RunRef;
import com.explorerdesktop.functions.Messages.StepFailure;
import com.explorerdesktop.functions.Messages.StepOrder;
import com.explorerdesktop.functions.Messages.StepOutcome;
import com.explorerdesktop.functions.Messages.StepRef;
import com.microsoft.durabletask.DurableTaskClient;
import com.microsoft.durabletask.FailureDetails;
import com.microsoft.durabletask.NewOrchestrationInstanceOptions;
import com.microsoft.durabletask.OrchestrationMetadata;
import com.microsoft.durabletask.Task;
import com.microsoft.durabletask.TaskCanceledException;
import com.microsoft.durabletask.TaskFailedException;
import com.microsoft.durabletask.TaskOptions;
import com.microsoft.durabletask.TaskOrchestrationContext;
import com.microsoft.durabletask.azurefunctions.DurableClientContext;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Checks the order of work and what happens when parts of it fail. */
@SuppressWarnings("unchecked")
class RunToolTest {

    private static final String RUN = "run-1";
    private final TaskOrchestrationContext context = mock();
    private final RunFunctions functions = new RunFunctions();

    @BeforeEach
    void prepare() {
        when(context.getInput(String.class)).thenReturn(RUN);
        doReturn(mock(Task.class)).when(context).callActivity(eq("FailStep"), any(), any(TaskOptions.class));
        doReturn(mock(Task.class)).when(context).callActivity(eq("FinishRun"), any(), any(TaskOptions.class));
    }

    private void plan(List<PlannedStep>... waves) {
        Task<Plan> task = mock();
        when(task.await()).thenReturn(new Plan(List.of(waves)));
        when(context.callActivity(eq("BeginRun"), eq(new RunRef(RUN)), any(), eq(Plan.class))).thenReturn(task);
    }

    private static <T> Task<T> failing(Class<? extends RuntimeException> type) {
        RuntimeException error = mock(type);
        if (error instanceof TaskFailedException failure) {
            FailureDetails details = mock();
            when(details.getErrorMessage()).thenReturn("network down");
            when(failure.getErrorDetails()).thenReturn(details);
        }
        Task<T> task = mock();
        when(task.await()).thenThrow(error);
        return task;
    }

    private void step(String step, Task<Boolean> task) {
        when(context.callSubOrchestrator(eq("RunStep"), argThat((Object sent) -> sent instanceof StepOrder(String run, PlannedStep planned)
                && run.equals(RUN) && planned.id().equals(step)), eq(RUN + "-" + step), eq(Boolean.class))).thenReturn(task);
    }

    private boolean run(boolean dax, StepOutcome... outcomes) {
        when(context.getInput(StepOrder.class)).thenReturn(new StepOrder(RUN, new PlannedStep("d", dax)));
        Task<StepOutcome> task = mock();
        when(task.await()).thenReturn(outcomes[0], java.util.Arrays.copyOfRange(outcomes, 1, outcomes.length));
        attempt(dax, task);
        return functions.runStep(context);
    }

    private void attempt(boolean dax, Task<StepOutcome> task) {
        when(context.callActivity(eq(dax ? "SubmitDax" : "ExecuteStep"), eq(new StepRef(RUN, "d")), any(), eq(StepOutcome.class))).thenReturn(task);
    }

    private static <T> Task<T> result(T value) {
        Task<T> task = mock();
        when(task.await()).thenReturn(value);
        return task;
    }

    private void event(Duration wait, Task<Boolean> task) {
        when(context.waitForExternalEvent("finished", wait, Boolean.class)).thenReturn(task);
    }

    private void verifyStarted(String step, boolean started) {
        verify(context, started ? times(1) : never()).callSubOrchestrator(any(), any(), eq(RUN + "-" + step), eq(Boolean.class));
    }

    private void verifyFailed(String step, String text) {
        verify(context).callActivity(eq("FailStep"),
                argThat((Object sent) -> sent instanceof StepFailure(String run, String failed, String error, String detail)
                        && run.equals(RUN) && failed.equals(step) && (error + detail).contains(text)), any(TaskOptions.class));
    }

    private void verifyFinished() {
        verify(context).callActivity(eq("FinishRun"), eq(new RunRef(RUN)), any(TaskOptions.class));
    }

    @Test
    void runsWavesInOrder() {
        plan(List.of(new PlannedStep("a", false), new PlannedStep("d", true)), List.of(new PlannedStep("b", false)));
        step("a", result(true));
        step("d", result(true));
        step("b", result(true));
        functions.runTool(context);
        verifyStarted("b", true);
        verifyFinished();
    }

    @Test
    void stopsAfterAFailedWave() {
        plan(List.of(new PlannedStep("a", false), new PlannedStep("c", false)), List.of(new PlannedStep("b", false)));
        step("a", result(false));
        step("c", failing(TaskFailedException.class));
        functions.runTool(context);
        verifyFailed("c", "network down");
        verifyStarted("b", false);
        verifyFinished();
    }

    @Test
    void waitsOnlyForDaxThatWasSent() {
        assertThat(run(true, StepOutcome.FAILED)).isFalse();
        assertThat(run(true, StepOutcome.SUCCEEDED)).isTrue();
        verify(context, never()).waitForExternalEvent(any(), any(), any());
        event(Duration.ofHours(4), result(true));
        assertThat(run(true, StepOutcome.SENT)).isTrue();
    }

    @Test
    void triesAgainWhileTheDataSourceIsBusy() {
        event(Duration.ofSeconds(5), failing(TaskCanceledException.class));
        event(Duration.ofSeconds(10), result(false));
        assertThat(run(false, StepOutcome.WAITING, StepOutcome.WAITING, StepOutcome.SUCCEEDED)).isTrue();
    }

    @Test
    void givesUpOnADataSourceThatIsAlwaysBusy() {
        Task<Boolean> nothing = failing(TaskCanceledException.class);
        when(context.waitForExternalEvent(eq("finished"), any(), eq(Boolean.class))).thenReturn(nothing);
        assertThat(run(false, StepOutcome.WAITING)).isFalse();
        verifyFailed("d", "12 hours");
    }

    @Test
    void recordsTimeoutsAndRepeatedFailures() {
        event(Duration.ofHours(4), failing(TaskCanceledException.class));
        assertThat(run(true, StepOutcome.SENT)).isFalse();
        verifyFailed("d", "4 hours");
        Task<StepOutcome> broken = failing(TaskFailedException.class);
        when(context.getInput(StepOrder.class)).thenReturn(new StepOrder(RUN, new PlannedStep("d", false)));
        attempt(false, broken);
        assertThat(functions.runStep(context)).isFalse();
        verifyFailed("d", "network down");
    }

    private static void state(DurableTaskClient client, String instance, boolean completed) {
        OrchestrationMetadata metadata = mock();
        when(metadata.isInstanceFound()).thenReturn(true);
        when(metadata.isCompleted()).thenReturn(completed);
        when(client.getInstanceMetadata(instance, false)).thenReturn(metadata);
    }

    @Test
    void looksAfterRunsThatDoNotMoveOn() {
        DurableTaskClient client = mock();
        StepService steps = mock();
        Map<String, String> late = new LinkedHashMap<>();
        late.put("broken", "RUNNING");
        late.put("lost", "QUEUED");
        late.put("gone", "RUNNING");
        late.put("crashed", "RUNNING");
        late.put("busy", "RUNNING");
        late.put("unwanted", "CANCELLING");
        when(steps.unfinished(10)).thenReturn(late);
        when(client.getInstanceMetadata("broken", false)).thenThrow(new IllegalStateException("storage is away"));
        state(client, "crashed", true);
        state(client, "busy", false);
        state(client, "unwanted", false);
        when(steps.stop("unwanted")).thenReturn(List.of("waits", "done", "later"));
        state(client, "unwanted-waits", false);
        state(client, "unwanted-done", true);
        RunFunctions.check(client, steps);
        verify(client).scheduleNewOrchestrationInstance(eq("RunTool"), any(NewOrchestrationInstanceOptions.class));
        verify(steps).interrupted("gone");
        verify(steps).interrupted("crashed");
        verify(steps, times(2)).interrupted(any());
        verify(client).raiseEvent("unwanted-waits", "finished", false);
        verify(client, times(1)).raiseEvent(any(), any(), any());
    }

    @Test
    void closesARunThatCannotBegin() {
        Task<Plan> broken = failing(TaskFailedException.class);
        when(context.callActivity(eq("BeginRun"), any(), any(), eq(Plan.class))).thenReturn(broken);
        functions.runTool(context);
        verifyFinished();
    }

    @Test
    void startsEachRunOnlyOnce() {
        DurableClientContext durable = mock();
        DurableTaskClient client = mock();
        OrchestrationMetadata metadata = mock();
        when(durable.getClient()).thenReturn(client);
        functions.startRun(RUN, durable);
        when(client.getInstanceMetadata(RUN, false)).thenReturn(metadata);
        when(metadata.isInstanceFound()).thenReturn(true);
        functions.startRun(RUN, durable);
        verify(client).scheduleNewOrchestrationInstance(eq("RunTool"), any(NewOrchestrationInstanceOptions.class));
    }
}
