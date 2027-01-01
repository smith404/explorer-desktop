// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
namespace ExplorerDesktop.Dax;

/// <summary>A DAX parameter as text, with the type to convert it to.</summary>
public sealed record DaxParameter(string Name, string Type, string? Value);

/// <summary>Says where a request is. A message in a queue is too small for a long query.</summary>
public sealed record DaxMessage(string RunId, string StepId, string Path);

/// <summary>A request from the run orchestration, kept in the storage account.</summary>
public sealed record DaxRequest(string Server, string Database, string Query, IReadOnlyList<DaxParameter> Parameters);

/// <summary>The outcome of a request. The manifest of a result is in the storage account.</summary>
public sealed record DaxReply(
    string RunId, string StepId, bool Succeeded, string? Error, string? Detail, string ResultPath);

/// <summary>A result column, in the same form the Java services write.</summary>
public sealed record Column(string Name, string Type, int Scale);

/// <summary>One Parquet file of a result.</summary>
public sealed record Part(string Name, long Rows, long Bytes);

/// <summary>Describes a stored result.</summary>
public sealed record Manifest(IReadOnlyList<Column> Columns, IReadOnlyList<Part> Parts);

/// <summary>
/// A failure that running the query again will not fix. The message is shown to everyone who sees the run, and the detail only to Tool Admins.
/// </summary>
public sealed class DaxStepException(string message, string? detail = null, Exception? inner = null) : Exception(message, inner)
{
    public string? Detail { get; } = detail;
}
