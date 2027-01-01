// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using System.Data;
using System.Text.Json;
using Azure;
using Microsoft.Extensions.Logging.Abstractions;
using Parquet;
using Xunit;

namespace ExplorerDesktop.Dax.Tests;

public sealed class DaxTests : IDisposable
{
    private readonly DirectoryInfo work = Directory.CreateTempSubdirectory("daxtest");
    private readonly List<string> kept = [];

    public void Dispose() => work.Delete(recursive: true);

    private Task Keep(string name, string file)
    {
        var target = Path.Combine(work.FullName, "kept-" + name);
        File.Copy(file, target, overwrite: true);
        if (!kept.Contains(target))
        {
            kept.Add(target);
        }

        return Task.CompletedTask;
    }

    private Task Fetch(string name, string file)
    {
        File.Copy(Path.Combine(work.FullName, "kept-" + name), file);
        return Task.CompletedTask;
    }

    private static DataTable Table(int rows)
    {
        var table = new DataTable();
        table.Columns.Add("Sales[Region]", typeof(string));
        table.Columns.Add("[Total]", typeof(object));
        table.Columns.Add("'Date'[Day]", typeof(DateTime));
        table.Columns.Add("[Count]", typeof(long));
        table.Columns.Add("[Flag]", typeof(bool));
        for (var i = 0; i < rows; i++)
        {
            table.Rows.Add($"R{i}", i == 0 ? DBNull.Value : i % 2 == 0 ? 1.25m : 3L, new DateTime(2026, 1, 1), i, i % 2 == 0);
        }

        return table;
    }

    [Fact]
    public async Task Splits_results_into_parts_and_detects_types()
    {
        using var reader = Table(25).CreateDataReader();
        var manifest = await new ParquetResultWriter(work.FullName, 10, Keep, Fetch).WriteAsync(reader, CancellationToken.None);

        Assert.Equal([10L, 10L, 5L], manifest.Parts.Select(p => p.Rows));
        Assert.Equal(["Region", "Total", "Day", "Count", "Flag"], manifest.Columns.Select(c => c.Name));
        Assert.Equal(["STRING", "DECIMAL", "TIMESTAMP", "LONG", "BOOLEAN"], manifest.Columns.Select(c => c.Type));
        Assert.Equal(3, kept.Count);
        await using var parquet = await ParquetReader.CreateAsync(kept[2]);
        Assert.Equal(5, parquet.Schema.GetDataFields().Length);
    }

    [Fact]
    public async Task Later_rows_can_widen_a_column_without_losing_anything()
    {
        using var table = new DataTable();
        foreach (var name in new[] { "fraction", "ratio", "late", "mixed", "text", "flag", "never" })
        {
            table.Columns.Add(name, typeof(object));
        }

        for (var i = 0; i < 25; i++)
        {
            object none = DBNull.Value;
            table.Rows.Add(i < 12 ? 7L : 1234.56m, i < 12 ? 2.5m : 0.5d, i < 20 ? none : 3.25m, i < 12 ? 1.50m : "many", i == 1 ? none : i == 2 ? "" : "x", i < 24 ? none : true, none);
        }

        using var reader = table.CreateDataReader();
        var manifest = await new ParquetResultWriter(work.FullName, 10, Keep, Fetch).WriteAsync(reader, CancellationToken.None);

        Assert.Equal(["DECIMAL", "DOUBLE", "DECIMAL", "STRING", "STRING", "BOOLEAN", "STRING"], manifest.Columns.Select(c => c.Type));
        Assert.Equal([10L, 10L, 5L], manifest.Parts.Select(p => p.Rows));
        Assert.Equal(kept.Select(f => new FileInfo(f).Length), manifest.Parts.Select(p => p.Bytes));
        var rows = new List<object?[]>();
        foreach (var file in kept)
        {
            rows.AddRange(await ParquetResultReader.ReadAsync(file, manifest.Columns, CancellationToken.None));
        }

        Assert.Equal(new object?[] { 7m, 2.5d, null, "1.5", "x", null, null }, rows[0]);
        Assert.Equal(new object?[] { 1234.56m, 0.5d, 3.25m, "many", "x", true, null }, rows[24]);
        Assert.Null(rows[1][4]);
        Assert.Equal("", rows[2][4]);
    }

