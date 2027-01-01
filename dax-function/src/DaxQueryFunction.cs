// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Text.Json;
using Microsoft.Azure.Functions.Worker;
using Microsoft.Extensions.Logging;

namespace ExplorerDesktop.Dax;

/// <summary>Runs queued DAX queries, stores their results and reports the outcome.</summary>
public sealed partial class DaxQueryFunction(IDaxSource source, IRunStorage storage, TimeProvider clock, ILogger<DaxQueryFunction> logger)
{
    internal const int MaxAttempts = 3;
    internal static readonly TimeSpan CheckEvery = TimeSpan.FromSeconds(3);
    internal static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web);
    private const int MaxDetail = 4_000;
    private const string Cancelled = "Cancelled";

    [Function("DaxQuery")]
    [QueueOutput("dax-replies", Connection = "AppStorage")]
    public Task<string> RunAsync(
        [QueueTrigger("dax-requests", Connection = "AppStorage")] string message, long dequeueCount, CancellationToken cancellation) =>
        HandleAsync(message, dequeueCount, cancellation);

    /// <summary>Problems a retry could fix are thrown, so the queue delivers the request again.</summary>
    internal async Task<string> HandleAsync(string message, long attempt, CancellationToken cancellation)
    {
        var order = JsonSerializer.Deserialize<DaxMessage>(message, Json)
            ?? throw new InvalidOperationException("Empty message");
        var work = Directory.CreateTempSubdirectory("dax");
        // Each attempt writes to its own folder, so a retry never mixes files.
        var path = $"{order.Path}-{attempt}";
        using var unwanted = new CancellationTokenSource();
        using var either = CancellationTokenSource.CreateLinkedTokenSource(cancellation, unwanted.Token);
        using var ended = new CancellationTokenSource();
        var watching = Task.CompletedTask;
        try
        {
            if (await storage.IsCancelledAsync(order.RunId, cancellation))
            {
                return Failed(order, path, Cancelled, null);
            }

            watching = WatchAsync(order.RunId, unwanted, ended.Token);
            await QueryAsync(order, path, work.FullName, either.Token);
            return Reply(new DaxReply(order.RunId, order.StepId, true, null, null, path));
        }
        catch (Exception) when (unwanted.IsCancellationRequested)
        {
            return Failed(order, path, Cancelled, null);
        }
        catch (DaxStepException e)
        {
            LogRejected(logger, e, order.RunId, order.StepId);
            return Failed(order, path, e.Message, e.Detail);
        }
        catch (Exception e) when (e is not OperationCanceledException && attempt >= MaxAttempts)
        {
            LogRejected(logger, e, order.RunId, order.StepId);
            return Failed(order, path, $"The query failed after {MaxAttempts} attempts", e.Message);
        }
        finally
        {
            await ended.CancelAsync();
            await watching;
            work.Delete(recursive: true);
        }
    }

    private async Task QueryAsync(DaxMessage order, string path, string work, CancellationToken cancellation)
    {
        var request = await storage.RequestAsync(order.Path, cancellation);
        DaxText.RequireQuery(request.Query);
        var writer = new ParquetResultWriter(work, ParquetResultWriter.DefaultRowsPerPart,
            (name, file) => storage.UploadAsync($"{path}/{name}", file, cancellation),
            (name, file) => storage.DownloadAsync($"{path}/{name}", file, cancellation));
        // The client library waits for the server on the calling thread, so it gets one of its own.
        var manifest = await Task.Run(() => source.QueryAsync(request, reader => writer.WriteAsync(reader, cancellation), cancellation), cancellation);
        await storage.CompleteAsync(path, manifest, cancellation);
    }

    /// <summary>Stops the query at the server soon after its run is cancelled.</summary>
    private async Task WatchAsync(string runId, CancellationTokenSource unwanted, CancellationToken ended)
    {
        using var timer = new PeriodicTimer(CheckEvery, clock);
        try
        {
            while (await timer.WaitForNextTickAsync(ended))
            {
                if (await IsCancelledAsync(runId, ended))
                {
                    await unwanted.CancelAsync();
                    return;
                }
            }
        }
        catch (OperationCanceledException)
        {
            // The query has ended by itself.
        }
    }

    /// <summary>A short fault of the storage account must not stop a query that someone is waiting for.</summary>
    private async Task<bool> IsCancelledAsync(string runId, CancellationToken ended)
    {
        try
        {
            return await storage.IsCancelledAsync(runId, ended);
        }
        catch (Azure.RequestFailedException e)
        {
            LogNotChecked(logger, e, runId);
            return false;
        }
    }

    /// <summary>A queue message is small, so a long reason is cut off.</summary>
    private static string Failed(DaxMessage order, string path, string error, string? detail) =>
        Reply(new DaxReply(order.RunId, order.StepId, false, error, detail?[..Math.Min(detail.Length, MaxDetail)], path));

    private static string Reply(DaxReply reply) => JsonSerializer.Serialize(reply, Json);

    [LoggerMessage(Level = LogLevel.Error, Message = "DAX step {StepId} of run {RunId} failed")]
    private static partial void LogRejected(ILogger logger, Exception error, string runId, string stepId);

    [LoggerMessage(Level = LogLevel.Warning, Message = "Could not check whether run {RunId} is still wanted")]
    private static partial void LogNotChecked(ILogger logger, Exception error, string runId);
}
