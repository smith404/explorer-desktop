// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
package com.explorerdesktop.functions;

import com.explorerdesktop.functions.Messages.DaxMessage;
import com.explorerdesktop.functions.Messages.DaxReply;
import com.explorerdesktop.functions.Messages.Plan;
import com.explorerdesktop.functions.Messages.PlannedStep;
import com.explorerdesktop.functions.Messages.RunRef;
import com.explorerdesktop.functions.Messages.StepFailure;
import com.explorerdesktop.functions.Messages.StepOrder;
import com.explorerdesktop.functions.Messages.StepOutcome;
import com.explorerdesktop.functions.Messages.StepRef;
import com.microsoft.azure.functions.annotation.FunctionName;
import com.microsoft.azure.functions.annotation.QueueTrigger;
import com.microsoft.azure.functions.annotation.TimerTrigger;
import com.microsoft.durabletask.DurableTaskClient;
import com.microsoft.durabletask.NewOrchestrationInstanceOptions;
import com.microsoft.durabletask.OrchestrationMetadata;
import com.microsoft.durabletask.RetryPolicy;
import com.microsoft.durabletask.Task;
import com.microsoft.durabletask.TaskCanceledException;
import com.microsoft.durabletask.TaskFailedException;
import com.microsoft.durabletask.TaskOptions;
import com.microsoft.durabletask.TaskOrchestrationContext;
import com.microsoft.durabletask.azurefunctions.DurableActivityTrigger;
import com.microsoft.durabletask.azurefunctions.DurableClientContext;
import com.microsoft.durabletask.azurefunctions.DurableClientInput;
import com.microsoft.durabletask.azurefunctions.DurableOrchestrationTrigger;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/** The Azure Functions that run a tool in the background. */
public class RunFunctions {