    [Theory]
    [InlineData(0, 1)]
    [InlineData(20, 2)]
    public async Task Writes_the_expected_number_of_parts(int rows, int parts)
    {
        using var reader = Table(rows).CreateDataReader();
        var manifest = await new ParquetResultWriter(work.FullName, 10, Keep, Fetch).WriteAsync(reader, CancellationToken.None);
        Assert.Equal(parts, manifest.Parts.Count);
    }

    [Fact]
    public void Keeps_table_names_only_when_columns_clash() =>
        Assert.Equal(["Sales_Name", "Store_Name", "Total", "Total_2x"],
            ColumnNames.Friendly(["Sales[Name]", "'Store'[Name]", "[Total]", "Total_2x"]));

    [Fact]
    public void Connection_values_cannot_add_settings()
    {
        var parsed = new System.Data.Common.DbConnectionStringBuilder
        {
            ConnectionString = AnalysisServicesSource.ConnectionString("asazure://uk/x", "Model;EffectiveUserName=boss"),
        };
        Assert.False(parsed.ContainsKey("EffectiveUserName"));
        Assert.Equal("Model;EffectiveUserName=boss", parsed["Initial Catalog"]);
    }

    [Theory]
    [InlineData("INTEGER", "5", typeof(long))]
    [InlineData("DECIMAL", "5.5", typeof(decimal))]
    [InlineData("DATE", "2026-01-31", typeof(DateTime))]
    [InlineData("DATE", "2026-01-31T17:30:00", typeof(DateTime))]
    [InlineData("BOOLEAN", "true", typeof(bool))]
    [InlineData("TEXT", "x", typeof(string))]
    [InlineData("TEXT", null, typeof(DBNull))]
    public void Converts_parameters(string type, string? value, Type expected) =>
        Assert.IsType(expected, AnalysisServicesSource.ToValue(new DaxParameter("p", type, value)));

    [Fact]
    public async Task Reads_recorded_results()
    {
        await File.WriteAllTextAsync(Path.Combine(work.FullName, "Risk.csv"), "Region:string,Amount:decimal\nNorth,1.5\nSouth,\n");
        var source = new RecordedSource(work.FullName, TimeSpan.Zero);
        var rows = await source.QueryAsync(Request("risk"), r =>
        {
            var count = 0;
            while (r.Read())
            {
                count++;
            }

            return Task.FromResult(count);
        }, CancellationToken.None);
        Assert.Equal(2, rows);
        await Assert.ThrowsAsync<DaxStepException>(
            () => source.QueryAsync(Request("other"), _ => Task.FromResult(0), CancellationToken.None));
    }

    [Theory]
    [InlineData("EVALUATE T")]
    [InlineData("  -- total\n// more\n/* and\nmore */ define measure T[x] = 1 evaluate T")]
    public void AcceptsQueries(string text) => Assert.Null(Record.Exception(() => DaxText.RequireQuery(text)));

    [Theory]
    [InlineData("")]
    [InlineData("-- EVALUATE T")]
    [InlineData("/* EVALUATE T")]
    [InlineData("EVALUATED")]
    [InlineData("{ \"delete\": { \"object\": { \"database\": \"Risk\" } } }")]
    [InlineData("<Delete xmlns=\"http://schemas.microsoft.com/analysisservices/2003/engine\"/>")]
    [InlineData("UPDATE CUBE [Risk] SET ([Measures].[x]) = 1")]
    public void RefusesCommands(string text) => Assert.Contains("only read", Assert.Throws<DaxStepException>(() => DaxText.RequireQuery(text)).Message, StringComparison.Ordinal);

    private static DaxRequest Request(string model) => new("asazure://uk/x", model, "EVALUATE T", []);

    private sealed class FailingSource(Exception error) : IDaxSource
    {
        public Task<T> QueryAsync<T>(DaxRequest request, Func<IDataReader, Task<T>> read, CancellationToken cancellation) =>
            Task.FromException<T>(error);
    }

    /// <summary>Waits for ever, like a query that takes long, until it is told to stop.</summary>
    private sealed class SlowSource : IDaxSource
    {
        public async Task<T> QueryAsync<T>(DaxRequest request, Func<IDataReader, Task<T>> read, CancellationToken cancellation)
        {
            await Task.Delay(Timeout.Infinite, cancellation);
            throw new InvalidOperationException();
        }
    }

