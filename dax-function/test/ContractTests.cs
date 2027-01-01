// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Text.Json;
using System.Text.Json.Nodes;
using Xunit;

namespace ExplorerDesktop.Dax.Tests;

/// <summary>The messages in <c>contract</c> are also read and written by the tests of the Java functions, so both sides stay alike.</summary>
public sealed class ContractTests
{
    private static string Text(string name) => File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "contract", name + ".json"));

    private static T Read<T>(string name) => JsonSerializer.Deserialize<T>(Text(name), DaxQueryFunction.Json)!;

    private static void Writes<T>(string name, T value)
    {
        var written = JsonSerializer.Serialize(value, DaxQueryFunction.Json);
        Assert.True(JsonNode.DeepEquals(JsonNode.Parse(Text(name)), JsonNode.Parse(written)), written);
    }

    [Fact]
    public void Reads_what_the_java_functions_send()
    {
        Assert.Equal(new DaxMessage("run", "s0", "runs/run/s0/1"), Read<DaxMessage>("message"));
        var request = Read<DaxRequest>("request");
        Assert.Equal(("asazure://uksouth.asazure.windows.net/risk", "Risk"), (request.Server, request.Database));
        DaxText.RequireQuery(request.Query);
        Assert.Equal(Enumerable.Range(1, 6).Select(i => $"t__{i}"), request.Parameters.Select(p => p.Name));
        Assert.Equal(
            ["Zürich \"Nord\"", new DateTime(2026, 1, 30), -9007199254740993L, 0.125m, true, DBNull.Value],
            request.Parameters.Select(AnalysisServicesSource.ToValue));
    }

    [Fact]
    public void Writes_what_the_java_functions_read()
    {
        Writes("reply-succeeded", new DaxReply("run", "s0", true, null, null, "runs/run/s0/1-1"));
        Writes("reply-failed", new DaxReply("run", "s0", false, "The query failed", "Column 'x' was not found", "runs/run/s0/1-1"));
    }

    [Fact]
    public async Task Describes_results_as_the_java_services_do()
    {
        using var table = new System.Data.DataTable();
        foreach (var (name, type) in new[] { ("a", typeof(string)), ("b", typeof(long)), ("c", typeof(double)), ("d", typeof(decimal)), ("e", typeof(bool)), ("f", typeof(DateTime)) })
        {
            table.Columns.Add(name, type);
        }

        table.Rows.Add("x", 1L, 0.5d, 1.25m, true, new DateTime(2026, 1, 1));
        table.Rows.Add("y", 2L, 1.5d, 2.25m, false, new DateTime(2026, 1, 2));
        var work = Directory.CreateTempSubdirectory("contract");
        try
        {
            using var reader = table.CreateDataReader();
            var manifest = await new ParquetResultWriter(work.FullName, 10, (_, _) => Task.CompletedTask, (_, _) => Task.CompletedTask).WriteAsync(reader, CancellationToken.None);
            // The size of a Parquet file depends on the library that writes it.
            Assert.All(manifest.Parts, p => Assert.True(p.Bytes > 0));
            Writes("manifest", manifest with { Parts = [.. manifest.Parts.Select(p => p with { Bytes = 70 })] });
        }
        finally
        {
            work.Delete(recursive: true);
        }
    }
}