    private static final Logger LOG = LoggerFactory.getLogger(RunFunctions.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String STORAGE = "AppStorage";
    private static final Duration DAX_LIMIT = Duration.ofHours(4);
    private static final int ATTEMPTS = 4;
    /** For steps, which can take long: after 10, 40 and 160 seconds. */
    private static final TaskOptions WORK = new TaskOptions(new RetryPolicy(ATTEMPTS, Duration.ofSeconds(10)).setBackoffCoefficient(4));
    /** For noting what happened. Without that a run would never end, so this goes on for about half an hour. */
    private static final TaskOptions RECORD = new TaskOptions(new RetryPolicy(20, Duration.ofSeconds(5)).setBackoffCoefficient(2)
            .setMaxRetryInterval(Duration.ofMinutes(2)));
    private static final Duration SHORT_PAUSE = Duration.ofSeconds(5);
    private static final Duration LONG_PAUSE = Duration.ofMinutes(1);
    private static final Duration LONGEST_WAIT = Duration.ofHours(12);
    private static final int LATE_MINUTES = 10;
    /** The event that ends the wait of a step. */
    private static final String FINISHED = "finished";
    /** Starts every message that an operator should look at. The alert rule in infra/alerts.bicep looks for it. */
    static final String ATTENTION = "[attention]";

    /** Tells the application server which data sources are configured here. Repeats, so a changed setting is noticed. */
    @FunctionName("PublishDataSources")
    public void publishDataSources(@TimerTrigger(name = "timer", schedule = "%DATA_SOURCES_SCHEDULE%") String timer) {
        Services.publishSources();
    }

    /** Every hour, deletes the results that their tools no longer want to keep. */
    @FunctionName("DeleteExpiredResults")
    public void deleteExpiredResults(@TimerTrigger(name = "timer", schedule = "0 15 * * * *") String timer) {
        Services.steps().deleteExpired();
    }

    @FunctionName("StartRun")
    public void startRun(@QueueTrigger(name = "runId", queueName = "run-requests", connection = STORAGE) String runId,
            @DurableClientInput(name = "durable") DurableClientContext durable) {
        start(durable.getClient(), runId);
    }

    /** Starting a run again does nothing. */
    private static void start(DurableTaskClient client, String runId) {
        if (status(client, runId) == null) {
            client.scheduleNewOrchestrationInstance("RunTool",
                    new NewOrchestrationInstanceOptions().setInstanceId(runId).setInput(runId));
        }
    }

    private static OrchestrationMetadata status(DurableTaskClient client, String instance) {
        OrchestrationMetadata status = client.getInstanceMetadata(instance, false);
        return status == null || !status.isInstanceFound() ? null : status;
    }

    /** A run that could not be started is marked as failed, so it does not stay queued. */
    @FunctionName("RunAbandoned")
    public void runAbandoned(@QueueTrigger(name = "runId", queueName = "run-requests-poison", connection = STORAGE) String runId) {
        LOG.error("{} Run {} could not be started", ATTENTION, runId);
        Services.steps().interrupted(runId);
    }

    /** Wakes up every step that waits, so that a cancelled run ends now. Its queries are stopped at the data source. */
    @FunctionName("CancelRun")
    public void cancelRun(@QueueTrigger(name = "runId", queueName = "run-cancellations", connection = STORAGE) String runId,
            @DurableClientInput(name = "durable") DurableClientContext durable) {
        cancel(durable.getClient(), Services.steps(), runId);
    }

    private static void cancel(DurableTaskClient client, StepService steps, String runId) {
        steps.stop(runId).forEach(step -> tell(client, runId, step, false));
    }

    /** Every five minutes, looks after runs that should have moved on: a message can be lost, and a worker can be stopped. */
    @FunctionName("CheckRuns")
    public void checkRuns(@TimerTrigger(name = "timer", schedule = "0 */5 * * * *") String timer,
            @DurableClientInput(name = "durable") DurableClientContext durable) {
        check(durable.getClient(), Services.steps());
    }

    static void check(DurableTaskClient client, StepService steps) {
        steps.unfinished(LATE_MINUTES).forEach((runId, state) -> {
            try {
                OrchestrationMetadata status = status(client, runId);
                if (status == null && "QUEUED".equals(state)) {
                    LOG.error("{} Run {} was never started, and is started now", ATTENTION, runId);
                    start(client, runId);
                } else if (status == null || status.isCompleted()) {
                    LOG.error("{} Nobody was working on run {}, so it was ended", ATTENTION, runId);
                    steps.interrupted(runId);
                } else if ("CANCELLING".equals(state)) {
                    cancel(client, steps, runId);
                }
            } catch (RuntimeException e) {
                LOG.error("{} Run {} could not be checked", ATTENTION, runId, e);
            }
        });
    }

    /** Runs each wave of steps in turn and stops after a wave with a failure. Must stay deterministic. */
    @FunctionName("RunTool")
    public void runTool(@DurableOrchestrationTrigger(name = "context") TaskOrchestrationContext context) {
        String runId = context.getInput(String.class);
        RunRef run = new RunRef(runId);
        for (List<PlannedStep> wave : plan(context, run).waves()) {
            if (!runWave(context, runId, wave)) {
                break;
            }
        }
        context.callActivity("FinishRun", run, RECORD).await();
    }

    /** A run that cannot begin gets an empty plan, so it still goes on to be marked as failed. */
    private static Plan plan(TaskOrchestrationContext context, RunRef run) {
        try {
            return context.callActivity("BeginRun", run, RECORD, Plan.class).await();
        } catch (TaskFailedException e) {
            return new Plan(List.of());
        }
    }

    /** Starts every step of the wave before waiting for any of them. Each has a process of its own, because it may have to wait. */
    private static boolean runWave(TaskOrchestrationContext context, String runId, List<PlannedStep> wave) {
        Map<PlannedStep, Task<Boolean>> started = new LinkedHashMap<>();
        for (PlannedStep step : wave) {
            started.put(step, context.callSubOrchestrator("RunStep", new StepOrder(runId, step), instance(runId, step.id()), Boolean.class));
        }
        boolean succeeded = true;
        for (Map.Entry<PlannedStep, Task<Boolean>> entry : started.entrySet()) {
            try {
                succeeded &= Boolean.TRUE.equals(entry.getValue().await());
            } catch (TaskFailedException e) {
                succeeded = false;
                fail(context, new StepFailure(runId, entry.getKey().id(), "The step was interrupted", e.getErrorDetails().getErrorMessage()));
            }
        }
        return succeeded;
    }

    private static void fail(TaskOrchestrationContext context, StepFailure failure) {
        context.callActivity("FailStep", failure, RECORD).await();
    }

    private static String instance(String runId, String stepId) {
        return runId + "-" + stepId;
    }

    /** Runs one step. While its data source is busy it waits here, where it does not keep a worker. Must stay deterministic. */
    @FunctionName("RunStep")
    public boolean runStep(@DurableOrchestrationTrigger(name = "context") TaskOrchestrationContext context) {
        StepOrder order = context.getInput(StepOrder.class);
        StepRef step = new StepRef(order.runId(), order.step().id());
        String error;
        String detail = null;
        try {
            StepOutcome outcome = attempt(context, order, step);
            Duration waited = Duration.ZERO;
            for (Duration pause = SHORT_PAUSE; outcome == StepOutcome.WAITING && waited.compareTo(LONGEST_WAIT) < 0; pause = longer(pause)) {
                waitFor(context, pause);
                waited = waited.plus(pause);
                outcome = attempt(context, order, step);
            }
            if (outcome != StepOutcome.SENT && outcome != StepOutcome.WAITING) {
                return outcome == StepOutcome.SUCCEEDED;
            }
            if (outcome == StepOutcome.SENT) {
                return Boolean.TRUE.equals(context.waitForExternalEvent(FINISHED, DAX_LIMIT, Boolean.class).await());
            }
            error = "The data source was busy for more than " + LONGEST_WAIT.toHours() + " hours";
        } catch (TaskCanceledException e) {
            error = "The query did not finish within " + DAX_LIMIT.toHours() + " hours";
        } catch (TaskFailedException e) {
            error = "The step failed after " + ATTEMPTS + " attempts";
            detail = e.getErrorDetails().getErrorMessage();
        }
        fail(context, new StepFailure(step.runId(), step.stepId(), error, detail));
        return false;
    }

    private static StepOutcome attempt(TaskOrchestrationContext context, StepOrder order, StepRef step) {
        return context.callActivity(order.step().dax() ? "SubmitDax" : "ExecuteStep", step, WORK, StepOutcome.class).await();
    }

    private static Duration longer(Duration pause) {
        return pause.compareTo(LONG_PAUSE) < 0 ? pause.multipliedBy(2) : LONG_PAUSE;
    }

    /** Ends early if the run is cancelled. */
    private static void waitFor(TaskOrchestrationContext context, Duration pause) {
        try {
            context.waitForExternalEvent(FINISHED, pause, Boolean.class).await();
        } catch (TaskCanceledException e) {
            // Nothing happened, so it is time to try again.
        }
    }

    @FunctionName("BeginRun")
    public Plan beginRun(@DurableActivityTrigger(name = "run") RunRef run) {
        return Services.steps().begin(run.runId());
    }

    @FunctionName("ExecuteStep")
    public StepOutcome executeStep(@DurableActivityTrigger(name = "step") StepRef step) {
        return Services.steps().execute(step);
    }

    @FunctionName("SubmitDax")
    public StepOutcome submitDax(@DurableActivityTrigger(name = "step") StepRef step) {
        return Services.steps().submitDax(step);
    }

    @FunctionName("DaxFinished")
    public void daxFinished(@QueueTrigger(name = "message", queueName = "dax-replies", connection = STORAGE) String message,
            @DurableClientInput(name = "durable") DurableClientContext durable) {
        record(message, durable.getClient());
    }

    /** A reply that could not be recorded for several minutes. Its result is in storage, so it is worth another try. */
    @FunctionName("DaxReplyAbandoned")
    public void daxReplyAbandoned(@QueueTrigger(name = "message", queueName = "dax-replies-poison", connection = STORAGE) String message,
            @DurableClientInput(name = "durable") DurableClientContext durable) {
        LOG.error("{} A DAX reply could not be recorded, and is tried again", ATTENTION);
        record(message, durable.getClient());
    }

    private static void record(String message, DurableTaskClient client) {
        DaxReply reply = JSON.readValue(message, DaxReply.class);
        Services.steps().daxFinished(reply);
        tell(client, reply.runId(), reply.stepId(), reply.succeeded());
    }

    /** Tells the process of a step that its wait is over. One that has ended does not need to know. */
    private static void tell(DurableTaskClient client, String runId, String stepId, boolean succeeded) {
        OrchestrationMetadata status = status(client, instance(runId, stepId));
        if (status != null && !status.isCompleted()) {
            client.raiseEvent(instance(runId, stepId), FINISHED, succeeded);
        }
    }

    /** The DAX function gave up on a request, for example because its host kept being stopped. */
    @FunctionName("DaxAbandoned")
    public void daxAbandoned(
            @QueueTrigger(name = "message", queueName = "dax-requests-poison", connection = STORAGE) String message,
            @DurableClientInput(name = "durable") DurableClientContext durable) {
        DaxMessage request = JSON.readValue(message, DaxMessage.class);
        LOG.error("{} The DAX query of step {} of run {} was interrupted several times", ATTENTION, request.stepId(), request.runId());
        Services.steps().fail(new StepFailure(request.runId(), request.stepId(), "The DAX query was interrupted several times and was stopped", null));
        tell(durable.getClient(), request.runId(), request.stepId(), false);
    }

    @FunctionName("FailStep")
    public void failStep(@DurableActivityTrigger(name = "failure") StepFailure failure) {
        Services.steps().fail(failure);
    }

    @FunctionName("FinishRun")
    public void finishRun(@DurableActivityTrigger(name = "run") RunRef run) {
        Services.steps().finish(run.runId());
    }
}