    private sealed class TableSource : IDaxSource
    {
        public async Task<T> QueryAsync<T>(DaxRequest request, Func<IDataReader, Task<T>> read, CancellationToken cancellation)
        {
            using var reader = Table(3).CreateDataReader();
            return await read(reader);
        }
    }

    /// <summary>Keeps everything in memory. The run is cancelled when it has been asked this many times.</summary>
    private sealed class MemoryStorage(int cancelledAt = int.MaxValue) : IRunStorage
    {
        private int asked;

        public List<string> Written { get; } = [];

        public Task<DaxRequest> RequestAsync(string path, CancellationToken cancellation) => Task.FromResult(Request("m"));

        public Task<bool> IsCancelledAsync(string runId, CancellationToken cancellation)
        {
            asked++;
            // One fault on the way must not matter.
            return asked == 2 ? throw new RequestFailedException("storage is away") : Task.FromResult(asked >= cancelledAt);
        }

        public Task UploadAsync(string path, string file, CancellationToken cancellation)
        {
            Written.Add(path);
            return Task.CompletedTask;
        }

        public Task DownloadAsync(string path, string file, CancellationToken cancellation) => Task.CompletedTask;

        public Task CompleteAsync(string path, Manifest manifest, CancellationToken cancellation) => UploadAsync(path + "/manifest", "", cancellation);
    }

    private static DaxQueryFunction Function(IDaxSource source, IRunStorage storage) =>
        new(source, storage, TimeProvider.System, NullLogger<DaxQueryFunction>.Instance);

    private static DaxQueryFunction Function(Exception error) => Function(new FailingSource(error), new MemoryStorage());

    private static string Message() => JsonSerializer.Serialize(new DaxMessage("run", "step", "runs/run/step/a"), DaxQueryFunction.Json);

    private static async Task<DaxReply> ReplyAsync(DaxQueryFunction function, long attempt = 1) =>
        JsonSerializer.Deserialize<DaxReply>(await function.HandleAsync(Message(), attempt, CancellationToken.None), DaxQueryFunction.Json)!;

    [Fact]
    public async Task Stores_each_attempt_in_its_own_folder()
    {
        var storage = new MemoryStorage();
        var reply = await ReplyAsync(Function(new TableSource(), storage), 2);
        Assert.True(reply.Succeeded);
        Assert.Equal("runs/run/step/a-2", reply.ResultPath);
        Assert.Equal(["runs/run/step/a-2/part-00000.parquet", "runs/run/step/a-2/manifest"], storage.Written);
    }

    [Theory]
    [InlineData(1)]
    [InlineData(3)]
    public async Task Stops_a_query_that_nobody_wants_any_more(int cancelledAt)
    {
        var reply = await ReplyAsync(Function(new SlowSource(), new MemoryStorage(cancelledAt))).WaitAsync(TimeSpan.FromSeconds(30));
        Assert.False(reply.Succeeded);
        Assert.Equal("Cancelled", reply.Error);
    }

    [Fact]
    public async Task Cuts_off_a_reason_that_is_too_long_for_a_message() =>
        Assert.Equal(4_000, (await ReplyAsync(Function(new DaxStepException("The query failed", new string('x', 9_000))))).Detail!.Length);

    [Fact]
    public async Task Reports_query_errors_without_retrying()
    {
        var reply = JsonSerializer.Deserialize<DaxReply>(
            await Function(new DaxStepException("The query failed", "bad syntax")).HandleAsync(Message(), 1, CancellationToken.None), DaxQueryFunction.Json)!;
        Assert.False(reply.Succeeded);
        Assert.Equal("The query failed", reply.Error);
        Assert.Equal("bad syntax", reply.Detail);
    }

    [Fact]
    public async Task Retries_connection_problems_and_then_reports_them()
    {
        var function = Function(new IOException("connection lost"));
        await Assert.ThrowsAsync<IOException>(() => function.HandleAsync(Message(), 1, CancellationToken.None));
        var reply = await ReplyAsync(Function(new IOException("connection lost")), DaxQueryFunction.MaxAttempts);
        Assert.Contains("connection lost", reply.Detail, StringComparison.Ordinal);
    }
}
