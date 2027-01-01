// Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
using Parquet;
using Parquet.Schema;

namespace ExplorerDesktop.Dax;

/// <summary>Reads back a file that <see cref="ParquetResultWriter"/> wrote.</summary>
internal static class ParquetResultReader
{
    public static async Task<List<object?[]>> ReadAsync(string file, IReadOnlyList<Column> columns, CancellationToken cancellation)
    {
        await using var reader = await ParquetReader.CreateAsync(file, cancellationToken: cancellation);
        using var group = reader.OpenRowGroupReader(0);
        var fields = reader.Schema.GetDataFields();
        var rows = Enumerable.Range(0, (int)group.RowCount).Select(_ => new object?[columns.Count]).ToList();
        for (var i = 0; i < columns.Count; i++)
        {
            await (columns[i].Type switch
            {
                "LONG" => FillAsync<long>(group, fields[i], rows, i, cancellation),
                "DOUBLE" => FillAsync<double>(group, fields[i], rows, i, cancellation),
                "DECIMAL" => FillAsync<decimal>(group, fields[i], rows, i, cancellation),
                "BOOLEAN" => FillAsync<bool>(group, fields[i], rows, i, cancellation),
                "TIMESTAMP" => FillAsync<DateTime>(group, fields[i], rows, i, cancellation),
                _ => FillTextAsync(group, fields[i], rows, i, cancellation),
            });
        }

        return rows;
    }

    private static async Task FillAsync<T>(ParquetRowGroupReader group, DataField field, List<object?[]> rows, int index, CancellationToken cancellation)
        where T : struct
    {
        var values = new T?[rows.Count];
        await group.ReadAsync<T>(field, values.AsMemory(), null, cancellation);
        for (var i = 0; i < values.Length; i++)
        {
            rows[i][index] = values[i];
        }
    }

    private static async Task FillTextAsync(ParquetRowGroupReader group, DataField field, List<object?[]> rows, int index, CancellationToken cancellation)
    {
        var values = new string?[rows.Count];
        await group.ReadAsync(field, values.AsMemory()!, null, cancellation);
        for (var i = 0; i < values.Length; i++)
        {
            rows[i][index] = values[i];
        }
    }
}
